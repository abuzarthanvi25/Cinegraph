package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.service.SyncService;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SyncHealthController {
  private final SyncService sync;

  public SyncHealthController(SyncService sync) {
    this.sync = sync;
  }

  @GetMapping("/api/admin/sync-health")
  public Map<String, Long> health() {
    return sync.health();
  }
}
