package it.unipi.lsmdb.cinegraph.controller;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Health controller to test application
@RestController              // handles HTTP requests, returns JSON
@RequestMapping("/api")      // every endpoint in this class starts with /api
public class HealthController {

    @GetMapping("/health")   // GET /api/health
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}