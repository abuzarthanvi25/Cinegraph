package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphRepository;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
        "cinegraph.jwt.expiration-seconds=900"
})
class GraphControllerTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private GraphRepository graph;

    @MockitoBean
    private UserRepository users;

    private String bearer(String userId, String role) {
        return "Bearer " + tokens.issue(userId, role);
    }

    private static Map<String, Object> movie(long id, String title) {
        return Map.of("id", id, "title", title, "year", 1994L, "score", 10L);
    }

    @Test
    void alsoLikedIsPublic() throws Exception {
        when(graph.alsoLiked(318, 20)).thenReturn(List.of(movie(356, "Forrest Gump (1994)")));

        mvc.perform(get("/api/movies/318/also-liked"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(356))
                .andExpect(jsonPath("$[0].year").value(1994))
                .andExpect(jsonPath("$[0].score").value(10));
        verifyNoInteractions(users);
    }

    @Test
    void castingNeedsAnalystRole() throws Exception {
        when(graph.casting("nm0000229", 2, 20)).thenReturn(List.of(
                Map.of("id", "nm0000158", "name", "Tom Hanks", "sharedCollaborators", 3L)));

        mvc.perform(get("/api/insights/casting/nm0000229"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/insights/casting/nm0000229").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/insights/casting/nm0000229").header(HttpHeaders.AUTHORIZATION, bearer("a1", "ANALYST")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Tom Hanks"))
                .andExpect(jsonPath("$[0].sharedCollaborators").value(3));
    }

    @Test
    void recommendationsAndWatchlistUseTheTokenUser() throws Exception {
        when(graph.recommendations("u1", 10)).thenReturn(List.of(movie(1, "Toy Story (1995)")));
        when(graph.watchlist("u1", 0, 20)).thenReturn(List.of(movie(2, "Jumanji (1995)")));

        mvc.perform(get("/api/users/me/recommendations").param("limit", "10")
                        .header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("Toy Story (1995)"));
        mvc.perform(get("/api/users/me/watchlist").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(2));
        mvc.perform(get("/api/users/me/watchlist"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void watchStatusForOneMovieNeedsNoMongoLookup() throws Exception {
        when(graph.isWatchlisted("u1", 318)).thenReturn(true);

        mvc.perform(get("/api/users/me/watchlist/318").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchlisted").value(true));
        verifyNoInteractions(users);
    }

    @Test
    void watchlistWritesRecheckTheAccountAndReturn404WhenNotInGraph() throws Exception {
        when(users.findById("u1")).thenReturn(new Document("_id", "u1")
                .append("passwordHash", "$2a$10$validbcrypthashplaceholder")
                .append("role", "USER"));
        when(graph.watch("u1", 1, true)).thenReturn(true);
        when(graph.watch("u1", 1, false)).thenReturn(true);
        when(graph.watch("u1", 99, true)).thenReturn(false);

        mvc.perform(post("/api/users/me/watchlist/1").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/users/me/watchlist/1").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/users/me/watchlist/99").header(HttpHeaders.AUTHORIZATION, bearer("u1", "USER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("User or movie not in the graph yet"));
        verify(graph).watch("u1", 1, true);
        verify(graph).watch("u1", 1, false);
    }
}
