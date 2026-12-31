package it.unipi.lsmdb.cinegraph.service;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.nin;
import static com.mongodb.client.model.Updates.pull;
import static com.mongodb.client.model.Updates.set;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Mutation;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Credit;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Health;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.MovieResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonInput;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.PersonResult;
import it.unipi.lsmdb.cinegraph.dto.AdminDtos.Refresh;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphSyncRepository;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

// Administrator write operations, IMDb ratings refresh, and cross-store health reporting.
// MongoDB is updated first inside a primary majority-journaled transaction together with a
// pending_sync outbox event (and a durable cascade task when bulk denormalized copies must update);
// SyncService replays current state to Neo4j and RatingCascadeService drains bounded Mongo batches.
@Service // Registers this class as a Spring-managed service bean
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);
    private static final int MAX_TEXT_LENGTH = 500;
    private static final int MIN_YEAR = 1800;
    private static final int MAX_YEAR = 2100;
    private static final int IMDB_BATCH_SIZE = 1000;
    private static final String IMDB_HEADER = "tconst\taverageRating\tnumVotes";
    private static final String IMDB_ID_PATTERN = "tt[0-9]{7,}";
    private static final List<String> ALLOWED_ROLE_TYPES = List.of("ACTOR", "DIRECTOR");

    private final MutationRepository mongo;
    private final GraphSyncRepository graph;
    private final SyncService sync;
    private final RatingCascadeService cascades;
    private final String imdbFile;

    public AdminService(
            MutationRepository mongo,
            GraphSyncRepository graph,
            SyncService sync,
            RatingCascadeService cascades,
            @Value("${cinegraph.imdb.ratings-file:}") String imdbFile) {
        this.mongo = mongo;
        this.graph = graph;
        this.sync = sync;
        this.cascades = cascades;
        this.imdbFile = imdbFile == null ? "" : imdbFile.trim();
    }

    // Creates (id == null) or edits (id != null) a movie in MongoDB and queues a MOVIE outbox event.
    // When title or genres change on a rated movie, atomically persists a durable MOVIE/SYNC cascade
    // task inside the same transaction and drains bounded <=500-doc batches immediately after commit.
    public MovieResult saveMovie(Integer id, MovieInput input) {
        if (input == null) {
            throw new IllegalArgumentException("Movie input is required");
        }
        record Change(Document movie, long sequence, String cascadeTaskId) {}

        Change result = mongo.transaction(tx -> {
            int movieId = id == null ? tx.nextMovieId() : id;
            Document old = id == null ? null : tx.get("movies", id);
            if (id != null && old == null) {
                throw new NotFoundException("Movie not found");
            }

            Document updated = buildMovieDocument(tx, movieId, input, old);
            String cascadeTaskId = null;
            if (old == null) {
                tx.insert("movies", updated);
            } else {
                boolean titleChanged = !Objects.equals(old.getString("title"), updated.getString("title"));
                boolean genresChanged = !Objects.equals(
                        old.getList("genres", String.class, List.of()),
                        updated.getList("genres", String.class, List.of()));

                boolean needsRatingCascade = (titleChanged || genresChanged)
                        && (ratingCount(old) > 0 || tx.find("ratings", eq("movieId", movieId)) != null);

                tx.replace("movies", updated);
                propagateMovieEdit(tx, movieId, updated, titleChanged);

                if (needsRatingCascade) {
                    // Persist durable MOVIE/SYNC cascade in the same transaction as the movie update.
                    cascadeTaskId = tx.upsertMovieCascade(movieId, MutationRepository.ACTION_SYNC);
                }
            }

            // Enqueue the outbox event in the same MongoDB transaction so Neo4j catches up safely.
            long sequence = tx.enqueue("MOVIE", new Document("id", movieId));
            return new Change(updated, sequence, cascadeTaskId);
        });

        drainCascadeQuietly(result.cascadeTaskId());

        // Attempt immediate Neo4j replay after commit; if Neo4j is down, the event remains durable.
        return new MovieResult(CatalogueService.toMovie(result.movie()), sync.pendingAfter(result.sequence()));
    }

    // Deletes a movie safely without unbounded rating-delete transactions (X-06):
    // 1. In one bounded primary SNAPSHOT transaction: deletes movies._id (serializing against any
    //    concurrent RatingService.rate() write conflict on the same movies document), pulls
    //    people.knownFor entries (bounded by people { "knownFor.movieId": 1 }), enqueues the MOVIE
    //    outbox event for Neo4j DETACH DELETE, and persists/supersedes the durable MOVIE/DELETE task.
    // 2. After commit: runs best-effort bounded inline batches (<=500 docs/tx); MaintenanceScheduler
    //    or a repeated DELETE call safely resumes any unfinished batches after a crash.
    public Mutation deleteMovie(int id) {
        record DeleteResult(Long sequence, String cascadeTaskId) {}

        DeleteResult result = mongo.transaction(tx -> {
            String taskId = MutationRepository.movieCascadeId(id);
            Document existing = tx.get("movies", id);
            Document activeTask = tx.find("pending_sync", eq("_id", taskId));
            boolean hasActiveCascade = activeTask != null
                    && MutationRepository.CASCADE_KIND.equals(activeTask.getString("kind"));

            if (existing == null) {
                // Idempotent retry: if the movie was already deleted, resume any unfinished DELETE
                // cascade (or schedule one if orphaned ratings remain) without re-enqueueing MOVIE.
                if (hasActiveCascade) {
                    if (!MutationRepository.ACTION_DELETE.equals(activeTask.getString("action"))) {
                        return new DeleteResult(null, tx.upsertMovieCascade(id, MutationRepository.ACTION_DELETE));
                    }
                    return new DeleteResult(null, taskId);
                }
                if (tx.find("ratings", eq("movieId", id)) != null) {
                    return new DeleteResult(null, tx.upsertMovieCascade(id, MutationRepository.ACTION_DELETE));
                }
                return new DeleteResult(null, null);
            }

            tx.delete("movies", id);
            tx.updateMany(
                    "people",
                    eq("knownFor.movieId", id),
                    pull("knownFor", new Document("movieId", id)));
            long sequence = tx.enqueue("MOVIE", new Document("id", id));

            String cascadeTaskId = null;
            if (hasActiveCascade || tx.find("ratings", eq("movieId", id)) != null) {
                cascadeTaskId = tx.upsertMovieCascade(id, MutationRepository.ACTION_DELETE);
            }
            return new DeleteResult(sequence, cascadeTaskId);
        });

        drainCascadeQuietly(result.cascadeTaskId());
        boolean graphPending = result.sequence() != null && sync.pendingAfter(result.sequence());
        return new Mutation(graphPending);
    }

    // Edits a person's metadata in MongoDB and enqueues a PERSON outbox event for Neo4j.
    // When name changes for a credited person, atomically persists a durable PERSON/SYNC cascade task
    // inside the same transaction and drains bounded <=500-doc movieRoles batches after commit.
    public PersonResult editPerson(String id, PersonInput input) {
        if (input == null) {
            throw new IllegalArgumentException("Person input is required");
        }
        String personId = requireText(id, "person ID");
        String name = requireText(input.name(), "name");
        validateYear(input.birthYear());
        validateYear(input.deathYear());
        if (input.birthYear() != null
                && input.deathYear() != null
                && input.deathYear() < input.birthYear()) {
            throw new IllegalArgumentException("Death year before birth year");
        }

        record Change(Document person, long sequence, String cascadeTaskId) {}

        Change result = mongo.transaction(tx -> {
            Document person = tx.get("people", personId);
            if (person == null) {
                throw new NotFoundException("Person not found");
            }
            boolean nameChanged = !Objects.equals(person.getString("name"), name);

            person.put("name", name);
            person.put("birthYear", input.birthYear());
            person.put("deathYear", input.deathYear());
            tx.replace("people", person);

            String cascadeTaskId = null;
            if (nameChanged && tx.find("movies", eq("movieRoles.personId", personId)) != null) {
                // O(1) index-backed check avoids loading movie lists; bulk movieRoles updates run in
                // bounded fenced batches via RatingCascadeService and MaintenanceScheduler.
                cascadeTaskId = tx.upsertPersonCascade(personId);
            }

            long sequence = tx.enqueue("PERSON", new Document("id", personId));
            return new Change(person, sequence, cascadeTaskId);
        });

        drainCascadeQuietly(result.cascadeTaskId());

        return new PersonResult(CatalogueService.toPerson(result.person()), sync.pendingAfter(result.sequence()));
    }

    // Best-effort inline drain: once the authoritative MongoDB transaction commits, a transient
    // cascade drain failure must not report HTTP 500; MaintenanceScheduler will resume the task.
    private void drainCascadeQuietly(String cascadeTaskId) {
        if (cascadeTaskId == null) {
            return;
        }
        try {
            cascades.drainTask(cascadeTaskId, RatingCascadeService.DEFAULT_INLINE_BATCH_BUDGET);
        } catch (RuntimeException failure) {
            log.warn(
                    "Post-commit cascade drain deferred for {}: {}",
                    cascadeTaskId,
                    failure.getClass().getSimpleName());
        }
    }

    // Reports MongoDB replica-set status, Neo4j reachability, and outbox/cascade queue counters.
    // This is the only endpoint that contacts both stores (see PROJECT_CONTEXT.md §7).
    public Health health() {
        boolean mongoOk = false;
        boolean neoOk = false;
        String primary = null;
        List<String> members = List.of();
        Long pendingSync = null;
        Long parkedSync = null;
        Long pendingCascades = null;

        try {
            Document hello = mongo.mongoHealth();
            long backlog = mongo.backlog();
            long parked = mongo.parkedCount();
            long activeCascades = cascades.pendingCount();
            // Mark MongoDB healthy only after replica-set probe and all counter reads succeed,
            // so unavailable counters stay null and healthy zero counters are always 0.
            mongoOk = true;
            primary = hello.getString("primary");
            members = hello.getList("hosts", String.class, List.of());
            pendingSync = backlog;
            parkedSync = parked;
            pendingCascades = activeCascades;
        } catch (RuntimeException ignored) {
            // Report MongoDB as offline without hiding Neo4j reachability.
        }

        try {
            neoOk = graph.ping();
        } catch (RuntimeException ignored) {
            // Report Neo4j as offline without hiding MongoDB status.
        }

        return new Health(mongoOk, neoOk, primary, members, pendingSync, parkedSync, pendingCascades);
    }

    // Streams the server-configured IMDb title.ratings TSV (plain or .gz) in two O(1)-memory passes:
    // Pass 1 validates header and every row so malformed files fail with 400 before any DB write;
    // Pass 2 applies 1,000-row idempotent bulk replacements of imdbRating and imdbVotes.
    public Refresh refreshImdb() {
        if (imdbFile.isBlank()) {
            throw new IllegalArgumentException("Set IMDB_RATINGS_FILE on the server");
        }
        Path path = Path.of(imdbFile);
        validateImdbFile(path);

        long sourceRows = 0L;
        long modifiedMovies = 0L;
        List<Document> batch = new ArrayList<>(IMDB_BATCH_SIZE);

        try (BufferedReader reader = openImdbReader(path)) {
            reader.readLine(); // Header already validated in Pass 1
            for (String line; (line = reader.readLine()) != null; ) {
                long lineNumber = sourceRows + 2;
                batch.add(parseImdbRow(line, lineNumber));
                sourceRows++;
                if (batch.size() == IMDB_BATCH_SIZE) {
                    modifiedMovies += mongo.refreshImdb(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                modifiedMovies += mongo.refreshImdb(batch);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read configured IMDb ratings file");
        }

        return new Refresh(sourceRows, modifiedMovies);
    }

    private void validateImdbFile(Path path) {
        long rowCount = 0L;
        try (BufferedReader reader = openImdbReader(path)) {
            String header = reader.readLine();
            if (!IMDB_HEADER.equals(header)) {
                throw new IllegalArgumentException("Unexpected IMDb ratings header");
            }
            for (String line; (line = reader.readLine()) != null; ) {
                parseImdbRow(line, rowCount + 2);
                rowCount++;
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read configured IMDb ratings file");
        }
    }

    private BufferedReader openImdbReader(Path path) throws IOException {
        InputStream file = Files.newInputStream(path);
        try {
            InputStream data = imdbFile.endsWith(".gz") ? new GZIPInputStream(file) : file;
            return new BufferedReader(new InputStreamReader(data, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    private static Document buildMovieDocument(
            MutationRepository.Tx tx,
            int movieId,
            MovieInput input,
            Document old) {
        String title = requireText(input.title(), "title");
        validateYear(input.releaseYear());
        if (input.runtimeMinutes() != null && input.runtimeMinutes() < 1) {
            throw new IllegalArgumentException("Invalid runtime");
        }
        if (input.imdbId() != null && !input.imdbId().matches(IMDB_ID_PATTERN)) {
            throw new IllegalArgumentException("Invalid IMDb ID");
        }
        if (input.imdbRating() != null
                && (!Double.isFinite(input.imdbRating())
                        || input.imdbRating() < 1.0
                        || input.imdbRating() > 10.0)) {
            throw new IllegalArgumentException("Invalid IMDb rating");
        }
        if (input.imdbVotes() != null && input.imdbVotes() < 0) {
            throw new IllegalArgumentException("Invalid IMDb votes");
        }

        List<String> genres = input.genres() == null
                ? List.of()
                : input.genres().stream()
                        .map(genre -> requireText(genre, "genre"))
                        .distinct()
                        .sorted()
                        .toList();

        List<Document> roles = buildMovieRoles(tx, input.movieRoles());
        Document ratingStats = old == null || old.get("ratingStats") == null
                ? new Document("count", 0L).append("sum", 0d).append("avg", null)
                : old.get("ratingStats", Document.class);

        // Keep embedded movieRoles uncapped per project data model (MongoDB 16 MB BSON limit still applies).
        return new Document("_id", movieId)
                .append("title", title)
                .append("releaseYear", input.releaseYear())
                .append("runtimeMinutes", input.runtimeMinutes())
                .append("genres", genres)
                .append("imdbId", input.imdbId())
                .append("imdbRating", input.imdbRating())
                .append("imdbVotes", input.imdbVotes())
                .append("ratingStats", ratingStats)
                .append("movieRoles", roles);
    }

    private static List<Document> buildMovieRoles(MutationRepository.Tx tx, List<Credit> credits) {
        List<Document> roles = new ArrayList<>();
        if (credits == null) {
            return roles;
        }
        Set<String> seen = new HashSet<>();
        for (Credit credit : credits) {
            if (credit == null
                    || credit.personId() == null
                    || credit.personId().isBlank()
                    || credit.roleType() == null
                    || !ALLOWED_ROLE_TYPES.contains(credit.roleType())) {
                throw new IllegalArgumentException("Invalid movie role");
            }
            String personId = credit.personId().trim();
            if (!seen.add(personId + ":" + credit.roleType())) {
                throw new IllegalArgumentException("Duplicate movie role");
            }
            Document person = tx.get("people", personId);
            if (person == null) {
                throw new NotFoundException("Person " + personId + " not found");
            }
            roles.add(new Document("personId", personId)
                    .append("name", person.getString("name"))
                    .append("roleType", credit.roleType()));
        }
        return roles;
    }

    private static void propagateMovieEdit(
            MutationRepository.Tx tx,
            int movieId,
            Document updated,
            boolean titleChanged) {
        if (titleChanged) {
            tx.updateMany(
                    "people",
                    eq("knownFor.movieId", movieId),
                    set("knownFor.$[k].title", updated.get("title")),
                    List.of(eq("k.movieId", movieId)));
        }
        // Snapshot known-for entries never keep pointing at a person removed from the movie's credits.
        List<String> retained = updated.getList("movieRoles", Document.class, List.of()).stream()
                .map(role -> role.getString("personId"))
                .distinct()
                .toList();
        tx.updateMany(
                "people",
                and(eq("knownFor.movieId", movieId), nin("_id", retained)),
                pull("knownFor", new Document("movieId", movieId)));
    }

    private static Document parseImdbRow(String line, long lineNumber) {
        String[] row = line.split("\t", -1);
        if (row.length != 3 || !row[0].matches(IMDB_ID_PATTERN)) {
            throw new IllegalArgumentException("Invalid IMDb row at " + lineNumber);
        }
        double score;
        long votes;
        try {
            score = Double.parseDouble(row[1]);
            votes = Long.parseLong(row[2]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid IMDb rating row at " + lineNumber);
        }
        if (!Double.isFinite(score) || score < 1.0 || score > 10.0 || votes < 0) {
            throw new IllegalArgumentException("Invalid IMDb rating row at " + lineNumber);
        }
        return new Document("imdbId", row[0])
                .append("imdbRating", score)
                .append("imdbVotes", votes);
    }

    private static long ratingCount(Document movie) {
        Document stats = movie.get("ratingStats", Document.class);
        if (stats == null || !(stats.get("count") instanceof Number number)) {
            throw new IllegalStateException("Movie ratingStats missing or invalid");
        }
        long count = number.longValue();
        if (count < 0) {
            throw new IllegalStateException("Movie ratingStats count cannot be negative");
        }
        return count;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank() || value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        return value.trim();
    }

    private static void validateYear(Integer value) {
        if (value != null && (value < MIN_YEAR || value > MAX_YEAR)) {
            throw new IllegalArgumentException("Invalid year");
        }
    }
}
