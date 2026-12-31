package it.unipi.lsmdb.cinegraph.config;

import com.mongodb.MongoTimeoutException;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.CatalogueRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.service.AdminService;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Exercises the full Spring Security filter chain (Decision D-2, Option B / fix X-08) without live databases.
@SpringBootTest
@AutoConfigureMockMvc
@Import(SecurityConfigTests.ProbeController.class)
@TestPropertySource(properties = {
        "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
        "cinegraph.jwt.expiration-seconds=900"
})
class SecurityConfigTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private UserRepository users;

    // The real CatalogueController serves /api/movies; mock its data so no database is needed.
    @MockitoBean
    private CatalogueRepository catalogue;

    // The real AnalyticsController serves /api/insights/demand-trend; mock its data so no database is needed.
    @MockitoBean
    private AnalyticsRepository analytics;

    // The real AdminController serves /api/admin/**; mock its service so security tests stay DB-free.
    @MockitoBean
    private AdminService adminService;

    @RestController
    static class ProbeController {
        @GetMapping("/api/users/me/probe")
        Map<String, String> me(Principal principal) {
            return Map.of("userId", principal.getName());
        }

        @PutMapping("/api/users/me/probe")
        Map<String, String> updateMe(Principal principal) {
            return Map.of("updated", principal.getName());
        }

        @PatchMapping("/api/users/me/probe")
        Map<String, String> patchMe(Principal principal) {
            return Map.of("patched", principal.getName());
        }

        @PostMapping("/api/users/me/watchlist/1")
        Map<String, String> addWatchlist(Principal principal) {
            return Map.of("watchlisted", principal.getName());
        }

        @DeleteMapping("/api/users/me/watchlist/1")
        Map<String, String> removeWatchlist(Principal principal) {
            return Map.of("removed", principal.getName());
        }

        @PostMapping("/api/insights/probe")
        Map<String, String> insightsWrite() {
            return Map.of("ok", "insights-write");
        }
    }

    private static Document activeUser(String id, String role) {
        return new Document("_id", id)
                .append("passwordHash", "$2a$10$validbcrypthashplaceholder")
                .append("role", role);
    }

    private static Document historicalUser(String id) {
        return new Document("_id", id)
                .append("passwordHash", "!")
                .append("role", "USER");
    }

    @Test
    void publicEndpointsAllowAnonymousAndSkipMongoLookup() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mvc.perform(get("/api/movies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        verifyNoInteractions(users);
    }

    @Test
    void protectedRoutesRejectMissingMalformedAndExpiredTokens() throws Exception {
        mvc.perform(get("/api/users/me/probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Authentication required"));

        mvc.perform(get("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer not.a.validtoken"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid or expired token"));

        // Expired token signed with the valid secret must be rejected with 401
        String expiredToken = signExpiredToken("user-1", "USER", "test-secret-with-at-least-thirty-two-bytes!");
        mvc.perform(get("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid or expired token"));

        // Token signed with a different secret must also be rejected
        var wrongSecret = new TokenService("different-secret-with-at-least-thirty-two-bytes!");
        mvc.perform(get("/api/users/me/probe")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongSecret.issue("user-1", "USER")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid or expired token"));

        verifyNoInteractions(users);
    }

    private static String signExpiredToken(String userId, String role, String secret) throws Exception {
        var enc = java.util.Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        long pastEpoch = java.time.Instant.now().minusSeconds(60).getEpochSecond();
        String payload = enc.encodeToString(new Document("sub", userId).append("role", role).append("exp", pastEpoch)
                .toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String body = header + "." + payload;
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        return body + "." + enc.encodeToString(mac.doFinal(body.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }

    @Test
    void protectedGetRequestsAuthorizeFromJwtWithoutMongoLookup() throws Exception {
        String userToken = tokens.issue("user-1", "USER");
        String analystToken = tokens.issue("analyst-1", "ANALYST");
        String adminToken = tokens.issue("admin-1", "ADMIN");

        mvc.perform(get("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("user-1"));

        mvc.perform(get("/api/insights/demand-trend").header(HttpHeaders.AUTHORIZATION, "Bearer " + analystToken))
                .andExpect(status().isOk());

        when(adminService.health())
                .thenReturn(new Health(true, true, "mongo1:27017", List.of("mongo1:27017"), 0L, 0L, 0L));

        mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mongo").value(true));

        // Role hierarchy enforcement on GET: USER cannot access insights/admin; ANALYST cannot access admin
        mvc.perform(get("/api/insights/demand-trend").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Access denied"));

        mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Access denied"));

        mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, "Bearer " + analystToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Access denied"));

        // Core X-08 / D-2 guarantee: zero MongoDB lookups on GET requests
        verifyNoInteractions(users);
    }

    @Test
    void writeRequestsRecheckMongoAccountAndLiveRole() throws Exception {
        String userToken = tokens.issue("user-1", "USER");
        when(users.findById("user-1")).thenReturn(activeUser("user-1", "USER"));

        mvc.perform(post("/api/users/me/watchlist/1").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk());
        mvc.perform(put("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/users/me/watchlist/1").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk());

        verify(users, org.mockito.Mockito.times(4)).findById("user-1");
    }

    @Test
    void writeRequestsBlockHistoricalInactiveDeletedAndDemotedAccounts() throws Exception {
        // Historical MovieLens account (passwordHash = "!") must be rejected even if a token existed
        String historicalToken = tokens.issue("viewer-1", "USER");
        when(users.findById("viewer-1")).thenReturn(historicalUser("viewer-1"));
        mvc.perform(put("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + historicalToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid account"));

        // Deleted account (missing in MongoDB) must be rejected on writes
        String deletedToken = tokens.issue("deleted-1", "USER");
        when(users.findById("deleted-1")).thenReturn(null);
        mvc.perform(delete("/api/users/me/watchlist/1").header(HttpHeaders.AUTHORIZATION, "Bearer " + deletedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Invalid account"));

        // Demoted user: JWT still says ANALYST, but MongoDB now says USER -> 403 on write
        String demotedToken = tokens.issue("demoted-1", "ANALYST");
        when(users.findById("demoted-1")).thenReturn(activeUser("demoted-1", "USER"));
        mvc.perform(post("/api/insights/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + demotedToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Access denied"));

        // Demoted admin: JWT still says ADMIN, but MongoDB now says ANALYST -> 403 on write
        String demotedAdminToken = tokens.issue("demoted-admin", "ADMIN");
        when(users.findById("demoted-admin")).thenReturn(activeUser("demoted-admin", "ANALYST"));
        mvc.perform(post("/api/admin/movies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + demotedAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Blocked Movie\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Access denied"));

        // Admin write succeeds through real AdminController when MongoDB confirms ADMIN
        String adminToken = tokens.issue("admin-1", "ADMIN");
        when(users.findById("admin-1")).thenReturn(activeUser("admin-1", "ADMIN"));
        mvc.perform(post("/api/admin/movies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Allowed Movie\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void writeRequestsReturn503WhenMongoAuthDatabaseIsUnavailable() throws Exception {
        String userToken = tokens.issue("user-1", "USER");
        when(users.findById("user-1")).thenThrow(new MongoTimeoutException("primary unavailable"));

        mvc.perform(put("/api/users/me/probe").header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Authentication database unavailable"));
    }

    @Test
    void unmappedApiEndpointsAreDeniedByDefault() throws Exception {
        String adminToken = tokens.issue("admin-1", "ADMIN");
        mvc.perform(get("/api/unknown").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());
        verifyNoInteractions(users);
    }
}
