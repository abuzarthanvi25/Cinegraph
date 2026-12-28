package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Movie;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.MovieFilter;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Person;
import it.unipi.lsmdb.cinegraph.service.CatalogueService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// Public catalogue endpoints (no login needed, see SecurityConfig).
@RestController
@RequestMapping("/api")
public class CatalogueController {

    private final CatalogueService service;

    public CatalogueController(CatalogueService service) {
        this.service = service;
    }

    @GetMapping("/movies")
    public List<Movie> movies(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) Integer yearFrom,
            @RequestParam(required = false) Integer yearTo,
            @RequestParam(defaultValue = "0") long minRatings,
            @RequestParam(required = false) String personId,
            @RequestParam(defaultValue = "popular") String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        MovieFilter filter = new MovieFilter(q, genre, yearFrom, yearTo, minRatings, personId, sort);
        return service.movies(filter, page, size);
    }

    @GetMapping("/movies/{id}")
    public Movie movie(@PathVariable int id) {
        return service.movie(id);
    }

    @GetMapping("/people")
    public List<Person> people(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.people(q, page, size);
    }

    @GetMapping("/people/{id}")
    public Person person(@PathVariable String id) {
        return service.person(id);
    }
}
