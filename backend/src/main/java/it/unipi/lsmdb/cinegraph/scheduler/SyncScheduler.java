package it.unipi.lsmdb.cinegraph.scheduler;

import it.unipi.lsmdb.cinegraph.service.SyncService;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    name = "cinegraph.sync.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class SyncScheduler {
  private final SyncService service;

  public SyncScheduler(SyncService service) {
    this.service = service;
  }

  @Scheduled(fixedDelayString = "${cinegraph.sync.delay-ms:5000}")
  public void retry() {
    try {
      service.drain(100);
    } catch (RuntimeException e) {
      LoggerFactory.getLogger(getClass())
          .warn("Outbox poll unavailable: {}", e.getClass().getSimpleName());
    }
  }
}
