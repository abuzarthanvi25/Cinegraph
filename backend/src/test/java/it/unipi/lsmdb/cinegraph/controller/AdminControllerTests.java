package it.unipi.lsmdb.cinegraph.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Account;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Refresh;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Movie;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Person;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Stats;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import it.unipi.lsmdb.cinegraph.service.AdminService;
import it.unipi.lsmdb.cinegraph.service.RatingService;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import java.time.Instant;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
        "cinegraph.jwt.expiration-seconds=900"
})
class AdminControllerTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private AdminService adminService;

    @MockitoBean
    private AccountService accountService;

    @MockitoBean
    private RatingService ratingService;

    @MockitoBean
    private UserRepository users;

    private String bearer(String userId, String role) {
        return "Bearer " + tokens.issue(userId, role);
    }

    private static Document activeAccount(String id, String role) {
        return new Document("_id", id)
                .append("passwordHash", "$2a$10$validbcrypthashplaceholder")
                .append("role", role);
    }

    private static Movie sampleMovie(int id, String title) {
        return new Movie(
                id,
                title,
                2024,
                112,
                List.of("Drama"),
                "tt1234567",
                7.9,
                2000L,
                new Stats(0L, 0.0, null),
                List.of());
    }

    @Test
    void servesAllEightAdminEndpointsForVerifiedAdmin() throws Exception {
        String adminToken = bearer("admin-1", "ADMIN");
        when(users.findById("admin-1")).thenReturn(activeAccount("admin-1", "ADMIN"));

        when(adminService.health()).thenReturn(new Health(
                true, true, "mongo1:27017", List.of("mongo1:27017"), 3L, 1L, 0L));
        when(adminService.saveMovie(isNull(), any()))
                .thenReturn(new MovieResult(sampleMovie(101, "Glasshouse Summer"), false));
        when(adminService.saveMovie(eq(42), any()))
                .thenReturn(new MovieResult(sampleMovie(42, "Night Train"), true));
        when(adminService.deleteMovie(42)).thenReturn(new Mutation(true));
        when(adminService.editPerson(eq("nm0000001"), any()))
                .thenReturn(new PersonResult(new Person("nm0000001", "Ana Rossi", 1980, null, List.of()), false));
        when(ratingService.removeById("user-1:42")).thenReturn(new Mutation(true));
        when(accountService.role("user-1", "ANALYST"))
                .thenReturn(new Account("user-1", "viewer", "ANALYST", Instant.parse("2026-01-01T00:00:00Z")));
        when(adminService.refreshImdb()).thenReturn(new Refresh(1200L, 845L));

        // GET /api/admin/health uses JWT role claim without querying MongoDB users (D-2).
        mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mongo").value(true))
                .andExpect(jsonPath("$.neo4j").value(true))
                .andExpect(jsonPath("$.pendingSync").value(3))
                .andExpect(jsonPath("$.parkedSync").value(1))
                .andExpect(jsonPath("$.pendingCascades").value(0));
        verifyNoInteractions(users);

        mvc.perform(post("/api/admin/movies")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Glasshouse Summer\",\"releaseYear\":2024}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.movie.id").value(101))
                .andExpect(jsonPath("$.graphPending").value(false));

        mvc.perform(put("/api/admin/movies/42")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Night Train\",\"runtimeMinutes\":112}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.movie.id").value(42))
                .andExpect(jsonPath("$.graphPending").value(true));

        mvc.perform(delete("/api/admin/movies/42")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphPending").value(true));

        mvc.perform(put("/api/admin/people/nm0000001")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ana Rossi\",\"birthYear\":1980}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.person.id").value("nm0000001"))
                .andExpect(jsonPath("$.graphPending").value(false));

        mvc.perform(delete("/api/admin/ratings/user-1:42")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphPending").value(true));

        mvc.perform(put("/api/admin/users/user-1/role")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ANALYST\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("user-1"))
                .andExpect(jsonPath("$.role").value("ANALYST"));

        mvc.perform(post("/api/admin/ingestions")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceRows").value(1200))
                .andExpect(jsonPath("$.modifiedMovies").value(845));

        verify(adminService).deleteMovie(42);
        verify(ratingService).removeById("user-1:42");
        verify(accountService).role("user-1", "ANALYST");
    }

    @Test
    void enforcesAdminOnlyAccessAcrossAllAdminRoutes() throws Exception {
        String userToken = bearer("user-1", "USER");
        String analystToken = bearer("analyst-1", "ANALYST");
        when(users.findById("user-1")).thenReturn(activeAccount("user-1", "USER"));
        when(users.findById("analyst-1")).thenReturn(activeAccount("analyst-1", "ANALYST"));

        // Anonymous rejected with 401
        mvc.perform(get("/api/admin/health")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/movies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Blocked\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/admin/movies/42")).andExpect(status().isUnauthorized());

        // USER and ANALYST rejected with 403 on GET and mutations
        for (String token : List.of(userToken, analystToken)) {
            mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Blocked\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/admin/movies/42")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Blocked\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(delete("/api/admin/movies/42").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/admin/people/nm0000001")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Blocked\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(delete("/api/admin/ratings/u1:42").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/admin/users/u1/role")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ANALYST\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/ingestions").header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(adminService, accountService, ratingService);
    }

    @Test
    void propagatesValidation400NotFound404AndConflict409ErrorsAsJson() throws Exception {
        String adminToken = bearer("admin-1", "ADMIN");
        when(users.findById("admin-1")).thenReturn(activeAccount("admin-1", "ADMIN"));

        when(adminService.saveMovie(eq(42), any())).thenThrow(
                new ResponseStatusException(HttpStatus.CONFLICT, "Conflicting movie state"));
        mvc.perform(put("/api/admin/movies/42")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Renamed\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflicting movie state"));

        when(accountService.role("u1", "ADMIN")).thenThrow(new IllegalArgumentException("Role must be USER or ANALYST"));
        mvc.perform(put("/api/admin/users/u1/role")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Role must be USER or ANALYST"));

        when(adminService.editPerson(eq("nm404"), any())).thenThrow(new NotFoundException("Person not found"));
        mvc.perform(put("/api/admin/people/nm404")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Missing\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Person not found"));

        mvc.perform(post("/api/admin/movies")
                        .header(HttpHeaders.AUTHORIZATION, adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Malformed request"));
    }

    @Test
    void deleteMovieRejectsDemotedAdminAndReturnsIdempotentMutationResult() throws Exception {
        String demotedToken = bearer("demoted-admin", "ADMIN");
        when(users.findById("demoted-admin")).thenReturn(activeAccount("demoted-admin", "USER"));

        // D-2: DELETE is a mutation, so the live role in MongoDB overrides the JWT claim.
        mvc.perform(delete("/api/admin/movies/42")
                        .header(HttpHeaders.AUTHORIZATION, demotedToken))
                .andExpect(status().isForbidden());
        verifyNoInteractions(adminService);

        String adminToken = bearer("admin-1", "ADMIN");
        when(users.findById("admin-1")).thenReturn(activeAccount("admin-1", "ADMIN"));
        when(adminService.deleteMovie(404)).thenReturn(new Mutation(false));

        mvc.perform(delete("/api/admin/movies/404")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphPending").value(false));
        verify(adminService).deleteMovie(404);
    }
}
