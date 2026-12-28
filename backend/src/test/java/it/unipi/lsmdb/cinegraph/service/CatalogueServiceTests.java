package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Movie;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.MovieFilter;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Person;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.CatalogueRepository;
import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CatalogueServiceTests {

    private final CatalogueRepository repository = mock(CatalogueRepository.class);
    private final CatalogueService service = new CatalogueService(repository);

    private static MovieFilter filter(Integer from, Integer to, long minRatings, String sort) {
        return new MovieFilter(null, null, from, to, minRatings, null, sort);
    }

    private static Document movieDoc() {
        return new Document("_id", 1)
                .append("title", "Toy Story")
                .append("releaseYear", 1995)
                .append("runtimeMinutes", 81)
                .append("genres", List.of("Animation", "Comedy"))
                .append("imdbId", "tt0114709")
                .append("imdbRating", 8)
                .append("imdbVotes", 1_000_000)
                .append("ratingStats", new Document("count", 2).append("sum", 9).append("avg", 4.5))
                .append("movieRoles", List.of(
                        new Document("personId", "nm0000158").append("name", "Tom Hanks").append("roleType", "ACTOR")));
    }

    @Test
    void mapsMovieDocumentWithMixedNumberTypes() {
        when(repository.findMovie(1)).thenReturn(movieDoc());

        Movie movie = service.movie(1);

        assertEquals(1, movie.id());
        assertEquals("Toy Story", movie.title());
        assertEquals(8.0, movie.imdbRating());
        assertEquals(1_000_000L, movie.imdbVotes());
        assertEquals(2L, movie.ratingStats().count());
        assertEquals(9.0, movie.ratingStats().sum());
        assertEquals("Tom Hanks", movie.movieRoles().get(0).name());
    }

    @Test
    void movieWithoutRatingsHasNullAverage() {
        Document doc = movieDoc()
                .append("ratingStats", new Document("count", 0).append("sum", 0).append("avg", null))
                .append("imdbRating", null);
        when(repository.findMovie(1)).thenReturn(doc);

        Movie movie = service.movie(1);

        assertNull(movie.ratingStats().avg());
        assertNull(movie.imdbRating());
    }

    @Test
    void mapsPersonWithKnownFor() {
        Document doc = new Document("_id", "nm0000158")
                .append("name", "Tom Hanks")
                .append("birthYear", 1956)
                .append("deathYear", null)
                .append("knownFor", List.of(new Document("movieId", 1).append("title", "Toy Story")));
        when(repository.findPerson("nm0000158")).thenReturn(doc);

        Person person = service.person("nm0000158");

        assertEquals("Tom Hanks", person.name());
        assertNull(person.deathYear());
        assertEquals(1, person.knownFor().get(0).movieId());
    }

    @Test
    void missingMovieOrPersonIsNotFound() {
        assertThrows(NotFoundException.class, () -> service.movie(42));
        assertThrows(NotFoundException.class, () -> service.person("nm404"));
    }

    @Test
    void rejectsInvalidMovieFiltersBeforeQuerying() {
        assertThrows(IllegalArgumentException.class, () -> service.movies(filter(2010, 2000, 0, "popular"), 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.movies(filter(null, null, -1, "popular"), 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.movies(filter(null, null, 0, "random"), 0, 20));
        assertThrows(IllegalArgumentException.class, () -> service.movies(filter(null, null, 0, "popular"), 0, 101));
        assertThrows(IllegalArgumentException.class, () -> service.people(null, -1, 20));
        verifyNoInteractions(repository);
    }

    @Test
    void passesSkipAndLimitToRepository() {
        when(repository.findMovies(any(), anyInt(), anyInt())).thenReturn(List.of(movieDoc()));
        MovieFilter f = filter(1990, 2000, 10, "rating");

        List<Movie> movies = service.movies(f, 2, 20);

        assertEquals(1, movies.size());
        verify(repository).findMovies(f, 40, 20);
    }
}
