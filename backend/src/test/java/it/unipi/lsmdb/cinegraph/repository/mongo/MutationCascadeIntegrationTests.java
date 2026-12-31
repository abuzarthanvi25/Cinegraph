package it.unipi.lsmdb.cinegraph.repository.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.exists;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Sorts;
import it.unipi.lsmdb.cinegraph.config.MaintenanceScheduler;
import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonInput;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.BatchOutcome;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository.CascadeBatchResult;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import it.unipi.lsmdb.cinegraph.service.AdminService;
import it.unipi.lsmdb.cinegraph.service.RatingCascadeService;
import it.unipi.lsmdb.cinegraph.service.RatingService;
import it.unipi.lsmdb.cinegraph.service.SyncService;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

// Live MongoDB replica-set integration tests for transactionally fenced cascades, lease recovery,
// X-06 crash/resume movie deletion, and concurrent RatingService.rate() vs AdminService.deleteMovie().
// Always creates a uniquely named disposable database and drops it in finally; never touches
// cinegraph_stage_fixture, cinegraph_stage_full, or any persistent CineGraph database.
class MutationCascadeIntegrationTests {

    private static final String DEFAULT_REPLICA_URI =
            "mongodb://mongo1:27017,mongo2:27018,mongo3:27019/admin"
                    + "?replicaSet=rs0&serverSelectionTimeoutMS=2000";

    private record Fixture(
            MongoDatabase db,
            MutationRepository mongo,
            SyncService sync,
            GraphSyncRepository graph) {}

    @Test
    void movieSyncCascadeCompletesInBoundedBatchesAndPreventsStaleWorkerOverwrite() {
        withDisposableDatabase(fx -> {
            seedMovie(fx.db(), 1, "Title V1", List.of("Drama"), 7L, 28.0, List.of());
            seedMovie(fx.db(), 2, "Unrelated", List.of("Comedy"), 1L, 4.0, List.of());
            for (int i = 1; i <= 7; i++) {
                seedRating(fx.db(), "u" + i, 1, "Title V1", List.of("Drama"), 4.0);
            }
            seedRating(fx.db(), "u99", 2, "Unrelated", List.of("Comedy"), 4.0);

            // Defer inline draining so we can step through fenced batches deterministically.
            RatingCascadeService deferred = mock(RatingCascadeService.class);
            AdminService admin = new AdminService(fx.mongo(), fx.graph(), fx.sync(), deferred, "");

            // Edit 1 -> generation 1 ("Title V2", ["Sci-Fi"]).
            admin.saveMovie(1, new MovieInput(
                    "Title V2", 2020, 110, List.of("Sci-Fi"), null, null, null, List.of()));

            // Verify outbox isolation: cascade record never appears as a Neo4j sync event.
            Document outbox = fx.mongo().nextEvent();
            assertNotNull(outbox);
            assertEquals("MOVIE", outbox.getString("operation"));
            assertEquals(1L, fx.mongo().backlog());
            assertEquals(1L, fx.mongo().pendingCascadeCount());

            // Worker A claims generation 1 and processes ONE bounded batch of 3 ratings.
            Document claimedGen1 = fx.mongo().claimCascadeById("cascade:movie:1", "worker-a", 30_000L);
            assertNotNull(claimedGen1);
            assertEquals(1L, ((Number) claimedGen1.get("generation")).longValue());

            CascadeBatchResult firstBatch =
                    fx.mongo().runFencedMovieRatingsSyncBatch(1, 1L, "worker-a", 3, 30_000L);
            assertEquals(BatchOutcome.APPLIED, firstBatch.outcome());
            assertEquals(3, firstBatch.selected());
            assertEquals(3L, firstBatch.applied());

            // Edit 2 supersedes generation 1 -> generation 2 ("Title V3", ["Thriller"]).
            admin.saveMovie(1, new MovieInput(
                    "Title V3", 2020, 110, List.of("Thriller"), null, null, null, List.of()));

            // Stale Worker A (still holding generation 1) MUST be fenced out with zero overwrites.
            CascadeBatchResult staleAttempt =
                    fx.mongo().runFencedMovieRatingsSyncBatch(1, 1L, "worker-a", 3, 30_000L);
            assertEquals(BatchOutcome.FENCE_LOST, staleAttempt.outcome());
            assertEquals(0L, staleAttempt.applied());

            // Worker B claims generation 2 and drains all 7 ratings in bounded batches of 3.
            Document claimedGen2 = fx.mongo().claimCascadeById("cascade:movie:1", "worker-b", 30_000L);
            assertNotNull(claimedGen2);
            assertEquals(2L, ((Number) claimedGen2.get("generation")).longValue());

            int batches = 0;
            CascadeBatchResult step;
            do {
                step = fx.mongo().runFencedMovieRatingsSyncBatch(1, 2L, "worker-b", 3, 30_000L);
                batches++;
                assertTrue(step.selected() <= 3);
            } while (step.outcome() == BatchOutcome.APPLIED);

            assertEquals(BatchOutcome.COMPLETED, step.outcome());
            assertEquals(4, batches); // 3 + 3 + 1 + atomic completion check
            assertNull(fx.mongo().findCascade("cascade:movie:1"));
            assertEquals(0L, fx.mongo().pendingCascadeCount());

            long v3Ratings = fx.db().getCollection("ratings").countDocuments(
                    and(eq("movieId", 1), eq("title", "Title V3"), eq("genres", List.of("Thriller"))));
            assertEquals(7L, v3Ratings);
            Document unrelated = fx.db().getCollection("ratings").find(eq("_id", "u99:2")).first();
            assertEquals("Unrelated", unrelated.getString("title"));
        });
    }

    @Test
    void personRenameCascadeUpdatesMovieRolesInBoundedBatchesAndRecoversAfterLeaseExpiry() {
        withDisposableDatabase(fx -> {
            seedPerson(fx.db(), "nm0000001", "Old Name", List.of());
            seedPerson(fx.db(), "nm0000002", "Other Actor", List.of());
            List<Document> roles = List.of(
                    new Document("personId", "nm0000001").append("name", "Old Name").append("roleType", "ACTOR"),
                    new Document("personId", "nm0000002").append("name", "Other Actor").append("roleType", "ACTOR"));
            for (int id = 1; id <= 5; id++) {
                seedMovie(fx.db(), id, "Film " + id, List.of("Drama"), 0L, 0.0, roles);
            }

            RatingCascadeService deferred = mock(RatingCascadeService.class);
            AdminService admin = new AdminService(fx.mongo(), fx.graph(), fx.sync(), deferred, "");
            admin.editPerson("nm0000001", new PersonInput("New Name", 1980, null));

            // Simulate Worker A claiming a short 80ms lease, applying 1 batch of 2 movies, then crashing.
            Document claimed = fx.mongo().claimCascadeById("cascade:person:nm0000001", "worker-crashed", 80L);
            assertNotNull(claimed);
            long gen = ((Number) claimed.get("generation")).longValue();

            CascadeBatchResult partial =
                    fx.mongo().runFencedPersonMovieRolesBatch("nm0000001", gen, "worker-crashed", 2, 80L);
            assertEquals(BatchOutcome.APPLIED, partial.outcome());
            assertEquals(2L, partial.applied());

            // Wait until worker-crashed's lease expires.
            sleepQuietly(150L);

            // Expired worker cannot commit another batch.
            CascadeBatchResult expiredWrite =
                    fx.mongo().runFencedPersonMovieRolesBatch("nm0000001", gen, "worker-crashed", 2, 80L);
            assertEquals(BatchOutcome.FENCE_LOST, expiredWrite.outcome());

            // Restarted MaintenanceScheduler takes over the expired task and finishes the remaining 3 movies.
            RatingCascadeService recovered = new RatingCascadeService(fx.mongo());
            MaintenanceScheduler scheduler = new MaintenanceScheduler(recovered);
            scheduler.resumeCascades();

            assertEquals(0L, fx.mongo().pendingCascadeCount());
            assertNull(fx.mongo().findCascade("cascade:person:nm0000001"));

            long updated = fx.db().getCollection("movies").countDocuments(
                    new Document("movieRoles", new Document("$elemMatch",
                            new Document("personId", "nm0000001").append("name", "New Name"))));
            long unchangedOther = fx.db().getCollection("movies").countDocuments(
                    new Document("movieRoles", new Document("$elemMatch",
                            new Document("personId", "nm0000002").append("name", "Other Actor"))));
            assertEquals(5L, updated);
            assertEquals(5L, unchangedOther);
        });
    }

    @Test
    void movieDeleteCascadeCompletesAfterInterruptedCrashAndIdempotentRetry() {
        withDisposableDatabase(fx -> {
            seedPerson(
                    fx.db(),
                    "nm0000010",
                    "Star",
                    List.of(
                            new Document("movieId", 10).append("title", "Delete Me"),
                            new Document("movieId", 99).append("title", "Keep Me")));
            seedMovie(fx.db(), 10, "Delete Me", List.of("Drama"), 7L, 28.0, List.of(
                    new Document("personId", "nm0000010").append("name", "Star").append("roleType", "ACTOR")));
            for (int i = 1; i <= 7; i++) {
                seedRating(fx.db(), "u" + i, 10, "Delete Me", List.of("Drama"), 4.0);
            }

            // First DELETE simulates a worker that drains only 1 batch of 3 ratings then crashes
            // without releasing its short lease.
            RatingCascadeService crashingDrain = mock(RatingCascadeService.class);
            when(crashingDrain.drainTask(anyString(), anyInt())).thenAnswer(inv -> {
                String taskId = inv.getArgument(0);
                Document claimed = fx.mongo().claimCascadeById(taskId, "worker-crash-del", 60L);
                long gen = ((Number) claimed.get("generation")).longValue();
                fx.mongo().runFencedMovieRatingsDeleteBatch(10, gen, "worker-crash-del", 3, 60L);
                return 1;
            });

            AdminService adminBeforeCrash = new AdminService(fx.mongo(), fx.graph(), fx.sync(), crashingDrain, "");
            Mutation firstResult = adminBeforeCrash.deleteMovie(10);
            assertTrue(firstResult.graphPending());

            // Authoritative movie and knownFor entry are gone immediately; 4 ratings remain pending.
            assertNull(fx.db().getCollection("movies").find(eq("_id", 10)).first());
            Document star = fx.db().getCollection("people").find(eq("_id", "nm0000010")).first();
            List<Document> knownFor = star.getList("knownFor", Document.class);
            assertEquals(1, knownFor.size());
            assertEquals(99, knownFor.getFirst().getInteger("movieId"));
            assertEquals(4L, fx.db().getCollection("ratings").countDocuments(eq("movieId", 10)));
            assertEquals(1L, fx.mongo().backlog());
            assertEquals(1L, fx.mongo().pendingCascadeCount());

            // Wait for crashed worker's lease to expire, then retry DELETE on a healthy instance.
            sleepQuietly(120L);
            RatingCascadeService healthyDrain = new RatingCascadeService(fx.mongo());
            AdminService adminAfterRestart = new AdminService(fx.mongo(), fx.graph(), fx.sync(), healthyDrain, "");

            Mutation retryResult = adminAfterRestart.deleteMovie(10);
            assertFalse(retryResult.graphPending());
            assertEquals(0L, fx.db().getCollection("ratings").countDocuments(eq("movieId", 10)));
            assertEquals(0L, fx.mongo().pendingCascadeCount());
            // Retry must NOT have duplicated the MOVIE outbox event.
            assertEquals(1L, fx.mongo().backlog());

            // Third DELETE is a clean no-op.
            Mutation thirdResult = adminAfterRestart.deleteMovie(10);
            assertFalse(thirdResult.graphPending());
            assertEquals(1L, fx.mongo().backlog());
        });
    }

    @Test
    void concurrentRatingAndMovieDeleteLeaveZeroOrphanedRatingsAndPreserveOutboxOrder() throws Exception {
        withDisposableDatabase(fx -> {
            seedUser(fx.db(), "user-race");
            RatingCascadeService cascades = new RatingCascadeService(fx.mongo());
            AdminService admin = new AdminService(fx.mongo(), fx.graph(), fx.sync(), cascades, "");
            RatingService ratings = new RatingService(fx.mongo(), fx.sync());

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                for (int round = 0; round < 10; round++) {
                    int movieId = 100 + round;
                    seedMovie(fx.db(), movieId, "Race Movie " + round, List.of("Action"), 2L, 8.0, List.of());
                    seedRating(fx.db(), "pre1", movieId, "Race Movie " + round, List.of("Action"), 4.0);
                    seedRating(fx.db(), "pre2", movieId, "Race Movie " + round, List.of("Action"), 4.0);

                    CyclicBarrier start = new CyclicBarrier(2);
                    Callable<Boolean> rateTask = () -> {
                        start.await(5, TimeUnit.SECONDS);
                        try {
                            ratings.rate("user-race", movieId, 4.5);
                            return true;
                        } catch (NotFoundException expectedWhenDeleteWon) {
                            return false;
                        }
                    };
                    Callable<Mutation> deleteTask = () -> {
                        start.await(5, TimeUnit.SECONDS);
                        return admin.deleteMovie(movieId);
                    };

                    Future<Boolean> rateFuture = pool.submit(rateTask);
                    Future<Mutation> deleteFuture = pool.submit(deleteTask);

                    boolean rateCommitted = rateFuture.get(15, TimeUnit.SECONDS);
                    assertNotNull(deleteFuture.get(15, TimeUnit.SECONDS));

                    // Drain any remaining cascade batches after the race settles.
                    cascades.drainPending(20);

                    assertNull(
                            fx.db().getCollection("movies").find(eq("_id", movieId)).first(),
                            "Movie must be deleted in round " + round);
                    assertEquals(
                            0L,
                            fx.db().getCollection("ratings").countDocuments(eq("movieId", movieId)),
                            "Zero orphaned ratings allowed in round " + round);
                    assertEquals(0L, fx.mongo().pendingCascadeCount());

                    List<Document> events = fx.db().getCollection("pending_sync")
                            .find(exists("sequence"))
                            .sort(Sorts.ascending("sequence"))
                            .into(new ArrayList<>());

                    Long movieSeq = null;
                    Long ratingSeq = null;
                    int movieEventCount = 0;
                    for (Document event : events) {
                        Document payload = event.get("payload", Document.class);
                        if ("MOVIE".equals(event.getString("operation"))
                                && Integer.valueOf(movieId).equals(payload.getInteger("id"))) {
                            movieSeq = ((Number) event.get("sequence")).longValue();
                            movieEventCount++;
                        }
                        if ("RATING".equals(event.getString("operation"))
                                && ("user-race:" + movieId).equals(payload.getString("id"))) {
                            ratingSeq = ((Number) event.get("sequence")).longValue();
                        }
                    }

                    assertEquals(1, movieEventCount, "Exactly one MOVIE delete event expected");
                    assertNotNull(movieSeq);
                    if (rateCommitted) {
                        assertNotNull(ratingSeq, "Committed rating must have a RATING outbox event");
                        assertTrue(
                                ratingSeq < movieSeq,
                                "RATING sequence (" + ratingSeq + ") must precede MOVIE delete sequence ("
                                        + movieSeq + ") so Neo4j replays RATED before DETACH DELETE");
                    } else {
                        assertNull(ratingSeq, "Rejected rating must not emit a RATING outbox event");
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                pool.shutdownNow();
            }
        });
    }

    // Creates a uniquely named disposable database on the local MongoDB replica set, installs the
    // production indexes, runs the test, and always drops the disposable database in finally.
    private static void withDisposableDatabase(Consumer<Fixture> test) {
        String uri = System.getenv().getOrDefault("TEST_REPLICA_MONGO_URI", DEFAULT_REPLICA_URI);
        String dbName = "cinegraph_test_cascade_" + UUID.randomUUID().toString().replace("-", "");
        try (MongoClient client = MongoClients.create(uri)) {
            MongoDatabase db = client.getDatabase(dbName);
            try {
                Document hello = db.runCommand(new Document("hello", 1));
                assumeTrue(
                        hello.getString("setName") != null,
                        "MongoDB is not running as a replica set (required for multi-document transactions)");
            } catch (MongoException unavailable) {
                assumeTrue(false, "Local MongoDB replica set unavailable: " + unavailable.getMessage());
                return;
            }

            try {
                initializeSchemaAndIndexes(db);
                MongoTemplate template = new MongoTemplate(client, dbName);
                MutationRepository mongo = new MutationRepository(client, template);
                SyncService sync = mock(SyncService.class);
                when(sync.pendingAfter(anyLong())).thenReturn(true);
                GraphSyncRepository graph = mock(GraphSyncRepository.class);
                test.accept(new Fixture(db, mongo, sync, graph));
            } finally {
                try {
                    db.drop();
                } catch (RuntimeException ignored) {
                    // Best-effort cleanup of uniquely named disposable test database.
                }
            }
        }
    }

    private static void initializeSchemaAndIndexes(MongoDatabase db) {
        db.createCollection("movies");
        db.createCollection("ratings");
        db.createCollection("people");
        db.createCollection("users");
        db.createCollection("pending_sync");

        db.getCollection("ratings").createIndex(new Document("movieId", 1));
        db.getCollection("movies").createIndex(new Document("movieRoles.personId", 1));
        db.getCollection("people").createIndex(new Document("knownFor.movieId", 1));
        db.getCollection("pending_sync").createIndex(
                new Document("sequence", 1),
                new IndexOptions()
                        .unique(true)
                        .partialFilterExpression(new Document("sequence", new Document("$type", "number"))));
        db.getCollection("pending_sync").insertOne(new Document("_id", "sequence").append("value", 0L));
    }

    private static void seedMovie(
            MongoDatabase db,
            int id,
            String title,
            List<String> genres,
            long count,
            double sum,
            List<Document> roles) {
        db.getCollection("movies").insertOne(new Document("_id", id)
                .append("title", title)
                .append("releaseYear", 2020)
                .append("runtimeMinutes", 110)
                .append("genres", genres)
                .append("ratingStats", new Document("count", count)
                        .append("sum", sum)
                        .append("avg", count == 0 ? null : sum / count))
                .append("movieRoles", roles));
    }

    private static void seedRating(
            MongoDatabase db, String userId, int movieId, String title, List<String> genres, double rating) {
        db.getCollection("ratings").insertOne(new Document("_id", userId + ":" + movieId)
                .append("userId", userId)
                .append("movieId", movieId)
                .append("title", title)
                .append("genres", genres)
                .append("rating", rating)
                .append("ratedAt", new Date()));
    }

    private static void seedPerson(MongoDatabase db, String id, String name, List<Document> knownFor) {
        db.getCollection("people").insertOne(new Document("_id", id)
                .append("name", name)
                .append("birthYear", 1980)
                .append("deathYear", null)
                .append("knownFor", knownFor));
    }

    private static void seedUser(MongoDatabase db, String id) {
        db.getCollection("users").insertOne(new Document("_id", id)
                .append("username", id)
                .append("passwordHash", "$2a$10$validbcrypthashplaceholder")
                .append("role", "USER")
                .append("registrationDate", new Date()));
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for lease expiry", interrupted);
        }
    }
}
