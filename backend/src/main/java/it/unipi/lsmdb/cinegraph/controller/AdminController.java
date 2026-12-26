package it.unipi.lsmdb.cinegraph.controller;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.*;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.*;
import it.unipi.lsmdb.cinegraph.service.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AdminService service;
    private final AccountService accounts;
    private final RatingService ratings;
    public AdminController(AdminService service,AccountService accounts,RatingService ratings) { this.service=service;this.accounts=accounts;this.ratings=ratings; }
    @PostMapping("/movies") public MovieResult create(@RequestBody MovieInput input) { return service.saveMovie(null,input); }
    @PutMapping("/movies/{id}") public MovieResult edit(@PathVariable int id,@RequestBody MovieInput input) { return service.saveMovie(id,input); }
    @DeleteMapping("/movies/{id}") public Mutation delete(@PathVariable int id) { return service.deleteMovie(id); }
    @DeleteMapping("/ratings/{id}") public Mutation removeRating(@PathVariable String id) { return ratings.removeById(id); }
    @PutMapping("/people/{id}") public PersonResult person(@PathVariable String id,@RequestBody PersonInput input) { return service.editPerson(id,input); }
    @PutMapping("/users/{id}/role") public Account role(@PathVariable String id,@RequestBody RoleInput input) { return accounts.role(id,input.role()); }
    @PostMapping("/ingestions") public Refresh ingest() { return service.refreshImdb(); }
    @GetMapping("/health") public Health health() { return service.health(); }
}
