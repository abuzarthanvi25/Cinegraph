package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.*;
import it.unipi.lsmdb.cinegraph.service.CatalogueService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
public class CatalogueController {
    private final CatalogueService service;
    public CatalogueController(CatalogueService service) { this.service = service; }
    @GetMapping("/movies")
    public List<Movie> movies(@RequestParam(required=false) String q,@RequestParam(required=false) String genre,
      @RequestParam(required=false) Integer yearFrom,@RequestParam(required=false) Integer yearTo,
      @RequestParam(defaultValue="0") long minRatings,@RequestParam(required=false) String personId,
      @RequestParam(defaultValue="popular") String sort,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return service.movies(q,genre,yearFrom,yearTo,minRatings,personId,sort,page,size);
    }
    @GetMapping("/movies/{id}") public Movie movie(@PathVariable int id) { return service.movie(id); }
    @GetMapping("/people") public List<Person> people(@RequestParam(required=false) String q,
      @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return service.people(q,page,size); }
    @GetMapping("/people/{id}") public Person person(@PathVariable String id) { return service.person(id); }
}
