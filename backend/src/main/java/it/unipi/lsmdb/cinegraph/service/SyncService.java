package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class SyncService {
  private static final Logger log = LoggerFactory.getLogger(SyncService.class);
  private final MutationRepository mongo;
  private final GraphSyncRepository graph;
  private final java.util.concurrent.locks.ReentrantLock lock =
      new java.util.concurrent.locks.ReentrantLock();

  public SyncService(MutationRepository mongo, GraphSyncRepository graph) {
    this.mongo = mongo;
    this.graph = graph;
  }

  // Serialize the immediate write and scheduled retry on this application instance.
  public void drain(int budget) {
    if (!lock.tryLock()) return;
    try {
      for (int i = 0; i < budget; i++) {
        Document event = mongo.nextEvent();
        if (event == null) return;
        String id = event.getString("_id");
        Document keys = event.get("payload", Document.class);
        long sequence = ((Number) event.get("sequence")).longValue();
        try {
          if (Boolean.TRUE.equals(event.getBoolean("parked"))) {
            graph.apply(sequence, tx -> {});
            mongo.skipped(id);
            continue;
          }
          graph.apply(
              sequence,
              tx -> {
                // Read authoritative current state inside the cursor lock. A stale event
                // cannot reinsert an already-deleted entity or overwrite a newer score.
                switch (event.getString("operation")) {
                  case "USER" ->
                      graph.user(
                          tx, keys.getString("id"), mongo.current("users", keys.getString("id")));
                  case "MOVIE" ->
                      graph.movie(
                          tx,
                          keys.getInteger("id"),
                          mongo.current("movies", keys.getInteger("id")));
                  case "PERSON" ->
                      graph.person(
                          tx, keys.getString("id"), mongo.current("people", keys.getString("id")));
                  case "RATING" ->
                      graph.rating(
                          tx,
                          keys.getString("userId"),
                          keys.getInteger("movieId"),
                          mongo.current("ratings", keys.getString("id")));
                  default -> throw new IllegalStateException("Unknown outbox operation");
                }
              });
          mongo.complete(id);
        } catch (RuntimeException failure) {
          try {
            if (graph.ping()) {
              mongo.failed(id);
              int attempts = ((Number) event.getOrDefault("attempts", 0)).intValue() + 1;
              if (attempts >= 5) mongo.park(id);
            }
          } catch (RuntimeException ignored) {
            /* event still durable */
          }
          log.warn("Graph update {} remains pending: {}", id, failure.getClass().getSimpleName());
          return;
        }
      }
    } finally {
      lock.unlock();
    }
  }

  public java.util.Map<String, Long> health() {
    return java.util.Map.of("pending", mongo.backlog(), "parked", mongo.parkedCount());
  }

  public boolean pendingAfter(long sequence) {
    try {
      drain(1);
      return mongo.pending(sequence);
    } catch (RuntimeException failure) {
      log.warn("Unable to confirm graph sync: {}", failure.getClass().getSimpleName());
      return true;
    }
  }
}
