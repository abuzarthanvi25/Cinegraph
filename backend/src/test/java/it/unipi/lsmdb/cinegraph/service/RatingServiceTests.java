package it.unipi.lsmdb.cinegraph.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import java.util.function.Function;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RatingServiceTests {
  private MutationRepository mongo;
  private MutationRepository.Tx tx;
  private SyncService sync;
  private RatingService service;

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setup() {
    mongo = mock(MutationRepository.class);
    tx = mock(MutationRepository.Tx.class);
    sync = mock(SyncService.class);
    service = new RatingService(mongo, sync);
    when(mongo.transaction(any()))
        .thenAnswer(
            invocation ->
                ((Function<MutationRepository.Tx, Object>) invocation.getArgument(0)).apply(tx));
  }

  @Test
  void ratingAggregateAndOutboxAreWrittenInOneCallback() {
    when(tx.get("users", "user1")).thenReturn(new Document("passwordHash", "active"));
    var movie =
        new Document("_id", 7)
            .append("title", "Test film")
            .append("genres", java.util.List.of("Drama"))
            .append("ratingStats", new Document("count", 1L).append("sum", 4.0).append("avg", 4.0));
    when(tx.get("movies", 7)).thenReturn(movie);
    when(tx.enqueue(eq("RATING"), any())).thenReturn(1L);
    when(sync.pendingAfter(1L)).thenReturn(true);
    var result = service.rate("user1", 7, 5.0);
    assertEquals("user1:7", result.rating().id());
    assertEquals(java.util.List.of("Drama"), result.rating().genres());
    assertTrue(result.graphPending());
    assertEquals(2L, movie.get("ratingStats", Document.class).getLong("count"));
    assertEquals(9.0, movie.get("ratingStats", Document.class).getDouble("sum"));
    verify(mongo, times(1)).transaction(any());
    verify(tx).replace(eq("ratings"), argThat(d -> "user1:7".equals(d.getString("_id"))));
    verify(tx).replace("movies", movie);
    verify(tx).enqueue(eq("RATING"), any());
  }

  @Test
  void removingAbsentRatingDoesNotChangeStatisticsOrEnqueue() {
    var result = service.remove("user1", 7);
    assertFalse(result.graphPending());
    verify(tx, never()).replace(any(), any());
    verify(tx, never()).enqueue(any(), any());
    verifyNoInteractions(sync);
  }

  @Test
  void oldRatingWithoutGenresMapsToEmptyList() {
    var rating =
        new Document("_id", "user1:7")
            .append("movieId", 7)
            .append("title", "Test film")
            .append("rating", 4.0)
            .append("ratedAt", new java.util.Date());
    assertEquals(java.util.List.of(), RatingService.dto(rating).genres());
  }
}
