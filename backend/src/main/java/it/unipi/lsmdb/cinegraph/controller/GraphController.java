package it.unipi.lsmdb.cinegraph.controller;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.*;
import it.unipi.lsmdb.cinegraph.service.GraphService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
public class GraphController {
    private final GraphService service;
    public GraphController(GraphService service) { this.service=service; }
    @GetMapping("/movies/{id}/also-liked") public List<RelatedMovie> alsoLiked(@PathVariable int id,@RequestParam(defaultValue="20") int limit) { return service.alsoLiked(id,limit); }
    @GetMapping("/insights/casting/{directorId}") public List<Casting> casting(@PathVariable String directorId,@RequestParam(defaultValue="2") int minShared,@RequestParam(defaultValue="20") int limit) { return service.casting(directorId,minShared,limit); }
}
