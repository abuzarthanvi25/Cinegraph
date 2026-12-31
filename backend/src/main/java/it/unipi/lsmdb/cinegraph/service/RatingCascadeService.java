package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.BatchOutcome;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.CascadeBatchResult;
import java.util.UUID;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

// Processes durable maintenance cascades stored in pending_sync (without a Neo4j outbox sequence):
// - MOVIE / SYNC: propagates movie title/genres changes to ratings in <=500-doc fenced transactions.
// - MOVIE / DELETE: drains ratings for deleted movies in <=500-doc fenced transactions (X-06).
// - PERSON / SYNC: propagates person renames to movies.movieRoles in <=500-doc fenced transactions.
// Uses a unique per-JVM worker ID and MongoDB-backed leases + generation fencing so multiple
// application instances cannot execute overlapping or stale batch writes.
@Service // Registers this class as a Spring-managed service bean
public class RatingCascadeService {

    public static final int DEFAULT_BATCH_SIZE = MutationRepository.MAX_CASCADE_BATCH_SIZE;
    public static final long DEFAULT_LEASE_MILLIS = 30_000L;
    // Cap inline HTTP draining to 2 fenced batches (<=500 docs + atomic completion check) so small
    // edits finish immediately while high-volume edits never stall HTTP threads.
    public static final int DEFAULT_INLINE_BATCH_BUDGET = 2;
    public static final int DEFAULT_SCHEDULER_BATCH_BUDGET = 20;

    private static final Logger log = LoggerFactory.getLogger(RatingCascadeService.class);

    private final MutationRepository mongo;
    private final String workerId;
    private final int batchSize;
    private final long leaseMillis;

    @Autowired
    public RatingCascadeService(MutationRepository mongo) {
        this(mongo, "worker-" + UUID.randomUUID(), DEFAULT_BATCH_SIZE, DEFAULT_LEASE_MILLIS);
    }

    RatingCascadeService(MutationRepository mongo, String workerId, int batchSize, long leaseMillis) {
        if (workerId == null || workerId.isBlank()) {
            throw new IllegalArgumentException("workerId is required");
        }
        if (batchSize < 1 || batchSize > MutationRepository.MAX_CASCADE_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "batchSize must be between 1 and " + MutationRepository.MAX_CASCADE_BATCH_SIZE);
        }
        if (leaseMillis < 1) {
            throw new IllegalArgumentException("leaseMillis must be positive");
        }
        this.mongo = mongo;
        this.workerId = workerId;
        this.batchSize = batchSize;
        this.leaseMillis = leaseMillis;
    }

    public String workerId() {
        return workerId;
    }

    public long pendingCount() {
        return mongo.pendingCascadeCount();
    }

    // Best-effort bounded drain for one specific cascade task right after an admin mutation.
    // Never throws on transient errors: the task remains durable in pending_sync for scheduled recovery.
    public int drainTask(String taskId, int maxBatches) {
        if (taskId == null || taskId.isBlank() || maxBatches < 1) {
            return 0;
        }
        Document claimed;
        try {
            claimed = mongo.claimCascadeById(taskId, workerId, leaseMillis);
        } catch (RuntimeException failure) {
            log.warn("Unable to claim cascade {}: {}", taskId, failure.getClass().getSimpleName());
            return 0;
        }
        if (claimed == null) {
            return 0;
        }
        return runClaimedTask(claimed, maxBatches).batchesRun();
    }

    // Drains unclaimed or lease-expired cascade tasks up to a bounded total batch budget.
    // Invoked periodically by MaintenanceScheduler to resume interrupted or large cascades.
    public int drainPending(int maxBatches) {
        if (maxBatches < 1) {
            return 0;
        }
        int totalBatches = 0;
        while (totalBatches < maxBatches) {
            Document claimed;
            try {
                claimed = mongo.claimCascade(workerId, leaseMillis);
            } catch (RuntimeException failure) {
                log.warn("Unable to poll maintenance cascades: {}", failure.getClass().getSimpleName());
                return totalBatches;
            }
            if (claimed == null) {
                return totalBatches;
            }
            TaskRun outcome = runClaimedTask(claimed, maxBatches - totalBatches);
            totalBatches += outcome.batchesRun();
            if (!outcome.continuePolling()) {
                return totalBatches;
            }
        }
        return totalBatches;
    }

    private record TaskRun(int batchesRun, boolean continuePolling) {}

    private TaskRun runClaimedTask(Document task, int maxBatches) {
        String taskId = task.getString("_id");
        long generation = ((Number) task.get("generation")).longValue();
        int batchesRun = 0;

        try {
            while (batchesRun < maxBatches) {
                CascadeBatchResult result = executeOneBatch(task, generation);
                batchesRun++;
                if (result.outcome() == BatchOutcome.COMPLETED) {
                    return new TaskRun(batchesRun, true);
                }
                if (result.outcome() == BatchOutcome.FENCE_LOST) {
                    log.debug("Cascade {} generation {} superseded or reassigned; stopping worker", taskId, generation);
                    return new TaskRun(batchesRun, true);
                }
                if (result.outcome() == BatchOutcome.TARGET_MISSING) {
                    log.warn("Cascade {} target entity missing during sync; releasing lease", taskId);
                    releaseLeaseQuietly(taskId, generation);
                    return new TaskRun(batchesRun, false);
                }
            }
            // Budget exhausted with work still remaining: release lease so the next poll or another
            // instance can resume immediately instead of waiting for leaseUntil expiry.
            releaseLeaseQuietly(taskId, generation);
            return new TaskRun(batchesRun, false);
        } catch (RuntimeException failure) {
            log.warn("Cascade {} paused after batch {}: {}", taskId, batchesRun, failure.getClass().getSimpleName());
            releaseLeaseQuietly(taskId, generation);
            return new TaskRun(batchesRun, false);
        }
    }

    private CascadeBatchResult executeOneBatch(Document task, long generation) {
        String targetType = task.getString("targetType");
        String action = task.getString("action");

        if (MutationRepository.TARGET_MOVIE.equals(targetType)) {
            int movieId = ((Number) task.get("movieId")).intValue();
            if (MutationRepository.ACTION_SYNC.equals(action)) {
                return mongo.runFencedMovieRatingsSyncBatch(
                        movieId, generation, workerId, batchSize, leaseMillis);
            }
            if (MutationRepository.ACTION_DELETE.equals(action)) {
                return mongo.runFencedMovieRatingsDeleteBatch(
                        movieId, generation, workerId, batchSize, leaseMillis);
            }
        } else if (MutationRepository.TARGET_PERSON.equals(targetType)
                && MutationRepository.ACTION_SYNC.equals(action)) {
            String personId = task.getString("personId");
            return mongo.runFencedPersonMovieRolesBatch(
                    personId, generation, workerId, batchSize, leaseMillis);
        }

        throw new IllegalStateException("Unknown cascade task type: " + targetType + "/" + action);
    }

    private void releaseLeaseQuietly(String taskId, long generation) {
        try {
            mongo.releaseCascadeLease(taskId, generation, workerId);
        } catch (RuntimeException ignored) {
            // If MongoDB is unreachable, leaseUntil expiry ensures another worker can still recover.
        }
    }
}
