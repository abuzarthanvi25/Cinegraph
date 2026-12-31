package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Account;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Refresh;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.RoleInput;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import it.unipi.lsmdb.cinegraph.service.AdminService;
import it.unipi.lsmdb.cinegraph.service.RatingService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Administrator REST endpoints under /api/admin/** (requires ADMIN role via SecurityConfig).
// Thin controller layer: delegates every operation to AdminService, AccountService, or RatingService.
@RestController // Exposes every handler's return value directly as JSON
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;
    private final AccountService accountService;
    private final RatingService ratingService;

    public AdminController(
            AdminService adminService,
            AccountService accountService,
            RatingService ratingService) {
        this.adminService = adminService;
        this.accountService = accountService;
        this.ratingService = ratingService;
    }

    // Creates a new movie in MongoDB and queues a MOVIE graph sync event.
    @PostMapping("/movies")
    public MovieResult createMovie(@RequestBody MovieInput input) {
        return adminService.saveMovie(null, input);
    }

    // Edits an existing movie; rated-movie title/genre rewrites use durable batched cascades.
    @PutMapping("/movies/{id}")
    public MovieResult editMovie(@PathVariable int id, @RequestBody MovieInput input) {
        return adminService.saveMovie(id, input);
    }

    // Deletes a movie in MongoDB, queues Neo4j DETACH DELETE, and drains ratings in bounded batches (X-06).
    @DeleteMapping("/movies/{id}")
    public Mutation deleteMovie(@PathVariable int id) {
        return adminService.deleteMovie(id);
    }

    // Edits person metadata; credited-person renames use durable batched cascades.
    @PutMapping("/people/{id}")
    public PersonResult editPerson(@PathVariable String id, @RequestBody PersonInput input) {
        return adminService.editPerson(id, input);
    }

    // Moderates (removes) a rating by its composite ID (<userId>:<movieId>).
    @DeleteMapping("/ratings/{id}")
    public Mutation removeRating(@PathVariable String id) {
        return ratingService.removeById(id);
    }

    // Changes an active non-admin user's role between USER and ANALYST.
    @PutMapping("/users/{id}/role")
    public Account updateUserRole(@PathVariable String id, @RequestBody RoleInput input) {
        return accountService.role(id, input == null ? null : input.role());
    }

    // Refreshes IMDb rating/vote fields from the server-configured ratings file.
    @PostMapping("/ingestions")
    public Refresh refreshImdb() {
        return adminService.refreshImdb();
    }

    // Reports MongoDB replica-set health, Neo4j reachability, and sync/cascade queue counts.
    @GetMapping("/health")
    public Health health() {
        return adminService.health();
    }
}
