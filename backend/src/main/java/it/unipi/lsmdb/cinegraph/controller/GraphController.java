package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.GraphDtos.Casting;
import it.unipi.lsmdb.cinegraph.dto.GraphDtos.RelatedMovie;
import it.unipi.lsmdb.cinegraph.service.GraphService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Public and analyst graph endpoints. User-owned routes (watchlist, recommendations) are in AccountController.
@RestController
@RequestMapping("/api")
public class GraphController {

    private final GraphService service;

    public GraphController(GraphService service) {
        this.service = service;
    }

    // Graph query 1, public (movie page).
    @GetMapping("/movies/{id}/also-liked")
    public List<RelatedMovie> alsoLiked(@PathVariable int id, @RequestParam(defaultValue = "20") int limit) {
        return service.alsoLiked(id, limit);
    }

    // Graph query 3, ANALYST or ADMIN (covered by the /api/insights/** rule).
    @GetMapping("/insights/casting/{directorId}")
    public List<Casting> casting(
            @PathVariable String directorId,
            @RequestParam(defaultValue = "2") int minShared,
            @RequestParam(defaultValue = "20") int limit) {
        return service.casting(directorId, minShared, limit);
    }
}
