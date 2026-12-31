package it.unipi.lsmdb.cinegraph.service;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Auth;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Credit;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonInput;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

// End-to-end integration tests for Step 5b Admin & Operations workflows.
// Part 1 exercises real Spring Security + AdminController + AdminService + RatingCascadeService
// against a uniquely named disposable MongoDB replica-set database (with GraphSyncRepository mocked).
// Part 2 exercises live MongoDB -> SyncService -> GraphSyncRepository -> Neo4j 5 synchronization
// ONLY when Neo4j is reachable and verified completely empty (0 nodes), cleaning up in finally.
class AdminWorkflowIntegrationTests {

    private static final String DEFAULT_REPLICA_BASE =
            "mongodb://mongo1:27017,mongo2:27018,mongo3:27019/";
    private static final String DEFAULT_REPLICA_QUERY =
            "?replicaSet=rs0&w=majority&journal=true&serverSelectionTimeoutMS=2000";

    private static String replicaUri(String dbName) {
        String customHost = System.getenv("TEST_REPLICA_MONGO_BASE");
        String base = (customHost != null && !customHost.isBlank()) ? customHost : DEFAULT_REPLICA_BASE;
        if (!base.endsWith("/")) {
            base = base + "/";
        }
        return base + dbName + DEFAULT_REPLICA_QUERY;
    }

    private static void initializeMongoSchema(MongoDatabase db) {
        for (String name : List.of("movies", "ratings", "people", "users", "pending_sync")) {
            db.createCollection(name);
        }
        db.getCollection("ratings").createIndex(new Document("movieId", 1));
        db.getCollection("ratings").createIndex(new Document("userId", 1).append("ratedAt", -1));
        db.getCollection("movies").createIndex(new Document("movieRoles.personId", 1));
        db.getCollection("movies").createIndex(
                new Document("imdbId", 1),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(new Document("imdbId", new Document("$type", "string"))));
        db.getCollection("people").createIndex(new Document("knownFor.movieId", 1));
        db.getCollection("users").createIndex(new Document("username", 1), new IndexOptions().unique(true));
        db.getCollection("pending_sync").createIndex(
                new Document("sequence", 1),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(new Document("sequence", new Document("$type", "number"))));
        db.getCollection("pending_sync").insertOne(new Document("_id", "sequence").append("value", 0L));
    }

    private static void dropDatabaseQuietly(String dbName) {
        try (MongoClient client = MongoClients.create(replicaUri(dbName))) {
            client.getDatabase(dbName).drop();
        } catch (RuntimeException ignored) {
            // Best-effort cleanup of disposable test database.
        }
    }

    // Part 1: Full HTTP/Spring Security/MongoDB replica-set lifecycle with mocked GraphSyncRepository.
    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {
            "cinegraph.jwt.secret=integration-test-secret-with-at-least-32-bytes!",
            "cinegraph.jwt.expiration-seconds=900",
            "cinegraph.admin.username=",
            "cinegraph.admin.password=",
            "cinegraph.sync.enabled=false"
    })
    class HttpAndMongoReplicaLifecycle {

        private static final String DISPOSABLE_DB =
                "cinegraph_test_admin_http_" + UUID.randomUUID().toString().replace("-", "");

        @DynamicPropertySource
        static void configureDisposableMongo(DynamicPropertyRegistry registry) {
            registry.add("spring.mongodb.uri", () -> replicaUri(DISPOSABLE_DB));
        }

        @AfterAll
        static void dropDisposableMongo() {
            dropDatabaseQuietly(DISPOSABLE_DB);
        }

        @Autowired
        private MockMvc mvc;

        @Autowired
        private MongoTemplate mongoTemplate;

        @Autowired
        private BCryptPasswordEncoder passwordEncoder;

        @Autowired
        private RatingCascadeService cascades;

        @Autowired
        private RatingService ratingService;

        @Autowired
        private SyncService syncService;

        @MockitoBean
        private GraphSyncRepository graphSync;

        @BeforeEach
        void resetDisposableDatabase() {
            try {
                Document hello = mongoTemplate.getDb().runCommand(new Document("hello", 1));
                assumeTrue(
                        hello.getString("setName") != null,
                        "MongoDB replica set rs0 required for transactional integration tests");
            } catch (MongoException unavailable) {
                assumeTrue(false, "Local MongoDB replica set unavailable: " + unavailable.getMessage());
                return;
            }

            mongoTemplate.getDb().drop();
            initializeMongoSchema(mongoTemplate.getDb());

            reset(graphSync);
            when(graphSync.ping()).thenReturn(true);
            doAnswer(inv -> {
                Consumer<?> callback = inv.getArgument(1);
                callback.accept(null);
                return null;
            }).when(graphSync).apply(anyLong(), any());
        }

        private void insertUser(String id, String username, String password, String role) {
            String hash = "!".equals(password) ? "!" : passwordEncoder.encode(password);
            mongoTemplate.getCollection("users").insertOne(new Document("_id", id)
                    .append("username", username)
                    .append("passwordHash", hash)
                    .append("role", role)
                    .append("registrationDate", new Date()));
        }

        private void insertPerson(String id, String name, Integer birthYear, List<Document> knownFor) {
            mongoTemplate.getCollection("people").insertOne(new Document("_id", id)
                    .append("name", name)
                    .append("birthYear", birthYear)
                    .append("deathYear", null)
                    .append("knownFor", knownFor));
        }

        private String loginToken(String username, String password) throws Exception {
            MvcResult res = mvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                    .andExpect(status().isOk())
                    .andReturn();
            return Document.parse(res.getResponse().getContentAsString()).getString("token");
        }

        @Test
        void movieCreateEditMultiBatchCascadePersonRenameAndDeleteLifecycle() throws Exception {
            insertUser("admin-1", "rootadmin", "AdminPass123!", "ADMIN");
            insertPerson("nm0000001", "Luca Bianchi", 1971, List.of());
            insertPerson("nm0000002", "Ana Rossi", 1985, List.of());

            String adminBearer = "Bearer " + loginToken("rootadmin", "AdminPass123!");

            // 1. Create movie via HTTP POST /api/admin/movies.
            MvcResult createRes = mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "title": "Harbor Lights",
                                      "releaseYear": 2024,
                                      "runtimeMinutes": 112,
                                      "genres": ["Drama", "Thriller"],
                                      "imdbId": "tt1234567",
                                      "imdbRating": 7.9,
                                      "imdbVotes": 2000,
                                      "movieRoles": [
                                        {"personId": "nm0000001", "roleType": "DIRECTOR"},
                                        {"personId": "nm0000002", "roleType": "ACTOR"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movie.title").value("Harbor Lights"))
                    .andExpect(jsonPath("$.graphPending").value(false))
                    .andReturn();

            int movieId = Document.parse(createRes.getResponse().getContentAsString())
                    .get("movie", Document.class)
                    .getInteger("id");

            // Attach movie to person's knownFor and seed 1,050 ratings (> 2 x 500 batches).
            mongoTemplate.getCollection("people").updateOne(
                    eq("_id", "nm0000001"),
                    new Document("$set", new Document("knownFor", List.of(
                            new Document("movieId", movieId).append("title", "Harbor Lights")))));

            int totalRatings = 1050;
            List<Document> ratingBatch = new ArrayList<>(totalRatings);
            for (int i = 0; i < totalRatings; i++) {
                ratingBatch.add(new Document("_id", "u" + i + ":" + movieId)
                        .append("userId", "u" + i)
                        .append("movieId", movieId)
                        .append("title", "Harbor Lights")
                        .append("genres", List.of("Drama", "Thriller"))
                        .append("rating", 4.0)
                        .append("ratedAt", new Date()));
            }
            mongoTemplate.getCollection("ratings").insertMany(ratingBatch);
            mongoTemplate.getCollection("movies").updateOne(
                    eq("_id", movieId),
                    new Document("$set", new Document("ratingStats",
                            new Document("count", (long) totalRatings)
                                    .append("sum", totalRatings * 4.0)
                                    .append("avg", 4.0))));

            // 2. Edit movie title & genres -> inline budget runs first batches, scheduler drain finishes rest.
            mvc.perform(put("/api/admin/movies/" + movieId)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "title": "Harbor Lights Restored",
                                      "releaseYear": 2024,
                                      "runtimeMinutes": 115,
                                      "genres": ["Drama", "Mystery"],
                                      "imdbId": "tt1234567",
                                      "imdbRating": 8.0,
                                      "imdbVotes": 2200,
                                      "movieRoles": [
                                        {"personId": "nm0000001", "roleType": "DIRECTOR"},
                                        {"personId": "nm0000002", "roleType": "ACTOR"}
                                      ]
                                    }
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.movie.title").value("Harbor Lights Restored"))
                    .andExpect(jsonPath("$.graphPending").value(false));

            cascades.drainPending(10);
            assertEquals(0L, cascades.pendingCount());
            assertEquals(
                    (long) totalRatings,
                    mongoTemplate.getCollection("ratings").countDocuments(new Document("movieId", movieId)
                            .append("title", "Harbor Lights Restored")
                            .append("genres", List.of("Drama", "Mystery"))));
            Document director = mongoTemplate.getCollection("people").find(eq("_id", "nm0000001")).first();
            assertEquals(
                    "Harbor Lights Restored",
                    director.getList("knownFor", Document.class).getFirst().getString("title"));

            // 3. Edit person name -> propagates to movies.movieRoles via PERSON/SYNC cascade.
            mvc.perform(put("/api/admin/people/nm0000001")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Luca Bianchi Sr.\",\"birthYear\":1971,\"deathYear\":null}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.person.name").value("Luca Bianchi Sr."));

            cascades.drainPending(10);
            Document updatedMovie = mongoTemplate.getCollection("movies").find(eq("_id", movieId)).first();
            assertEquals(
                    "Luca Bianchi Sr.",
                    updatedMovie.getList("movieRoles", Document.class).getFirst().getString("name"));

            // 4. Delete movie -> multi-batch X-06 rating cleanup removes all 1,050 ratings safely.
            mvc.perform(delete("/api/admin/movies/" + movieId)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.graphPending").value(false));

            cascades.drainPending(10);
            assertEquals(0L, cascades.pendingCount());
            assertNull(mongoTemplate.getCollection("movies").find(eq("_id", movieId)).first());
            assertEquals(0L, mongoTemplate.getCollection("ratings").countDocuments(eq("movieId", movieId)));
            Document directorAfterDelete = mongoTemplate.getCollection("people").find(eq("_id", "nm0000001")).first();
            assertTrue(directorAfterDelete.getList("knownFor", Document.class).isEmpty());

            // Repeated DELETE is idempotent.
            mvc.perform(delete("/api/admin/movies/" + movieId)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.graphPending").value(false));
        }

        @Test
        void enforcesAdminAuthorizationD2LiveRoleRechecksAndInactiveHistoricalRestrictions() throws Exception {
            insertUser("admin-1", "rootadmin", "AdminPass123!", "ADMIN");
            insertUser("analyst-1", "analyst1", "AnalystPass1!", "ANALYST");
            insertUser("user-1", "viewer1", "ViewerPass1!", "USER");
            insertUser("hist-1", "viewer_legacy", "!", "USER");

            String adminBearer = "Bearer " + loginToken("rootadmin", "AdminPass123!");
            String analystBearer = "Bearer " + loginToken("analyst1", "AnalystPass1!");
            String userBearer = "Bearer " + loginToken("viewer1", "ViewerPass1!");

            // Historical MovieLens account cannot authenticate.
            mvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"viewer_legacy\",\"password\":\"!\"}"))
                    .andExpect(status().isUnauthorized());

            // Anonymous -> 401; USER and ANALYST -> 403 on admin routes.
            mvc.perform(get("/api/admin/health")).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, userBearer))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, analystBearer))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, analystBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Blocked\"}"))
                    .andExpect(status().isForbidden());

            // Verified ADMIN can promote USER -> ANALYST.
            mvc.perform(put("/api/admin/users/user-1/role")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ANALYST\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.role").value("ANALYST"));

            // D-2 live role recheck: demoting admin-1 in MongoDB immediately blocks writes with existing JWT.
            mongoTemplate.getCollection("users").updateOne(
                    eq("_id", "admin-1"),
                    new Document("$set", new Document("role", "USER")));

            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Should Fail\"}"))
                    .andExpect(status().isForbidden());

            // Deleting admin-1 in MongoDB immediately rejects writes with 401.
            mongoTemplate.getCollection("users").deleteOne(eq("_id", "admin-1"));
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Should Also Fail\"}"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void validates400And404And409ErrorsAndRecoversOutboxAfterSimulatedGraphOutage() throws Exception {
            insertUser("admin-1", "rootadmin", "AdminPass123!", "ADMIN");
            String adminBearer = "Bearer " + loginToken("rootadmin", "AdminPass123!");

            // 400 validation errors
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"   \"}"))
                    .andExpect(status().isBadRequest());
            mvc.perform(put("/api/admin/users/admin-1/role")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"role\":\"ADMIN\"}"))
                    .andExpect(status().isBadRequest());

            // 404 missing entities
            mvc.perform(put("/api/admin/movies/999999")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Missing\"}"))
                    .andExpect(status().isNotFound());
            mvc.perform(put("/api/admin/people/nm9999999")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Ghost\"}"))
                    .andExpect(status().isNotFound());

            // First create with imdbId succeeds; duplicate imdbId -> 409 Conflict via unique partial index.
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Unique One\",\"imdbId\":\"tt7777777\"}"))
                    .andExpect(status().isOk());
            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Duplicate IMDb\",\"imdbId\":\"tt7777777\"}"))
                    .andExpect(status().isConflict());

            // Simulated Neo4j outage: MongoDB write still succeeds with graphPending=true and backlog=1.
            when(graphSync.ping()).thenReturn(false);
            doThrow(new RuntimeException("Neo4j unreachable")).when(graphSync).apply(anyLong(), any());

            mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Queued During Outage\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.graphPending").value(true));

            mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.mongo").value(true))
                    .andExpect(jsonPath("$.neo4j").value(false))
                    .andExpect(jsonPath("$.pendingSync").value(1));

            // Restore Neo4j reachability and drain outbox -> backlog drops to 0.
            reset(graphSync);
            when(graphSync.ping()).thenReturn(true);
            doAnswer(inv -> {
                Consumer<?> callback = inv.getArgument(1);
                callback.accept(null);
                return null;
            }).when(graphSync).apply(anyLong(), any());

            syncService.drain(20);
            mvc.perform(get("/api/admin/health").header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.neo4j").value(true))
                    .andExpect(jsonPath("$.pendingSync").value(0));
        }

        @Test
        void concurrentMovieEditAndRatingMaintainAccurateStatsAndTitlePropagation() throws Exception {
            insertUser("admin-1", "rootadmin", "AdminPass123!", "ADMIN");
            insertUser("rater-1", "rater1", "RaterPass1!", "USER");
            String adminBearer = "Bearer " + loginToken("rootadmin", "AdminPass123!");

            MvcResult created = mvc.perform(post("/api/admin/movies")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"Before Race\",\"releaseYear\":2022,\"genres\":[\"Drama\"]}"))
                    .andExpect(status().isOk())
                    .andReturn();
            int movieId = Document.parse(created.getResponse().getContentAsString())
                    .get("movie", Document.class)
                    .getInteger("id");

            CyclicBarrier barrier = new CyclicBarrier(2);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Callable<Integer> editTask = () -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return mvc.perform(put("/api/admin/movies/" + movieId)
                                    .header(HttpHeaders.AUTHORIZATION, adminBearer)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"title\":\"After Race\",\"releaseYear\":2022,\"genres\":[\"Sci-Fi\"]}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                };
                Callable<Double> rateTask = () -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return ratingService.rate("rater-1", movieId, 4.5).rating().rating();
                };

                Future<Integer> editStatus = pool.submit(editTask);
                Future<Double> ratedScore = pool.submit(rateTask);

                assertEquals(200, editStatus.get(15, TimeUnit.SECONDS));
                assertEquals(4.5, ratedScore.get(15, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }

            cascades.drainPending(10);
            Document movie = mongoTemplate.getCollection("movies").find(eq("_id", movieId)).first();
            assertEquals("After Race", movie.getString("title"));
            assertEquals(1L, ((Number) movie.get("ratingStats", Document.class).get("count")).longValue());
            Document rating = mongoTemplate.getCollection("ratings").find(eq("_id", "rater-1:" + movieId)).first();
            assertNotNull(rating);
            assertEquals(4.5, ((Number) rating.get("rating")).doubleValue());
            // Regardless of which transaction won first, the rating copy converges to the final movie title/genres.
            assertEquals("After Race", rating.getString("title"));
            assertEquals(List.of("Sci-Fi"), rating.getList("genres", String.class));
        }
    }

    // Part 2: Real MongoDB -> SyncService -> GraphSyncRepository -> Neo4j 5 integration test.
    // Runs ONLY when Neo4j is reachable and verified completely empty (0 nodes), protecting persistent graphs.
    @Nested
    class LiveMongoToNeo4jSync {

        @Test
        void replaysUserPersonMovieRatingAndMovieDeleteToLiveNeo4jAndCleansUp() {
            String dbName = "cinegraph_test_neo4j_sync_" + UUID.randomUUID().toString().replace("-", "");
            String neoUri = System.getenv().getOrDefault("NEO4J_URI", "bolt://localhost:7687");
            String neoUser = System.getenv().getOrDefault("NEO4J_USER", "neo4j");
            String neoPass = System.getenv().getOrDefault("NEO4J_PASSWORD", "devpassword");

            try (MongoClient mongoClient = MongoClients.create(replicaUri(dbName));
                 Driver neoDriver = GraphDatabase.driver(neoUri, AuthTokens.basic(neoUser, neoPass))) {

                MongoDatabase db = mongoClient.getDatabase(dbName);
                try {
                    Document hello = db.runCommand(new Document("hello", 1));
                    assumeTrue(hello.getString("setName") != null, "MongoDB replica set rs0 unavailable");
                } catch (MongoException unavailable) {
                    assumeTrue(false, "MongoDB unavailable: " + unavailable.getMessage());
                    return;
                }

                long existingNeoNodes;
                try (Session session = neoDriver.session()) {
                    existingNeoNodes = session.run("MATCH (n) RETURN count(n) AS nodes")
                            .single()
                            .get("nodes")
                            .asLong();
                } catch (RuntimeException unavailable) {
                    assumeTrue(false, "Live Neo4j unavailable: " + unavailable.getMessage());
                    return;
                }
                assumeTrue(
                        existingNeoNodes == 0L,
                        "Neo4j contains " + existingNeoNodes
                                + " existing nodes; refusing to modify a non-empty graph database");

                try {
                    initializeMongoSchema(db);
                    MongoTemplate template = new MongoTemplate(mongoClient, dbName);
                    MutationRepository mutationRepo = new MutationRepository(mongoClient, template);
                    UserRepository userRepo = new UserRepository(template);
                    GraphSyncRepository graphSync = new GraphSyncRepository(neoDriver);
                    SyncService sync = new SyncService(mutationRepo, graphSync);
                    RatingCascadeService cascades = new RatingCascadeService(mutationRepo);
                    TokenService tokens = new TokenService("live-neo4j-test-secret-with-at-least-32-bytes!");
                    AccountService accounts = new AccountService(
                            userRepo, mutationRepo, sync, new BCryptPasswordEncoder(4), tokens);
                    RatingService ratings = new RatingService(mutationRepo, sync);
                    AdminService admin = new AdminService(mutationRepo, graphSync, sync, cascades, "");

                    // 1. Register user -> (:User) synced to Neo4j.
                    Auth registered = accounts.register(new Credentials("liveviewer", "LivePass123!"));
                    String userId = registered.account().id();
                    assertFalse(registered.graphPending());

                    // 2. Seed person in MongoDB and edit via AdminService -> (:Person) synced to Neo4j.
                    db.getCollection("people").insertOne(new Document("_id", "nm0000101")
                            .append("name", "Elena Varga")
                            .append("birthYear", 1982)
                            .append("deathYear", null)
                            .append("knownFor", List.of()));
                    admin.editPerson("nm0000101", new PersonInput("Elena Varga", 1982, null));

                    // 3. Create movie with credit -> (:Movie) and [:ACTED_IN] synced to Neo4j.
                    MovieResult created = admin.saveMovie(null, new MovieInput(
                            "Live Graph Film",
                            2025,
                            104,
                            List.of("Drama"),
                            "tt9991111",
                            8.2,
                            500L,
                            List.of(new Credit("nm0000101", "ACTOR"))));
                    int movieId = created.movie().id();
                    assertFalse(created.graphPending());

                    // 4. Rate movie -> (:User)-[:RATED {rating: 4.5}]->(:Movie) synced to Neo4j.
                    assertFalse(ratings.rate(userId, movieId, 4.5).graphPending());

                    try (Session session = neoDriver.session()) {
                        long edges = session.run(
                                """
                                MATCH (u:User {id:$uid})-[r:RATED]->(m:Movie {id:$mid})<-[:ACTED_IN]-(p:Person {id:$pid})
                                WHERE r.rating = 4.5 AND m.title = 'Live Graph Film' AND p.name = 'Elena Varga'
                                RETURN count(r) AS edges
                                """,
                                Map.of("uid", userId, "mid", movieId, "pid", "nm0000101"))
                                .single()
                                .get("edges")
                                .asLong();
                        assertEquals(1L, edges);
                    }

                    // 5. Delete movie -> DETACH DELETE removes Movie + RATED + ACTED_IN in Neo4j and rating in Mongo.
                    Mutation deleted = admin.deleteMovie(movieId);
                    assertFalse(deleted.graphPending());
                    cascades.drainPending(10);
                    sync.drain(10);

                    assertEquals(0L, mutationRepo.backlog());
                    assertEquals(0L, cascades.pendingCount());
                    assertEquals(0L, db.getCollection("ratings").countDocuments(eq("movieId", movieId)));

                    try (Session session = neoDriver.session()) {
                        long movieNodes = session.run(
                                "MATCH (m:Movie {id:$mid}) RETURN count(m) AS c",
                                Map.of("mid", movieId)).single().get("c").asLong();
                        long cursorSeq = session.run(
                                "MATCH (c:SyncCursor {id:'mongo-outbox'}) RETURN c.sequence AS seq")
                                .single().get("seq").asLong();
                        assertEquals(0L, movieNodes);
                        assertEquals(5L, cursorSeq); // USER + PERSON + MOVIE + RATING + MOVIE(delete)
                    }

                    // Attempting to rate the deleted movie fails cleanly with 404.
                    assertTrue(assertThrowsNotFound(() -> ratings.rate(userId, movieId, 4.0)));
                } finally {
                    // Restore disposable Neo4j graph to 0 nodes and drop disposable MongoDB database.
                    try (Session session = neoDriver.session()) {
                        session.run("MATCH (n) DETACH DELETE n").consume();
                    } catch (RuntimeException ignored) {
                        // Best-effort cleanup.
                    }
                    try {
                        db.drop();
                    } catch (RuntimeException ignored) {
                        // Best-effort cleanup.
                    }
                }
            }
        }

        private static boolean assertThrowsNotFound(Runnable action) {
            try {
                action.run();
                return false;
            } catch (NotFoundException expected) {
                return true;
            }
        }
    }
}
