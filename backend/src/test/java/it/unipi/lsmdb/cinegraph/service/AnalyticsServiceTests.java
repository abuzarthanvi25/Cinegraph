package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Discovery;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Supply;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Talent;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Trend;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalyticsServiceTests {

    private final AnalyticsRepository repository = mock(AnalyticsRepository.class);
    private final AnalyticsService service = new AnalyticsService(repository);

    @Test
    void trendHandlesOptionalTrimmedAndDuplicateGenresAndNullableGrowth() {
        Document row2020 = new Document("genre", "Drama")
                .append("year", 2020)
                .append("ratings", 2)
                .append("avgRating", 4.5)
                .append("growthPct", null);
        Document row2021 = new Document("genre", "Drama")
                .append("year", 2021)
                .append("ratings", 4L)
                .append("avgRating", 4)
                .append("growthPct", 100);
        when(repository.trend(List.of("Drama", "Comedy"), 2020, 2023))
                .thenReturn(List.of(row2020, row2021));

        List<Trend> result = service.trend(
                Arrays.asList(" Drama ", "", null, "Comedy", "Drama"), 2020, 2023);

        assertEquals(2, result.size());
        assertEquals(new Trend("Drama", 2020, 2L, 4.5, null), result.get(0));
        assertEquals(new Trend("Drama", 2021, 4L, 4.0, 100.0), result.get(1));

        // Null and empty genre lists both request all genres.
        when(repository.trend(List.of(), 2020, 2023)).thenReturn(List.of());
        service.trend(null, 2020, 2023);
        service.trend(List.of(), 2020, 2023);
        verify(repository, org.mockito.Mockito.times(2)).trend(List.of(), 2020, 2023);
    }

    @Test
    void trendRejectsInvalidYearsAndTooManyGenres() {
        List<String> thirtyOneGenres = IntStream.rangeClosed(1, 31).mapToObj(i -> "G" + i).toList();

        assertThrows(IllegalArgumentException.class, () -> service.trend(List.of("Drama"), 2025, 2020));
        assertThrows(IllegalArgumentException.class, () -> service.trend(List.of("Drama"), 1799, 2020));
        assertThrows(IllegalArgumentException.class, () -> service.trend(List.of("Drama"), 2000, 2101));
        assertThrows(IllegalArgumentException.class, () -> service.trend(thirtyOneGenres, 2000, 2020));
        verifyNoInteractions(repository);
    }

    @Test
    void supplyMapsWeightedAverageAndZeroRatingNullAverage() {
        Document ratedGenre = new Document("genre", "Drama")
                .append("titles", 3)
                .append("ratings", 5L)
                .append("ratingsPerTitle", 5.0 / 3.0)
                .append("avgRating", 4.4);
        Document zeroRatingGenre = new Document("genre", "Film-Noir")
                .append("titles", 2)
                .append("ratings", 0)
                .append("ratingsPerTitle", 0)
                .append("avgRating", null);
        when(repository.supply(2000, 2026, 2)).thenReturn(List.of(ratedGenre, zeroRatingGenre));

        List<Supply> result = service.supply(2000, 2026, 2);

        assertEquals(2, result.size());
        assertEquals(4.4, result.get(0).avgRating());
        assertEquals(0L, result.get(1).ratings());
        assertEquals(0.0, result.get(1).ratingsPerTitle());
        assertNull(result.get(1).avgRating());
    }

    @Test
    void supplyRejectsInvalidYearRangeAndMinTitles() {
        assertThrows(IllegalArgumentException.class, () -> service.supply(2025, 2020, 5));
        assertThrows(IllegalArgumentException.class, () -> service.supply(2000, 2026, 0));
        assertThrows(IllegalArgumentException.class, () -> service.supply(2000, 2026, -3));
        verifyNoInteractions(repository);
    }

    @Test
    void discoveryValidatesFiltersAndMapsNumericFields() {
        Document doc = new Document("id", 3)
                .append("title", "Third Film (2002)")
                .append("avgRating", 5)
                .append("ratings", 1)
                .append("imdbVotes", 300)
                .append("genreAverage", 4.4)
                .append("lift", 0.6);
        when(repository.underDiscovered("Drama", 1, 0L, 100)).thenReturn(List.of(doc));

        List<Discovery> result = service.discovery(" Drama ", 1, 0L, 100);

        assertEquals(1, result.size());
        assertEquals(new Discovery(3, "Third Film (2002)", 5.0, 1L, 300L, 4.4, 0.6), result.getFirst());

        assertThrows(IllegalArgumentException.class, () -> service.discovery(null, 1, 100, 20));
        assertThrows(IllegalArgumentException.class, () -> service.discovery("   ", 1, 100, 20));
        assertThrows(IllegalArgumentException.class, () -> service.discovery("Drama", 0, 100, 20));
        assertThrows(IllegalArgumentException.class, () -> service.discovery("Drama", 1, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.discovery("Drama", 1, 100, 0));
        assertThrows(IllegalArgumentException.class, () -> service.discovery("Drama", 1, 100, 101));
    }

    @Test
    void talentValidatesRoleGenreLimitsAndNullableAverage() {
        Document actor = new Document("id", "nm0000002")
                .append("name", "Person 2")
                .append("films", 4)
                .append("ratings", 6L)
                .append("avgRating", 25.0 / 6.0);
        Document unratedDirector = new Document("id", "nm0000099")
                .append("name", "New Director")
                .append("films", 2)
                .append("ratings", 0)
                .append("avgRating", null);
        when(repository.talent("ACTOR", null, 2000, 2, 20)).thenReturn(List.of(actor));
        when(repository.talent("DIRECTOR", "Drama", 2000, 2, 10)).thenReturn(List.of(unratedDirector));

        List<Talent> actors = service.talent("ACTOR", "   ", 2000, 2, 20);
        List<Talent> directors = service.talent("DIRECTOR", " Drama ", 2000, 2, 10);

        assertEquals(new Talent("nm0000002", "Person 2", 4L, 6L, 25.0 / 6.0), actors.getFirst());
        assertNull(directors.getFirst().avgRating());

        assertThrows(IllegalArgumentException.class, () -> service.talent(null, "Drama", 2000, 2, 20));
        assertThrows(IllegalArgumentException.class, () -> service.talent("WRITER", "Drama", 2000, 2, 20));
        assertThrows(IllegalArgumentException.class, () -> service.talent("ACTOR", null, 1799, 2, 20));
        assertThrows(IllegalArgumentException.class, () -> service.talent("ACTOR", null, 2000, 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.talent("ACTOR", null, 2000, 2, 101));
    }
}
