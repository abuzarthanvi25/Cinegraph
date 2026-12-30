package it.unipi.lsmdb.cinegraph.repository.neo4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.bson.Document;
import org.neo4j.driver.Driver;
import org.neo4j.driver.TransactionContext;
import org.springframework.stereotype.Repository;

@Repository
public class GraphSyncRepository {
  private final Driver driver;

  public GraphSyncRepository(Driver driver) {
    this.driver = driver;
  }

  public void apply(long sequence, Consumer<TransactionContext> change) {
    try (var session = driver.session()) {
      session.executeWrite(
          tx -> {
            // Writing the cursor first obtains a Neo4j write lock. Cursor and graph mutation
            // commit atomically, so a crash after the graph commit is safe to replay.
            long last =
                tx.run(
                        """
                        MERGE (c:SyncCursor {id:'mongo-outbox'})
                        ON CREATE SET c.sequence=0
                        SET c.lock=coalesce(c.lock,0)+1
                        RETURN c.sequence AS last
                        """)
                    .single()
                    .get("last")
                    .asLong();
            if (sequence <= last) return null;
            if (sequence != last + 1)
              throw new IllegalStateException("Outbox sequence gap; check restore state");
            change.accept(tx);
            tx.run(
                    "MATCH (c:SyncCursor {id:'mongo-outbox'}) SET c.sequence=$sequence",
                    Map.of("sequence", sequence))
                .consume();
            return null;
          });
    }
  }

  public void user(TransactionContext tx, String id, Document current) {
    if (current == null)
      tx.run("MATCH (u:User {id:$id}) DETACH DELETE u", Map.of("id", id)).consume();
    else tx.run("MERGE (:User {id:$id})", Map.of("id", id)).consume();
  }

  public void movie(TransactionContext tx, int id, Document current) {
    if (current == null) {
      tx.run("MATCH (m:Movie {id:$id}) DETACH DELETE m", Map.of("id", id)).consume();
      return;
    }
    Map<String, Object> parameters = new HashMap<>();
    parameters.put("id", id);
    parameters.put("title", current.getString("title"));
    parameters.put("year", current.get("releaseYear"));
    tx.run("MERGE (m:Movie {id:$id}) SET m.title=$title,m.year=$year", parameters).consume();
    // Leave RATED and WATCHLISTED untouched.
    tx.run("MATCH (m:Movie {id:$id})<-[r:ACTED_IN|DIRECTED]-(:Person) DELETE r", Map.of("id", id))
        .consume();
    for (String type : List.of("ACTOR", "DIRECTOR")) {
      List<String> ids =
          current.getList("movieRoles", Document.class, List.of()).stream()
              .filter(r -> type.equals(r.getString("roleType")))
              .map(r -> r.getString("personId"))
              .toList();
      String edge = type.equals("ACTOR") ? "ACTED_IN" : "DIRECTED";
      long n =
          tx.run(
                  "UNWIND $ids AS pid MATCH (p:Person {id:pid}),(m:Movie {id:$id}) MERGE (p)-[r:"
                      + edge
                      + "]->(m) RETURN count(r) AS n",
                  Map.of("ids", ids, "id", id))
              .single()
              .get("n")
              .asLong();
      if (n != ids.size()) throw new IllegalStateException("Graph movie role endpoints missing");
    }
  }

  public void person(TransactionContext tx, String id, Document current) {
    if (current == null) throw new IllegalStateException("Person missing");
    Map<String, Object> parameters = new HashMap<>();
    parameters.put("id", id);
    parameters.put("name", current.getString("name"));
    parameters.put("deathYear", current.get("deathYear"));
    tx.run("MERGE (p:Person {id:$id}) SET p.name=$name,p.deathYear=$deathYear", parameters)
        .consume();
  }

  public void rating(TransactionContext tx, String userId, int movieId, Document current) {
    if (current == null) {
      tx.run(
              "MATCH (:User {id:$userId})-[r:RATED]->(:Movie {id:$movieId}) DELETE r",
              Map.of("userId", userId, "movieId", movieId))
          .consume();
    } else {
      long n =
          tx.run(
                  """
                  MATCH (u:User {id:$userId}),(m:Movie {id:$movieId})
                  MERGE (u)-[r:RATED]->(m) SET r.rating=$rating RETURN count(r) AS n
                  """,
                  Map.of("userId", userId, "movieId", movieId, "rating", current.get("rating")))
              .single()
              .get("n")
              .asLong();
      if (n != 1) throw new IllegalStateException("Graph rating endpoints missing");
    }
  }

  public boolean ping() {
    try (var session = driver.session()) {
      return session.run("RETURN 1 AS ok").single().get("ok").asInt() == 1;
    }
  }
}
