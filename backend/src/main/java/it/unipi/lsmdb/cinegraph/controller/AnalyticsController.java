package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Discovery;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Supply;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Talent;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Trend;
import it.unipi.lsmdb.cinegraph.service.AnalyticsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// Analyst insight endpoints (Queries A-D). Requires ANALYST or ADMIN role (see SecurityConfig).
// All endpoints are protected GET reads backed solely by MongoDB aggregations.
@RestController
@RequestMapping("/api/insights")
public class AnalyticsController {

    private final AnalyticsService service;

    public AnalyticsController(AnalyticsService service) {
        this.service = service;
    }

    // Query A: genre demand trend over calendar years.
    @GetMapping("/demand-trend")
    public List<Trend> trend(
            @RequestParam(defaultValue = "") List<String> genres,
            @RequestParam(defaultValue = "2000") int from,
            @RequestParam(defaultValue = "2026") int to) {
        return service.trend(genres, from, to);
    }

    // Query B: genre supply gap (ratings per available title) for a release-year range.
    @GetMapping("/supply-gap")
    public List<Supply> supply(
            @RequestParam(defaultValue = "2000") int yearFrom,
            @RequestParam(defaultValue = "2026") int yearTo,
            @RequestParam(defaultValue = "5") int minTitles) {
        return service.supply(yearFrom, yearTo, minTitles);
    }

    // Query C: under-discovered titles outperforming their weighted genre average.
    @GetMapping("/under-discovered")
    public List<Discovery> discovery(
            @RequestParam(defaultValue = "Drama") String genre,
            @RequestParam(defaultValue = "20") int minRatings,
            @RequestParam(defaultValue = "10000") long maxVotes,
            @RequestParam(defaultValue = "20") int limit) {
        return service.discovery(genre, minRatings, maxVotes, limit);
    }

    // Query D: actor or director performance across credited films.
    @GetMapping("/talent")
    public List<Talent> talent(
            @RequestParam(defaultValue = "ACTOR") String role,
            @RequestParam(required = false) String genre,
            @RequestParam(defaultValue = "2000") int yearFrom,
            @RequestParam(defaultValue = "3") int minFilms,
            @RequestParam(defaultValue = "20") int limit) {
        return service.talent(role, genre, yearFrom, minFilms, limit);
    }
}
