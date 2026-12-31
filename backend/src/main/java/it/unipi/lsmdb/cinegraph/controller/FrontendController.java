package it.unipi.lsmdb.cinegraph.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

// Forwards React Router browser paths to the built SPA entry page (static/index.html) in production.
// Uses @Controller (not @RestController) so the returned "forward:/index.html" view name dispatches
// internally instead of serializing as text, and lists explicit SPA routes so /api/**, /assets/**,
// /swagger-ui/**, and /v3/api-docs/** are never intercepted.
@Controller // Registers an MVC view controller capable of servlet forwarding
public class FrontendController {

    // Must stay in sync with every non-root route declared in frontend/src/App.jsx.
    @GetMapping({
        "/movies/{id}",
        "/people",
        "/people/{id}",
        "/login",
        "/register",
        "/for-you",
        "/account",
        "/insights",
        "/talent",
        "/admin",
        "/admin/movies/new",
        "/admin/movies/{id}",
        "/admin/operations"
    })
    public String forwardToSpa() {
        return "forward:/index.html";
    }
}
