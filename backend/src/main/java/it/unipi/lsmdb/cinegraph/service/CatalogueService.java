package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.*;
import it.unipi.lsmdb.cinegraph.repository.mongo.CatalogueRepository;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import org.bson.Document;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class CatalogueService {
    private final CatalogueRepository repository;
    public CatalogueService(CatalogueRepository repository) { this.repository = repository; }
    public List<Movie> movies(String q,String genre,Integer from,Integer to,long minRatings,String personId,String sort,int page,int size) {
        Inputs.range(from == null ? 1800 : from, to == null ? 2100 : to);
        if (minRatings < 0) throw new IllegalArgumentException("minRatings must be non-negative");
        return repository.movies(q,genre,from,to,minRatings,personId,sort,Inputs.skip(page,size),size).stream().map(CatalogueService::movieDto).toList();
    }
    public Movie movie(int id) {
        Document d = repository.movie(id);
        if (d == null) throw new NotFoundException("Movie not found");
        return movieDto(d);
    }
    public List<Person> people(String q,int page,int size) {
        return repository.people(q,Inputs.skip(page,size),size).stream().map(CatalogueService::personDto).toList();
    }
    public Person person(String id) {
        Document d = repository.person(id);
        if (d == null) throw new NotFoundException("Person not found");
        return personDto(d);
    }
    private static Double doubleOrNull(Object n) { return n == null ? null : ((Number)n).doubleValue(); }
    private static Long longOrNull(Object n) { return n == null ? null : ((Number)n).longValue(); }
    public static Movie movieDto(Document d) {
        Document stats = d.get("ratingStats",Document.class);
        return new Movie(((Number)d.get("_id")).intValue(),d.getString("title"),d.getInteger("releaseYear"),
                d.getInteger("runtimeMinutes"),d.getList("genres",String.class,List.of()),d.getString("imdbId"),
                doubleOrNull(d.get("imdbRating")),longOrNull(d.get("imdbVotes")),
                new Stats(((Number)stats.get("count")).longValue(),((Number)stats.get("sum")).doubleValue(),doubleOrNull(stats.get("avg"))),
                d.getList("movieRoles",Document.class,List.of()).stream()
                        .map(r -> new Role(r.getString("personId"),r.getString("name"),r.getString("roleType"))).toList());
    }
    public static Person personDto(Document d) {
        return new Person(d.getString("_id"),d.getString("name"),d.getInteger("birthYear"),d.getInteger("deathYear"),
                d.getList("knownFor",Document.class,List.of()).stream()
                        .map(k -> new KnownFor(((Number)k.get("movieId")).intValue(),k.getString("title"))).toList());
    }
}
