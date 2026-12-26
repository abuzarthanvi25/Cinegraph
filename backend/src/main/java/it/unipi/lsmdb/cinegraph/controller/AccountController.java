package it.unipi.lsmdb.cinegraph.controller;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.*;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.RelatedMovie;
import it.unipi.lsmdb.cinegraph.service.*;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api")
public class AccountController {
    private final AccountService accounts;
    private final RatingService ratings;
    private final GraphService graph;
    public AccountController(AccountService accounts,RatingService ratings,GraphService graph) { this.accounts=accounts;this.ratings=ratings;this.graph=graph; }
    @PostMapping("/auth/register") public Auth register(@RequestBody Credentials input) { return accounts.register(input); }
    @PostMapping("/auth/login") public Auth login(@RequestBody Credentials input) { return accounts.login(input); }
    @GetMapping("/users/me") public Account me(Principal user) { return accounts.me(user.getName()); }
    @PutMapping("/users/me") public Account edit(Principal user,@RequestBody AccountEdit input) { return accounts.edit(user.getName(),input); }
    @DeleteMapping("/users/me") public Mutation delete(Principal user) { return accounts.delete(user.getName()); }
    @GetMapping("/users/me/ratings") public List<Rating> ratings(Principal user,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return ratings.list(user.getName(),page,size); }
    @GetMapping("/users/me/ratings/{movieId}") public Rating ownRating(Principal user,@PathVariable int movieId) { return ratings.own(user.getName(),movieId); }
    @PutMapping("/users/me/ratings/{movieId}") public RatingResult rate(Principal user,@PathVariable int movieId,@RequestBody RatingInput input) { return ratings.rate(user.getName(),movieId,input.rating()); }
    @DeleteMapping("/users/me/ratings/{movieId}") public Mutation removeRating(Principal user,@PathVariable int movieId) { return ratings.remove(user.getName(),movieId); }
    @GetMapping("/users/me/watchlist") public List<RelatedMovie> watchlist(Principal user,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) { return graph.watchlist(user.getName(),page,size); }
    @PostMapping("/users/me/watchlist/{movieId}") public void watch(Principal user,@PathVariable int movieId) { graph.watch(user.getName(),movieId,true); }
    @DeleteMapping("/users/me/watchlist/{movieId}") public void unwatch(Principal user,@PathVariable int movieId) { graph.watch(user.getName(),movieId,false); }
    @GetMapping("/users/me/recommendations") public List<RelatedMovie> recommendations(Principal user,@RequestParam(defaultValue="20") int limit) { return graph.recommendations(user.getName(),limit); }
}
