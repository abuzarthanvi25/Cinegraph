package it.unipi.lsmdb.cinegraph.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.service.AdminService;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;

class FrontendControllerTests {

    private static final List<String> ALL_SPA_ROUTES = List.of(
            "/movies/42",
            "/people",
            "/people/nm0000001",
            "/login",
            "/register",
            "/for-you",
            "/account",
            "/insights",
            "/talent",
            "/admin",
            "/admin/movies/new",
            "/admin/movies/42",
            "/admin/operations");

    @Test
    void frontendControllerMatchesEveryNonRootRouteInAppJsx() throws Exception {
        Method handler = FrontendController.class.getDeclaredMethod("forwardToSpa");
        GetMapping mapping = handler.getAnnotation(GetMapping.class);
        Set<String> backendPaths = Set.of(mapping.value());

        Path appJsx = Path.of("..", "frontend", "src", "App.jsx");
        if (!Files.exists(appJsx)) {
            appJsx = Path.of("frontend", "src", "App.jsx");
        }
        assertTrue(Files.exists(appJsx), "Expected frontend/src/App.jsx to exist for route parity check");

        String source = Files.readString(appJsx, StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("path=\"([^\"]+)\"").matcher(source);
        int checkedRoutes = 0;
        while (matcher.find()) {
            String reactPath = matcher.group(1);
            if ("/".equals(reactPath) || "*".equals(reactPath)) {
                continue;
            }
            // Convert React Router ":param" segments to Spring MVC "{param}" syntax.
            String springPath = reactPath.replaceAll(":([A-Za-z0-9_]+)", "{$1}");
            assertTrue(
                    backendPaths.contains(springPath),
                    "React Router path " + reactPath + " missing from FrontendController @GetMapping");
            checkedRoutes++;
        }
        assertEquals(13, checkedRoutes);
        assertEquals(13, backendPaths.size());
    }

    // Verifies MockMvc forwarding and non-interception when static/index.html is absent (dev/test default).
    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {
            "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
            "cinegraph.jwt.expiration-seconds=900",
            "spring.web.resources.static-locations=classpath:/__empty-spa-test__/"
    })
    class WhenProductionBuildIsAbsent {

        @Autowired
        private MockMvc mvc;

        @Autowired
        private TokenService tokens;

        @MockitoBean
        private AdminService adminService;

        @Test
        void forwardsAllThirteenSpaRoutesToIndexHtml() throws Exception {
            for (String route : ALL_SPA_ROUTES) {
                mvc.perform(get(route))
                        .andExpect(status().isOk())
                        .andExpect(forwardedUrl("/index.html"));
            }
        }

        @Test
        void rootAndUnknownPathsReturn404WithoutForwardingLoopWhenStaticBuildIsAbsent() throws Exception {
            mvc.perform(get("/"))
                    .andExpect(status().isNotFound())
                    .andExpect(forwardedUrl(null))
                    .andExpect(jsonPath("$.status").value(404));

            mvc.perform(get("/assets/missing-chunk.js"))
                    .andExpect(status().isNotFound())
                    .andExpect(forwardedUrl(null));

            mvc.perform(get("/does-not-exist"))
                    .andExpect(status().isNotFound())
                    .andExpect(forwardedUrl(null));
        }

        @Test
        void doesNotInterceptApiSwaggerOrAdminSecurityRules() throws Exception {
            when(adminService.health()).thenReturn(new Health(
                    true, true, "mongo1:27017", List.of("mongo1:27017"), 0L, 0L, 0L));

            // Anonymous /api/admin/health -> 401 (never forwarded to /index.html)
            mvc.perform(get("/api/admin/health"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(forwardedUrl(null));

            // USER / ANALYST -> 403
            mvc.perform(get("/api/admin/health")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issue("u1", "USER")))
                    .andExpect(status().isForbidden())
                    .andExpect(forwardedUrl(null));
            mvc.perform(get("/api/admin/health")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issue("a1", "ANALYST")))
                    .andExpect(status().isForbidden())
                    .andExpect(forwardedUrl(null));

            // ADMIN -> 200 JSON from AdminController
            mvc.perform(get("/api/admin/health")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.issue("adm", "ADMIN")))
                    .andExpect(status().isOk())
                    .andExpect(forwardedUrl(null))
                    .andExpect(jsonPath("$.mongo").value(true));

            // OpenAPI / Swagger endpoints are not hijacked by FrontendController
            mvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andExpect(forwardedUrl(null))
                    .andExpect(jsonPath("$.openapi").exists());
            mvc.perform(get("/swagger-ui/index.html"))
                    .andExpect(status().isOk())
                    .andExpect(forwardedUrl(null));
        }
    }

    // Verifies real Tomcat servlet forwarding, root welcome-page serving, and static asset delivery
    // against a temporary production-like static directory containing index.html and /assets/*.js.
    @Nested
    @SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
    @TestPropertySource(properties = {
            "cinegraph.jwt.secret=test-secret-with-at-least-thirty-two-bytes!",
            "cinegraph.jwt.expiration-seconds=900"
    })
    class WhenProductionBuildIsPresent {

        private static final String SPA_MARKER = "CineGraph-SPA-Test-Shell";
        private static final String ASSET_BODY = "console.log('cinegraph-asset');";
        private static Path tempStaticDir;

        @DynamicPropertySource
        static void configureStaticBuild(DynamicPropertyRegistry registry) throws IOException {
            tempStaticDir = Files.createTempDirectory("cinegraph-spa-static-");
            Files.writeString(
                    tempStaticDir.resolve("index.html"),
                    "<!doctype html><html><body><div id=\"root\">" + SPA_MARKER + "</div></body></html>",
                    StandardCharsets.UTF_8);
            Path assetsDir = Files.createDirectory(tempStaticDir.resolve("assets"));
            Files.writeString(assetsDir.resolve("app-test.js"), ASSET_BODY, StandardCharsets.UTF_8);

            String location = tempStaticDir.toUri().toString();
            if (!location.endsWith("/")) {
                location = location + "/";
            }
            String staticLocation = location;
            registry.add("spring.web.resources.static-locations", () -> staticLocation);
        }

        @AfterAll
        static void cleanupStaticDir() throws IOException {
            if (tempStaticDir != null && Files.exists(tempStaticDir)) {
                try (Stream<Path> walk = Files.walk(tempStaticDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // Best-effort cleanup of temp test directory.
                        }
                    });
                }
            }
        }

        @LocalServerPort
        private int port;

        @Autowired
        private TokenService tokens;

        @MockitoBean
        private AdminService adminService;

        private final HttpClient http = HttpClient.newHttpClient();

        private HttpResponse<String> getPath(String path, String bearerToken) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .GET();
            if (bearerToken != null) {
                builder.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
            }
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }

        @Test
        void servesRootAllSpaRoutesStaticAssetsAndPreservesApiAndSwagger() throws Exception {
            when(adminService.health()).thenReturn(new Health(
                    true, true, "mongo1:27017", List.of("mongo1:27017"), 1L, 0L, 0L));

            // Root / serves index.html via Spring Boot welcome page with zero forwarding loop.
            HttpResponse<String> root = getPath("/", null);
            assertEquals(200, root.statusCode());
            assertTrue(root.body().contains(SPA_MARKER));

            // All 13 SPA routes dispatch forward:/index.html and return the built SPA HTML.
            for (String route : ALL_SPA_ROUTES) {
                HttpResponse<String> response = getPath(route, null);
                assertEquals(200, response.statusCode(), "Expected 200 for SPA route " + route);
                assertTrue(response.body().contains(SPA_MARKER), "Expected SPA HTML for " + route);
            }

            // Static /assets/** served directly, never replaced by index.html.
            HttpResponse<String> asset = getPath("/assets/app-test.js", null);
            assertEquals(200, asset.statusCode());
            assertEquals(ASSET_BODY, asset.body());

            // Unknown non-SPA path returns 404 JSON, confirming no broad wildcard catch-all.
            HttpResponse<String> unknown = getPath("/not-a-spa-route", null);
            assertEquals(404, unknown.statusCode());
            assertFalse(unknown.body().contains(SPA_MARKER));

            // /api/admin/health enforces ADMIN-only auth and never serves index.html.
            HttpResponse<String> anonApi = getPath("/api/admin/health", null);
            assertEquals(401, anonApi.statusCode());
            assertFalse(anonApi.body().contains(SPA_MARKER));

            HttpResponse<String> userApi = getPath("/api/admin/health", tokens.issue("u1", "USER"));
            assertEquals(403, userApi.statusCode());
            assertFalse(userApi.body().contains(SPA_MARKER));

            HttpResponse<String> adminApi = getPath("/api/admin/health", tokens.issue("adm", "ADMIN"));
            assertEquals(200, adminApi.statusCode());
            assertTrue(adminApi.body().contains("\"pendingSync\":1"));
            assertFalse(adminApi.body().contains(SPA_MARKER));

            // /v3/api-docs and /swagger-ui/index.html are not intercepted.
            HttpResponse<String> apiDocs = getPath("/v3/api-docs", null);
            assertEquals(200, apiDocs.statusCode());
            assertTrue(apiDocs.body().contains("\"openapi\""));
            assertFalse(apiDocs.body().contains(SPA_MARKER));

            HttpResponse<String> swagger = getPath("/swagger-ui/index.html", null);
            assertEquals(200, swagger.statusCode());
            assertFalse(swagger.body().contains(SPA_MARKER));
        }
    }
}
