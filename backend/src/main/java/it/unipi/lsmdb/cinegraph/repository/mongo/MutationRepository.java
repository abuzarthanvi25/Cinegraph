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
}
