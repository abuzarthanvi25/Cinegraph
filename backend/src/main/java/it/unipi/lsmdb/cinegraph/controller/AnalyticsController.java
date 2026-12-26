package it.unipi.lsmdb.cinegraph.controller;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.*;
import it.unipi.lsmdb.cinegraph.service.AnalyticsService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/insights")
public class AnalyticsController {
    private final AnalyticsService service;
    public AnalyticsController(AnalyticsService service) { this.service=service; }
    @GetMapping("/demand-trend") public List<Trend> trend(@RequestParam(defaultValue="") List<String> genres,@RequestParam(defaultValue="2000") int from,@RequestParam(defaultValue="2026") int to) {
        return service.trend(genres,from,to);
    }
    @GetMapping("/supply-gap") public List<Supply> supply(@RequestParam(defaultValue="2000") int yearFrom,@RequestParam(defaultValue="2026") int yearTo,@RequestParam(defaultValue="5") int minTitles) {
        return service.supply(yearFrom,yearTo,minTitles);
    }
    @GetMapping("/under-discovered") public List<Discovery> discovery(@RequestParam(defaultValue="Drama") String genre,@RequestParam(defaultValue="20") int minRatings,@RequestParam(defaultValue="10000") long maxVotes,@RequestParam(defaultValue="20") int limit) {
        return service.discovery(genre,minRatings,maxVotes,limit);
    }
    @GetMapping("/talent") public List<Talent> talent(@RequestParam(defaultValue="ACTOR") String role,@RequestParam(required=false) String genre,@RequestParam(defaultValue="2000") int yearFrom,@RequestParam(defaultValue="3") int minFilms,@RequestParam(defaultValue="20") int limit) {
        return service.talent(role,genre,yearFrom,minFilms,limit);
    }
}
