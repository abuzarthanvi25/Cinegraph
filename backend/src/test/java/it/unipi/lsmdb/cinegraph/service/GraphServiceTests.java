package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.GraphDtos.Casting;
import it.unipi.lsmdb.cinegraph.dto.GraphDtos.RelatedMovie;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphRepository;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GraphServiceTests {

    private final GraphRepository repository = mock(GraphRepository.class);
    private final GraphService service = new GraphService(repository);

    @Test
    void mapsNeo4jLongsToMovieFields() {
        when(repository.alsoLiked(318, 5)).thenReturn(List.of(
                Map.of("id", 356L, "title", "Forrest Gump (1994)", "year", 1994L, "score", 241L)));

        RelatedMovie movie = service.alsoLiked(318, 5).get(0);

        assertEquals(new RelatedMovie(356, "Forrest Gump (1994)", 1994, 241L), movie);
    }

    @Test
    void keepsMissingYearAsNull() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", 7L);
        row.put("title", "No Year");
        row.put("year", null);
        row.put("score", 0L);

        assertNull(GraphService.toMovie(row).year());
    }

    @Test
    void rejectsBadLimitsBeforeQueryingNeo4j() {
        assertThrows(IllegalArgumentException.class, () -> service.alsoLiked(1, 0));
        assertThrows(IllegalArgumentException.class, () -> service.recommendations("u1", 101));
        assertThrows(IllegalArgumentException.class, () -> service.watchlist("u1", -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.casting("nm1", 0, 20));
        verifyNoInteractions(repository);
    }

    @Test
    void mapsCastingRows() {
        when(repository.casting("nm0000229", 2, 20)).thenReturn(List.of(
                Map.of("id", "nm0000158", "name", "Tom Hanks", "sharedCollaborators", 3L)));

        List<Casting> result = service.casting("nm0000229", 2, 20);

        assertEquals(List.of(new Casting("nm0000158", "Tom Hanks", 3L)), result);
    }

    @Test
    void watchlistUsesSkipFromPageAndSize() {
        service.watchlist("u1", 2, 10);

        verify(repository).watchlist("u1", 20, 10);
    }

    @Test
    void watchStatusComesFromTheGraph() {
        when(repository.isWatchlisted("u1", 318)).thenReturn(true);

        assertTrue(service.watchStatus("u1", 318).watchlisted());
    }

    @Test
    void watchFailsWhenUserOrMovieIsNotInGraph() {
        when(repository.watch("new-user", 1, true)).thenReturn(false);

        assertThrows(NotFoundException.class, () -> service.watch("new-user", 1, true));
    }
}
