package it.unipi.lsmdb.cinegraph.service;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SyncServiceTests {
  private MutationRepository mongo;
  private GraphSyncRepository graph;
  private SyncService service;

  @BeforeEach
  void setup() {
    mongo = mock(MutationRepository.class);
    graph = mock(GraphSyncRepository.class);
    service = new SyncService(mongo, graph);
  }

  private Document event(int attempts, boolean parked) {
    return new Document("_id", "event:1")
        .append("sequence", 1L)
        .append("operation", "RATING")
        .append("payload", new Document())
        .append("attempts", attempts)
        .append("parked", parked);
  }

  @Test
  void successfulApplyAcknowledgesEvent() {
    when(mongo.nextEvent()).thenReturn(event(0, false));
    service.drain(1);
    verify(graph).apply(eq(1L), any());
    verify(mongo).complete("event:1");
  }

  @Test
  void outageDoesNotConsumePoisonBudget() {
    when(mongo.nextEvent()).thenReturn(event(4, false));
    doThrow(new IllegalStateException()).when(graph).apply(anyLong(), any());
    when(graph.ping()).thenReturn(false);
    service.drain(1);
    verify(mongo, never()).failed(anyString());
    verify(mongo, never()).park(anyString());
  }

  @Test
  void fifthFailureParksBeforeCursorAdvance() {
    when(mongo.nextEvent()).thenReturn(event(4, false));
    doThrow(new IllegalStateException()).when(graph).apply(anyLong(), any());
    when(graph.ping()).thenReturn(true);
    service.drain(1);
    verify(mongo).failed("event:1");
    verify(mongo).park("event:1");
    verify(mongo, never()).complete(anyString());
    verify(mongo, never()).skipped(anyString());
  }

  @Test
  void parkedEventAdvancesCursorAndRetainsEvidence() {
    when(mongo.nextEvent()).thenReturn(event(5, true));
    service.drain(1);
    verify(graph).apply(eq(1L), any());
    verify(mongo).skipped("event:1");
    verify(mongo, never()).complete(anyString());
  }

  @Test
  void sequenceGapCannotBeSkipped() {
    when(mongo.nextEvent()).thenReturn(event(5, true));
    doThrow(new IllegalStateException("gap")).when(graph).apply(anyLong(), any());
    service.drain(1);
    verify(mongo, never()).skipped(anyString());
  }
}
