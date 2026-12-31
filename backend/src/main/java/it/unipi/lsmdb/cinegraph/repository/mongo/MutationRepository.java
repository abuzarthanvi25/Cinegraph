package it.unipi.lsmdb.cinegraph.repository.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Function;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class MutationRepository {
  public static final String CASCADE_KIND = "CASCADE";
  public static final String TARGET_MOVIE = "MOVIE";
  public static final String TARGET_PERSON = "PERSON";
  public static final String ACTION_SYNC = "SYNC";
  public static final String ACTION_DELETE = "DELETE";
  public static final int MAX_CASCADE_BATCH_SIZE = 500;

  public enum BatchOutcome {
    APPLIED,
    COMPLETED,
    FENCE_LOST,
    TARGET_MISSING
  }

  // Outcome of one bounded, transactionally fenced cascade batch.
  public record CascadeBatchResult(BatchOutcome outcome, int selected, long applied) {}

  private final MongoClient client;
  private final MongoTemplate template;

  public MutationRepository(MongoClient client, MongoTemplate template) {
    this.client = client;
    this.template = template;
  }

  private MongoCollection<Document> collection(String name) {
    return template
        .getCollection(name)
        .withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY.withJournal(true));
  }

  // The driver's transaction callback retries transient transaction errors, including write
  // conflicts.
  public <T> T transaction(Function<Tx, T> action) {
    try (ClientSession session = client.startSession()) {
      return session.withTransaction(
          () -> action.apply(new Tx(session)),
          TransactionOptions.builder()
              .readPreference(ReadPreference.primary())
              .readConcern(ReadConcern.SNAPSHOT)
              .writeConcern(WriteConcern.MAJORITY.withJournal(true))
              .build());
    }
  }

  public final class Tx {
    private final ClientSession session;

    private Tx(ClientSession session) {
      this.session = session;
    }

    public Document get(String name, Object id) {
      return find(name, eq("_id", id));
    }

    public Document find(String name, Bson filter) {
      return collection(name).find(session, filter).first();
    }

    public List<Document> list(String name, Bson filter) {
      return collection(name).find(session, filter).into(new ArrayList<>());
    }

    public void insert(String name, Document value) {
      collection(name).insertOne(session, value);
    }

    public void replace(String name, Document value) {
      collection(name)
          .replaceOne(
              session, eq("_id", value.get("_id")), value, new ReplaceOptions().upsert(true));
    }

    public void delete(String name, Object id) {
      collection(name).deleteOne(session, eq("_id", id));
    }

    public void deleteMany(String name, Bson filter) {
      collection(name).deleteMany(session, filter);
    }

    public void updateMany(String name, Bson filter, Bson update) {
      collection(name).updateMany(session, filter, update);
    }

    public void updateMany(String name, Bson filter, Bson update, List<Bson> arrayFilters) {
      collection(name)
          .updateMany(session, filter, update, new UpdateOptions().arrayFilters(arrayFilters));
    }

    public int nextMovieId() {
      Document highest =
          collection("movies").find(session).sort(Sorts.descending("_id")).limit(1).first();
      int floor = highest == null ? 0 : ((Number) highest.get("_id")).intValue();
      collection("pending_sync")
          .updateOne(
              session,
              eq("_id", "movieSequence"),
              max("value", floor),
              new UpdateOptions().upsert(true));
      Document counter =
          collection("pending_sync")
              .findOneAndUpdate(
                  session,
                  eq("_id", "movieSequence"),
                  inc("value", 1),
                  new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
      return ((Number) counter.get("value")).intValue();
    }

    // A single counter establishes total order across mutations. This intentionally trades
    // write throughput for simple, safe replay on the single application VM.
    public long enqueue(String operation, Document keys) {
      Document counter =
          collection("pending_sync")
              .findOneAndUpdate(
                  session,
                  eq("_id", "sequence"),
                  inc("value", 1L),
                  new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
      long sequence = ((Number) counter.get("value")).longValue();
      insert(
          "pending_sync",
          new Document("_id", "event:" + sequence)
              .append("sequence", sequence)
              .append("operation", operation)
              .append("payload", keys)
              .append("createdAt", new Date())
              .append("attempts", 0));
      return sequence;
    }

    // Bounded index-backed count inside the snapshot transaction (reads at most `limit` keys).
    public long countUpTo(String name, Bson filter, int limit) {
      if (limit < 1) throw new IllegalArgumentException("limit must be positive");
      return collection(name).countDocuments(session, filter, new CountOptions().limit(limit));
    }

    // Persists or supersedes a durable movie cascade task in pending_sync WITHOUT a sequence field,
    // so Neo4j outbox queries (which filter on exists("sequence")) never treat it as a graph event.
    // Incrementing generation and clearing owner/leaseUntil fences any stale worker immediately.
    public String upsertMovieCascade(int movieId, String action) {
      if (!ACTION_SYNC.equals(action) && !ACTION_DELETE.equals(action)) {
        throw new IllegalArgumentException("Unsupported movie cascade action: " + action);
      }
      String taskId = movieCascadeId(movieId);
      Date now = new Date();
      collection("pending_sync")
          .updateOne(
              session,
              eq("_id", taskId),
              combine(
                  set("kind", CASCADE_KIND),
                  set("targetType", TARGET_MOVIE),
                  set("action", action),
                  set("movieId", movieId),
                  inc("generation", 1L),
                  set("processed", 0L),
                  set("updatedAt", now),
                  set("owner", null),
                  set("leaseUntil", null)),
              new UpdateOptions().upsert(true));
      return taskId;
    }

    // Persists or supersedes a durable person-rename cascade task in pending_sync (no sequence).
    public String upsertPersonCascade(String personId) {
      if (personId == null || personId.isBlank()) {
        throw new IllegalArgumentException("personId is required");
      }
      String taskId = personCascadeId(personId);
      Date now = new Date();
      collection("pending_sync")
          .updateOne(
              session,
              eq("_id", taskId),
              combine(
                  set("kind", CASCADE_KIND),
                  set("targetType", TARGET_PERSON),
                  set("action", ACTION_SYNC),
                  set("personId", personId),
                  inc("generation", 1L),
                  set("processed", 0L),
                  set("updatedAt", now),
                  set("owner", null),
                  set("leaseUntil", null)),
              new UpdateOptions().upsert(true));
      return taskId;
    }
  }

  public Document current(String name, Object id) {
    return collection(name).find(eq("_id", id)).first();
  }

  public List<Document> ratings(String userId, int skip, int size) {
    return collection("ratings")
        .find(eq("userId", userId))
        .sort(Sorts.orderBy(Sorts.descending("ratedAt"), Sorts.ascending("_id")))
        .skip(skip)
        .limit(size)
        .into(new ArrayList<>());
  }

  public Document nextEvent() {
    return collection("pending_sync")
        .find(and(exists("sequence"), ne("skipped", true)))
        .sort(Sorts.ascending("sequence"))
        .first();
  }

  public boolean pending(long sequence) {
    return collection("pending_sync").countDocuments(eq("sequence", sequence)) > 0;
  }

  public void complete(String id) {
    collection("pending_sync").deleteOne(eq("_id", id));
  }

  public void failed(String id) {
    collection("pending_sync").updateOne(eq("_id", id), inc("attempts", 1));
  }

  public void park(String id) {
    collection("pending_sync").updateOne(eq("_id", id), set("parked", true));
  }

  public void skipped(String id) {
    collection("pending_sync").updateOne(eq("_id", id), set("skipped", true));
  }

  public long parkedCount() {
    return collection("pending_sync").countDocuments(and(exists("sequence"), eq("parked", true)));
  }

  public long backlog() {
    return collection("pending_sync").countDocuments(and(exists("sequence"), ne("skipped", true)));
  }

  public Document mongoHealth() {
    return template.getDb().runCommand(new Document("hello", 1));
  }

  public long refreshImdb(List<Document> rows) {
    List<WriteModel<Document>> updates =
        rows.stream()
            .<WriteModel<Document>>map(
                row ->
                    new UpdateOneModel<Document>(
                        eq("imdbId", row.getString("imdbId")),
                        combine(
                            set("imdbRating", row.get("imdbRating")),
                            set("imdbVotes", row.get("imdbVotes")))))
            .toList();
    return updates.isEmpty()
        ? 0
        : collection("movies")
            .bulkWrite(updates, new BulkWriteOptions().ordered(false))
            .getModifiedCount();
  }

  public static String movieCascadeId(int movieId) {
    return "cascade:movie:" + movieId;
  }

  public static String personCascadeId(String personId) {
    return "cascade:person:" + personId;
  }

  public Document findCascade(String taskId) {
    return collection("pending_sync")
        .find(and(eq("_id", taskId), eq("kind", CASCADE_KIND)))
        .first();
  }

  public long pendingCascadeCount() {
    return collection("pending_sync").countDocuments(eq("kind", CASCADE_KIND));
  }

  // Atomically claims the oldest unclaimed or lease-expired maintenance cascade on MongoDB primary.
  // Safe across multiple application instances: MongoDB serializes document writes on the task.
  public Document claimCascade(String workerId, long leaseMillis) {
    validateLeaseArgs(workerId, leaseMillis);
    Date now = new Date();
    Date leaseUntil = new Date(now.getTime() + leaseMillis);
    Bson claimable =
        and(
            eq("kind", CASCADE_KIND),
            or(eq("leaseUntil", null), lte("leaseUntil", now), eq("owner", workerId)));
    return collection("pending_sync")
        .findOneAndUpdate(
            claimable,
            combine(set("owner", workerId), set("leaseUntil", leaseUntil), set("updatedAt", now)),
            new FindOneAndUpdateOptions()
                .sort(Sorts.ascending("updatedAt"))
                .returnDocument(ReturnDocument.AFTER));
  }

  // Atomically claims one specific maintenance cascade if unclaimed, expired, or owned by workerId.
  public Document claimCascadeById(String taskId, String workerId, long leaseMillis) {
    validateLeaseArgs(workerId, leaseMillis);
    Date now = new Date();
    Date leaseUntil = new Date(now.getTime() + leaseMillis);
    Bson claimable =
        and(
            eq("_id", taskId),
            eq("kind", CASCADE_KIND),
            or(eq("leaseUntil", null), lte("leaseUntil", now), eq("owner", workerId)));
    return collection("pending_sync")
        .findOneAndUpdate(
            claimable,
            combine(set("owner", workerId), set("leaseUntil", leaseUntil), set("updatedAt", now)),
            new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
  }

  // Releases worker lease cleanly on transient errors so another poll or instance can retry sooner.
  public boolean releaseCascadeLease(String taskId, long generation, String workerId) {
    if (workerId == null || workerId.isBlank()) {
      throw new IllegalArgumentException("workerId is required");
    }
    return collection("pending_sync")
            .updateOne(
                fencedTaskFilter(taskId, generation, workerId),
                combine(set("owner", null), set("leaseUntil", null), set("updatedAt", new Date())))
            .getMatchedCount()
        == 1;
  }

  // Executes ONE strictly bounded (<= MAX_CASCADE_BATCH_SIZE) movie rating-copy sync batch inside
  // a snapshot transaction that ALSO locks and verifies the task's (generation, owner, leaseUntil)
  // and reads the authoritative movies document. An expired or superseded worker cannot commit a
  // stale title/genre overwrite; when 0 stale ratings remain, task completion commits atomically.
  public CascadeBatchResult runFencedMovieRatingsSyncBatch(
      int movieId, long generation, String workerId, int batchSize, long leaseMillis) {
    validateBatchArgs(workerId, batchSize, leaseMillis);
    String taskId = movieCascadeId(movieId);
    return executeFencedBatch(
        taskId,
        TARGET_MOVIE,
        ACTION_SYNC,
        generation,
        workerId,
        leaseMillis,
        session -> {
          Document movie = collection("movies").find(session, eq("_id", movieId)).first();
          if (movie == null) {
            return new CascadeBatchResult(BatchOutcome.TARGET_MISSING, 0, 0L);
          }
          String title = movie.getString("title");
          List<String> genres = movie.getList("genres", String.class, List.of());
          Bson staleFilter =
              and(eq("movieId", movieId), or(ne("title", title), ne("genres", genres)));
          List<Object> ids =
              collection("ratings")
                  .find(session, staleFilter)
                  .projection(Projections.include("_id"))
                  .limit(batchSize)
                  .map(doc -> doc.get("_id"))
                  .into(new ArrayList<>());
          if (ids.isEmpty()) {
            collection("pending_sync").deleteOne(session, fencedTaskFilter(taskId, generation, workerId));
            return new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L);
          }
          long modified =
              collection("ratings")
                  .updateMany(
                      session,
                      and(in("_id", ids), staleFilter),
                      combine(set("title", title), set("genres", genres)))
                  .getModifiedCount();
          collection("pending_sync")
              .updateOne(
                  session,
                  fencedTaskFilter(taskId, generation, workerId),
                  inc("processed", modified));
          return new CascadeBatchResult(BatchOutcome.APPLIED, ids.size(), modified);
        });
  }

  // Executes ONE strictly bounded (<= MAX_CASCADE_BATCH_SIZE) movie ratings delete batch (X-06)
  // inside a fenced snapshot transaction. Verifies the movie doc is absent and locks the task's
  // (generation, owner, leaseUntil); atomically deletes the task when 0 ratings remain.
  public CascadeBatchResult runFencedMovieRatingsDeleteBatch(
      int movieId, long generation, String workerId, int batchSize, long leaseMillis) {
    validateBatchArgs(workerId, batchSize, leaseMillis);
    String taskId = movieCascadeId(movieId);
    return executeFencedBatch(
        taskId,
        TARGET_MOVIE,
        ACTION_DELETE,
        generation,
        workerId,
        leaseMillis,
        session -> {
          if (collection("movies").find(session, eq("_id", movieId)).first() != null) {
            throw new IllegalStateException("Cannot delete ratings while movie " + movieId + " exists");
          }
          List<Object> ids =
              collection("ratings")
                  .find(session, eq("movieId", movieId))
                  .projection(Projections.include("_id"))
                  .limit(batchSize)
                  .map(doc -> doc.get("_id"))
                  .into(new ArrayList<>());
          if (ids.isEmpty()) {
            collection("pending_sync").deleteOne(session, fencedTaskFilter(taskId, generation, workerId));
            return new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L);
          }
          long deleted =
              collection("ratings").deleteMany(session, in("_id", ids)).getDeletedCount();
          collection("pending_sync")
              .updateOne(
                  session,
                  fencedTaskFilter(taskId, generation, workerId),
                  inc("processed", deleted));
          return new CascadeBatchResult(BatchOutcome.APPLIED, ids.size(), deleted);
        });
  }

  // Executes ONE strictly bounded (<= MAX_CASCADE_BATCH_SIZE) person-rename batch into
  // movies.movieRoles using index movies { "movieRoles.personId": 1 } and $elemMatch, fenced on
  // (generation, owner, leaseUntil) and reading the authoritative people document inside the tx.
  public CascadeBatchResult runFencedPersonMovieRolesBatch(
      String personId, long generation, String workerId, int batchSize, long leaseMillis) {
    if (personId == null || personId.isBlank()) {
      throw new IllegalArgumentException("personId is required");
    }
    validateBatchArgs(workerId, batchSize, leaseMillis);
    String taskId = personCascadeId(personId);
    return executeFencedBatch(
        taskId,
        TARGET_PERSON,
        ACTION_SYNC,
        generation,
        workerId,
        leaseMillis,
        session -> {
          Document person = collection("people").find(session, eq("_id", personId)).first();
          if (person == null) {
            return new CascadeBatchResult(BatchOutcome.TARGET_MISSING, 0, 0L);
          }
          String name = person.getString("name");
          Bson staleRoleFilter =
              elemMatch("movieRoles", and(eq("personId", personId), ne("name", name)));
          List<Object> ids =
              collection("movies")
                  .find(session, staleRoleFilter)
                  .projection(Projections.include("_id"))
                  .limit(batchSize)
                  .map(doc -> doc.get("_id"))
                  .into(new ArrayList<>());
          if (ids.isEmpty()) {
            collection("pending_sync").deleteOne(session, fencedTaskFilter(taskId, generation, workerId));
            return new CascadeBatchResult(BatchOutcome.COMPLETED, 0, 0L);
          }
          long modified =
              collection("movies")
                  .updateMany(
                      session,
                      and(in("_id", ids), staleRoleFilter),
                      set("movieRoles.$[r].name", name),
                      new UpdateOptions().arrayFilters(List.of(eq("r.personId", personId))))
                  .getModifiedCount();
          collection("pending_sync")
              .updateOne(
                  session,
                  fencedTaskFilter(taskId, generation, workerId),
                  inc("processed", modified));
          return new CascadeBatchResult(BatchOutcome.APPLIED, ids.size(), modified);
        });
  }

  // Acquires MongoDB's write lock on the task document inside a snapshot transaction before any
  // data write, serializing against superseding edits/deletes and lease takeovers across instances.
  private CascadeBatchResult executeFencedBatch(
      String taskId,
      String targetType,
      String action,
      long generation,
      String workerId,
      long leaseMillis,
      Function<ClientSession, CascadeBatchResult> batchWork) {
    try (ClientSession session = client.startSession()) {
      return session.withTransaction(
          () -> {
            Date now = new Date();
            Date renewedLease = new Date(now.getTime() + leaseMillis);
            Bson activeFence =
                and(
                    eq("_id", taskId),
                    eq("kind", CASCADE_KIND),
                    eq("targetType", targetType),
                    eq("action", action),
                    eq("generation", generation),
                    eq("owner", workerId),
                    gt("leaseUntil", now));
            Document locked =
                collection("pending_sync")
                    .findOneAndUpdate(
                        session,
                        activeFence,
                        combine(set("leaseUntil", renewedLease), set("updatedAt", now)),
                        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
            if (locked == null) {
              return new CascadeBatchResult(BatchOutcome.FENCE_LOST, 0, 0L);
            }
            return batchWork.apply(session);
          },
          TransactionOptions.builder()
              .readPreference(ReadPreference.primary())
              .readConcern(ReadConcern.SNAPSHOT)
              .writeConcern(WriteConcern.MAJORITY.withJournal(true))
              .build());
    }
  }

  private static Bson fencedTaskFilter(String taskId, long generation, String workerId) {
    return and(
        eq("_id", taskId),
        eq("kind", CASCADE_KIND),
        eq("generation", generation),
        eq("owner", workerId));
  }

  private static void validateLeaseArgs(String workerId, long leaseMillis) {
    if (workerId == null || workerId.isBlank()) {
      throw new IllegalArgumentException("workerId is required");
    }
    if (leaseMillis < 1) {
      throw new IllegalArgumentException("leaseMillis must be positive");
    }
  }

  private static void validateBatchArgs(String workerId, int batchSize, long leaseMillis) {
    validateLeaseArgs(workerId, leaseMillis);
    if (batchSize < 1 || batchSize > MAX_CASCADE_BATCH_SIZE) {
      throw new IllegalArgumentException(
          "batchSize must be between 1 and " + MAX_CASCADE_BATCH_SIZE);
    }
  }
}
