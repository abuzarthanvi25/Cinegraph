package it.unipi.lsmdb.cinegraph.config;

import it.unipi.lsmdb.cinegraph.service.RatingCascadeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Periodically resumes unfinished or lease-expired maintenance cascades stored in pending_sync.
// Respects the same cinegraph.sync.enabled / cinegraph.sync.delay-ms settings as SyncScheduler
// so background workers can be disabled uniformly in tests without modifying Step 4c code.
@Component // Registers this scheduler as a Spring-managed bean
@ConditionalOnProperty(
        name = "cinegraph.sync.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class MaintenanceScheduler {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceScheduler.class);

    private final RatingCascadeService cascades;

    public MaintenanceScheduler(RatingCascadeService cascades) {
        this.cascades = cascades;
    }

    // Runs on startup and after each fixed delay to recover crashed or multi-batch cascades.
    @Scheduled(fixedDelayString = "${cinegraph.sync.delay-ms:5000}")
    public void resumeCascades() {
        try {
            cascades.drainPending(RatingCascadeService.DEFAULT_SCHEDULER_BATCH_BUDGET);
        } catch (RuntimeException failure) {
            log.warn("Maintenance cascade poll unavailable: {}", failure.getClass().getSimpleName());
        }
    }
}
