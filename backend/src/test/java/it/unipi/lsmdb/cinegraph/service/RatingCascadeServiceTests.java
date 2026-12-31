package it.unipi.lsmdb.cinegraph.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import it.unipi.lsmdb.cinegraph.config.MaintenanceScheduler;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.BatchOutcome;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.CascadeBatchResult;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RatingCascadeServiceTests {

    private static final String WORKER_ID = "worker-test-1";
    private static final int BATCH_SIZE = 100;
    private static final long LEASE_MILLIS = 15_000L;

    private MutationRepository mongo;
    private RatingCascadeService service;

    @BeforeEach
    void setup() {
        mongo = mock(MutationRepository.class);
        service = new RatingCascadeService(mongo, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);
    }

    private static Document movieTask(int movieId, String action, long generation) {
        return new Document("_id", MutationRepository.movieCascadeId(movieId))
                .append("kind", MutationRepository.CASCADE_KIND)
                .append("targetType", MutationRepository.TARGET_MOVIE)
                .append("action", action)
                .append("movieId", movieId)
                .append("generation", generation);
    }

    private static Document personTask(String personId, long generation) {
        return new Document("_id", MutationRepository.personCascadeId(personId))
                .append("kind", MutationRepository.CASCADE_KIND)
                .append("targetType", MutationRepository.TARGET_PERSON)
                .append("action", MutationRepository.ACTION_SYNC)
                .append("personId", personId)
                .append("generation", generation);
    }

    @Test
    void drainTaskProcessesMovieSyncMovieDeleteAndPersonSyncUntilCompleted() {
        // MOVIE / SYNC: one APPLIED batch followed by atomic COMPLETED batch.
        Document syncTask = movieTask(42, MutationRepository.ACTION_SYNC, 3L);
        when(mongo.claimCascadeById("cascade:movie:42", WORKER_ID, LEASE_MILLIS)).thenReturn(syncTask);
        when(mongo.runFencedMovieRatingsSyncBatch(42, 3L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(
                        new CascadeBatchResult(BatchOutcome.APPLIED, 100, 100L),
                        new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L));

        assertEquals(2, service.drainTask("cascade:movie:42", 5));
        verify(mongo, times(2)).runFencedMovieRatingsSyncBatch(42, 3L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);
        verify(mongo, never()).releaseCascadeLease("cascade:movie:42", 3L, WORKER_ID);

        // MOVIE / DELETE
        Document deleteTask = movieTask(43, MutationRepository.ACTION_DELETE, 1L);
        when(mongo.claimCascadeById("cascade:movie:43", WORKER_ID, LEASE_MILLIS)).thenReturn(deleteTask);
        when(mongo.runFencedMovieRatingsDeleteBatch(43, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L));

        assertEquals(1, service.drainTask("cascade:movie:43", 5));
        verify(mongo).runFencedMovieRatingsDeleteBatch(43, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);

        // PERSON / SYNC
        Document person = personTask("nm0000001", 2L);
        when(mongo.claimCascadeById("cascade:person:nm0000001", WORKER_ID, LEASE_MILLIS)).thenReturn(person);
        when(mongo.runFencedPersonMovieRolesBatch("nm0000001", 2L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L));

        assertEquals(1, service.drainTask("cascade:person:nm0000001", 5));
        verify(mongo).runFencedPersonMovieRolesBatch("nm0000001", 2L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);
    }

    @Test
    void drainTaskReleasesLeaseWhenBatchBudgetExhausted() {
        Document syncTask = movieTask(42, MutationRepository.ACTION_SYNC, 4L);
        when(mongo.claimCascadeById("cascade:movie:42", WORKER_ID, LEASE_MILLIS)).thenReturn(syncTask);
        when(mongo.runFencedMovieRatingsSyncBatch(42, 4L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.APPLIED, 100, 100L));

        int batches = service.drainTask("cascade:movie:42", 2);

        assertEquals(2, batches);
        verify(mongo, times(2)).runFencedMovieRatingsSyncBatch(42, 4L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);
        verify(mongo).releaseCascadeLease("cascade:movie:42", 4L, WORKER_ID);
    }

    @Test
    void drainTaskStopsImmediatelyOnFenceLostWithoutReleasingSupersedingLease() {
        Document syncTask = movieTask(42, MutationRepository.ACTION_SYNC, 1L);
        when(mongo.claimCascadeById("cascade:movie:42", WORKER_ID, LEASE_MILLIS)).thenReturn(syncTask);
        when(mongo.runFencedMovieRatingsSyncBatch(42, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.FENCE_LOST, 0, 0L));

        assertEquals(1, service.drainTask("cascade:movie:42", 5));
        verify(mongo, times(1)).runFencedMovieRatingsSyncBatch(42, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS);
        verify(mongo, never()).releaseCascadeLease("cascade:movie:42", 1L, WORKER_ID);
    }

    @Test
    void drainTaskReleasesLeaseOnTargetMissingAndTransientBatchFailure() {
        Document syncTask = movieTask(42, MutationRepository.ACTION_SYNC, 2L);
        when(mongo.claimCascadeById("cascade:movie:42", WORKER_ID, LEASE_MILLIS)).thenReturn(syncTask);
        when(mongo.runFencedMovieRatingsSyncBatch(42, 2L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.TARGET_MISSING, 0, 0L));

        assertEquals(1, service.drainTask("cascade:movie:42", 5));
        verify(mongo).releaseCascadeLease("cascade:movie:42", 2L, WORKER_ID);

        Document deleteTask = movieTask(99, MutationRepository.ACTION_DELETE, 1L);
        when(mongo.claimCascadeById("cascade:movie:99", WORKER_ID, LEASE_MILLIS)).thenReturn(deleteTask);
        when(mongo.runFencedMovieRatingsDeleteBatch(99, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenThrow(new RuntimeException("transient primary stepdown"));

        assertEquals(0, service.drainTask("cascade:movie:99", 5));
        verify(mongo).releaseCascadeLease("cascade:movie:99", 1L, WORKER_ID);
    }

    @Test
    void drainPendingProcessesMultipleTasksWithinSharedBudgetAndHandlesClaimErrors() {
        Document task1 = movieTask(1, MutationRepository.ACTION_SYNC, 1L);
        Document task2 = personTask("nm0000002", 1L);
        when(mongo.claimCascade(WORKER_ID, LEASE_MILLIS)).thenReturn(task1, task2, null);
        when(mongo.runFencedMovieRatingsSyncBatch(1, 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L));
        when(mongo.runFencedPersonMovieRolesBatch("nm0000002", 1L, WORKER_ID, BATCH_SIZE, LEASE_MILLIS))
                .thenReturn(
                        new CascadeBatchResult(BatchOutcome.APPLIED, 100, 100L),
                        new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L));

        assertEquals(3, service.drainPending(10));
        verify(mongo, times(3)).claimCascade(WORKER_ID, LEASE_MILLIS);

        when(mongo.claimCascade(WORKER_ID, LEASE_MILLIS)).thenThrow(new RuntimeException("Mongo unreachable"));
        assertEquals(0, service.drainPending(5));
    }

    @Test
    void validatesConstructorArgumentsGuardsNoOpInputsAndDelegatesPendingCount() {
        when(mongo.pendingCascadeCount()).thenReturn(4L);
        assertEquals(4L, service.pendingCount());
        assertEquals(WORKER_ID, service.workerId());

        assertEquals(0, service.drainTask(null, 2));
        assertEquals(0, service.drainTask(" ", 2));
        assertEquals(0, service.drainTask("cascade:movie:1", 0));
        assertEquals(0, service.drainPending(0));
        verify(mongo, never()).claimCascadeById(eq("cascade:movie:1"), eq(WORKER_ID), anyLong());
        verify(mongo, never()).claimCascade(eq(WORKER_ID), anyLong());

        assertThrows(IllegalArgumentException.class, () -> new RatingCascadeService(mongo, " ", 10, 1000L));
        assertThrows(IllegalArgumentException.class, () -> new RatingCascadeService(mongo, WORKER_ID, 0, 1000L));
        assertThrows(IllegalArgumentException.class,
                () -> new RatingCascadeService(mongo, WORKER_ID, MutationRepository.MAX_CASCADE_BATCH_SIZE + 1, 1000L));
        assertThrows(IllegalArgumentException.class, () -> new RatingCascadeService(mongo, WORKER_ID, 10, 0L));
    }

    @Test
    void maintenanceSchedulerResumesPendingCascadesAndRespectsSyncEnabledFlag() {
        RatingCascadeService mockCascades = mock(RatingCascadeService.class);
        MaintenanceScheduler scheduler = new MaintenanceScheduler(mockCascades);

        scheduler.resumeCascades();
        verify(mockCascades).drainPending(RatingCascadeService.DEFAULT_SCHEDULER_BATCH_BUDGET);

        // Transient drain exception must not escape the scheduled method.
        when(mockCascades.drainPending(anyInt())).thenThrow(new RuntimeException("temporary failure"));
        scheduler.resumeCascades();

        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(MaintenanceScheduler.class)
                .withBean(RatingCascadeService.class, () -> mockCascades);

        runner.withPropertyValues("cinegraph.sync.enabled=false").run(ctx -> {
            assertFalse(ctx.containsBean("maintenanceScheduler"));
            assertTrue(ctx.getBeansOfType(MaintenanceScheduler.class).isEmpty());
        });

        runner.withPropertyValues("cinegraph.sync.enabled=true").run(ctx -> {
            assertEquals(1, ctx.getBeansOfType(MaintenanceScheduler.class).size());
        });

        verifyNoInteractions(mongo);
    }
}
