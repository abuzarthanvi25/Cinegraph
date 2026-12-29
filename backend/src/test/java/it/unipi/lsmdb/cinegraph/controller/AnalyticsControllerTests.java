package it.unipi.lsmdb.cinegraph.controller;

import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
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

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
        "cinegraph.jwt.expiration-seconds=900"
})
class AnalyticsControllerTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private AnalyticsRepository repository;

    @MockitoBean
    private UserRepository users;

    private String bearer(String role) {
        return "Bearer " + tokens.issue("test-" + role.toLowerCase(), role);
    }

    @Test
    void servesAllFourEndpointsWithExplicitParametersAndExpectedJson() throws Exception {
        when(repository.trend(List.of("Drama", "Comedy"), 2020, 2023)).thenReturn(List.of(
                new Document("genre", "Drama").append("year", 2020)
                        .append("ratings", 2).append("avgRating", 4.5).append("growthPct", null)));
        when(repository.supply(2000, 2005, 2)).thenReturn(List.of(
                new Document("genre", "Drama").append("titles", 3)
                        .append("ratings", 5).append("ratingsPerTitle", 1.67).append("avgRating", 4.4)));
        when(repository.underDiscovered("Drama", 5, 500L, 10)).thenReturn(List.of(
                new Document("id", 3).append("title", "Third Film (2002)")
                        .append("avgRating", 5.0).append("ratings", 10)
                        .append("imdbVotes", 300).append("genreAverage", 4.4).append("lift", 0.6)));
        when(repository.talent("DIRECTOR", "Drama", 1995, 2, 15)).thenReturn(List.of(
                new Document("id", "nm0000001").append("name", "Person 1")
                        .append("films", 2).append("ratings", 4).append("avgRating", 4.25)));

        mvc.perform(get("/api/insights/demand-trend")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ANALYST"))
                        .param("genres", "Drama", "Comedy")
                        .param("from", "2020")
                        .param("to", "2023"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].genre").value("Drama"))
                .andExpect(jsonPath("$[0].year").value(2020))
                .andExpect(jsonPath("$[0].ratings").value(2))
                .andExpect(jsonPath("$[0].avgRating").value(4.5))
                .andExpect(jsonPath("$[0].growthPct").isEmpty());

        mvc.perform(get("/api/insights/supply-gap")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ANALYST"))
                        .param("yearFrom", "2000")
                        .param("yearTo", "2005")
                        .param("minTitles", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].genre").value("Drama"))
                .andExpect(jsonPath("$[0].titles").value(3))
                .andExpect(jsonPath("$[0].ratingsPerTitle").value(1.67))
                .andExpect(jsonPath("$[0].avgRating").value(4.4));

        mvc.perform(get("/api/insights/under-discovered")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN"))
                        .param("genre", "Drama")
                        .param("minRatings", "5")
                        .param("maxVotes", "500")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].title").value("Third Film (2002)"))
                .andExpect(jsonPath("$[0].genreAverage").value(4.4))
                .andExpect(jsonPath("$[0].lift").value(0.6));

        mvc.perform(get("/api/insights/talent")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN"))
                        .param("role", "DIRECTOR")
                        .param("genre", "Drama")
                        .param("yearFrom", "1995")
                        .param("minFilms", "2")
                        .param("limit", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("nm0000001"))
                .andExpect(jsonPath("$[0].name").value("Person 1"))
                .andExpect(jsonPath("$[0].films").value(2))
                .andExpect(jsonPath("$[0].avgRating").value(4.25));

        // Decision D-2: protected GET insight endpoints must never query MongoDB users for auth.
        verifyNoInteractions(users);
    }

    @Test
    void appliesExpectedDefaultParametersForAllFourEndpoints() throws Exception {
        String analyst = bearer("ANALYST");

        mvc.perform(get("/api/insights/demand-trend").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isOk());
        mvc.perform(get("/api/insights/supply-gap").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isOk());
        mvc.perform(get("/api/insights/under-discovered").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isOk());
        mvc.perform(get("/api/insights/talent").header(HttpHeaders.AUTHORIZATION, analyst))
                .andExpect(status().isOk());

        verify(repository).trend(List.of(), 2000, 2026);
        verify(repository).supply(2000, 2026, 5);
        verify(repository).underDiscovered("Drama", 20, 10000L, 20);
        verify(repository).talent("ACTOR", null, 2000, 3, 20);
        verifyNoInteractions(users);
    }

    @Test
    void invalidParametersReturn400Json() throws Exception {
        String analyst = bearer("ANALYST");

        mvc.perform(get("/api/insights/demand-trend")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("from", "2025").param("to", "2020"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mvc.perform(get("/api/insights/supply-gap")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("minTitles", "0"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/insights/under-discovered")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("maxVotes", "-1"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/insights/talent")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("role", "PRODUCER"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/insights/talent")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("limit", "500"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/insights/demand-trend")
                        .header(HttpHeaders.AUTHORIZATION, analyst)
                        .param("from", "not-a-year"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(repository);
        verifyNoInteractions(users);
    }

    @Test
    void enforcesAnalystOrAdminRoleAcrossAllFourEndpoints() throws Exception {
        List<String> paths = List.of(
                "/api/insights/demand-trend",
                "/api/insights/supply-gap",
                "/api/insights/under-discovered",
                "/api/insights/talent");

        String userToken = bearer("USER");
        String analystToken = bearer("ANALYST");
        String adminToken = bearer("ADMIN");

        for (String path : paths) {
            mvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, userToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403));

            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, analystToken))
                    .andExpect(status().isOk());

            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, adminToken))
                    .andExpect(status().isOk());
        }

        verifyNoInteractions(users);
    }
}
