package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.KnownFor;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Movie;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.MovieFilter;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Person;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Role;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Stats;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.CatalogueRepository;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CatalogueService {

    private static final List<String> SORTS = List.of("popular", "title", "year", "rating");
    private static final int MIN_YEAR = 1800;
    private static final int MAX_YEAR = 2100;

    private final CatalogueRepository repository;

    public CatalogueService(CatalogueRepository repository) {
        this.repository = repository;
    }

    public List<Movie> movies(MovieFilter filter, int page, int size) {
        Inputs.range(
                filter.yearFrom() == null ? MIN_YEAR : filter.yearFrom(),
                filter.yearTo() == null ? MAX_YEAR : filter.yearTo());
        if (filter.minRatings() < 0) {
            throw new IllegalArgumentException("minRatings must be non-negative");
        }
        if (!SORTS.contains(filter.sort())) {
            throw new IllegalArgumentException("sort must be one of " + SORTS);
        }
        int skip = Inputs.skip(page, size);
        return repository.findMovies(filter, skip, size).stream()
                .map(CatalogueService::toMovie)
                .toList();
    }

    public Movie movie(int id) {
        Document doc = repository.findMovie(id);
        if (doc == null) {
            throw new NotFoundException("Movie not found");
        }
        return toMovie(doc);
    }

    public List<Person> people(String query, int page, int size) {
        int skip = Inputs.skip(page, size);
        return repository.findPeople(query, skip, size).stream()
                .map(CatalogueService::toPerson)
                .toList();
    }

    public Person person(String id) {
        Document doc = repository.findPerson(id);
        if (doc == null) {
            throw new NotFoundException("Person not found");
        }
        return toPerson(doc);
    }

    // Public because the admin endpoints return movies in the same shape.
    public static Movie toMovie(Document doc) {
        Document stats = doc.get("ratingStats", Document.class);
        List<Role> roles = doc.getList("movieRoles", Document.class, List.of()).stream()
                .map(r -> new Role(r.getString("personId"), r.getString("name"), r.getString("roleType")))
                .toList();
        return new Movie(
                asInt(doc.get("_id")),
                doc.getString("title"),
                doc.getInteger("releaseYear"),
                doc.getInteger("runtimeMinutes"),
                doc.getList("genres", String.class, List.of()),
                doc.getString("imdbId"),
                asDouble(doc.get("imdbRating")),
                asLong(doc.get("imdbVotes")),
                new Stats(asLong(stats.get("count")), asDouble(stats.get("sum")), asDouble(stats.get("avg"))),
                roles);
    }

    public static Person toPerson(Document doc) {
        List<KnownFor> knownFor = doc.getList("knownFor", Document.class, List.of()).stream()
                .map(k -> new KnownFor(asInt(k.get("movieId")), k.getString("title")))
                .toList();
        return new Person(
                doc.getString("_id"),
                doc.getString("name"),
                doc.getInteger("birthYear"),
                doc.getInteger("deathYear"),
                knownFor);
    }

    // Numbers loaded from JSON may come back as Integer, Long or Double.
    private static Integer asInt(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    private static Long asLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Double asDouble(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }
}
