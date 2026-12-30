package it.unipi.lsmdb.cinegraph.repository.neo4j;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.TransactionConfig;
import org.springframework.stereotype.Repository;

// Graph queries 1-3 and the watchlist. Neo4j only; every method is one Cypher statement.
@Repository
public class GraphRepository {

    // Graph query 1: at most this many 4+ raters of the movie are followed (X-02).
    static final int G1_RATERS = 500;
    // Graph query 2: the user's top liked or watchlisted movies used as seeds (X-01).
    static final int G2_SEEDS = 20;
    // Graph query 2: the most similar viewers (most shared seeds) whose likes are counted (X-01).
    static final int G2_NEIGHBOURS = 50;

    private static final TransactionConfig READ_TIMEOUT =
            TransactionConfig.builder().withTimeout(Duration.ofSeconds(10)).build();

    private final Driver driver;

    public GraphRepository(Driver driver) {
        this.driver = driver;
    }

    private List<Map<String, Object>> read(String query, Map<String, Object> parameters) {
        try (var session = driver.session()) {
            return session.executeRead(
                    tx -> tx.run(query, parameters).list(Record::asMap), READ_TIMEOUT);
        }
    }

    // Graph query 1: movies also liked by viewers who liked this one.
    // Raters are sampled by rating, then by user id, so the result is stable between calls.
    public List<Map<String, Object>> alsoLiked(int movieId, int limit) {
        return read("""
                MATCH (m:Movie {id: $id})<-[r1:RATED]-(v:User)
                WHERE r1.rating >= 4
                WITH m, v ORDER BY r1.rating DESC, v.id LIMIT $raters
                MATCH (v)-[r2:RATED]->(o:Movie)
                WHERE r2.rating >= 4 AND o <> m
                RETURN o.id AS id, o.title AS title, o.year AS year, count(v) AS score
                ORDER BY score DESC, id LIMIT $limit
                """, Map.of("id", movieId, "raters", G1_RATERS, "limit", limit));
    }

    // Graph query 2: unseen movies liked by the viewers most similar to the user.
    // Candidates are grouped before the "already seen" check, so it runs once per movie.
    public List<Map<String, Object>> recommendations(String userId, int limit) {
        return read("""
                MATCH (u:User {id: $userId})-[s:RATED|WATCHLISTED]->(seed:Movie)
                WHERE type(s) = 'WATCHLISTED' OR s.rating >= 4
                WITH u, seed, max(coalesce(s.rating, 5.0)) AS weight
                ORDER BY weight DESC, seed.id LIMIT $seeds
                MATCH (seed)<-[r1:RATED]-(v:User)
                WHERE v <> u AND r1.rating >= 4
                WITH u, v, count(*) AS overlap
                ORDER BY overlap DESC, v.id LIMIT $neighbours
                MATCH (v)-[r2:RATED]->(c:Movie)
                WHERE r2.rating >= 4
                WITH u, c, count(v) AS score
                WHERE NOT EXISTS { MATCH (u)-[:RATED|WATCHLISTED]->(c) }
                RETURN c.id AS id, c.title AS title, c.year AS year, score
                ORDER BY score DESC, id LIMIT $limit
                """, Map.of("userId", userId, "seeds", G2_SEEDS, "neighbours", G2_NEIGHBOURS, "limit", limit));
    }

    // Graph query 3: living actors who worked with the director's regulars (2+ films) but never with the director.
    public List<Map<String, Object>> casting(String directorId, int minShared, int limit) {
        return read("""
                MATCH (d:Person {id: $directorId})-[:DIRECTED]->(m:Movie)<-[:ACTED_IN]-(a:Person)
                WHERE a <> d
                WITH d, a, count(DISTINCT m) AS films
                WITH d, collect(a) AS worked, collect(CASE WHEN films >= 2 THEN a END) AS regulars
                UNWIND regulars AS r
                MATCH (r)-[:ACTED_IN]->(:Movie)<-[:ACTED_IN]-(cand:Person)
                WHERE cand <> d AND NOT cand IN worked AND cand.deathYear IS NULL
                WITH cand, count(DISTINCT r) AS sharedCollaborators
                WHERE sharedCollaborators >= $minShared
                RETURN cand.id AS id, cand.name AS name, sharedCollaborators
                ORDER BY sharedCollaborators DESC, id LIMIT $limit
                """, Map.of("directorId", directorId, "minShared", minShared, "limit", limit));
    }

    public List<Map<String, Object>> watchlist(String userId, int skip, int size) {
        return read("""
                MATCH (:User {id: $userId})-[:WATCHLISTED]->(m:Movie)
                RETURN m.id AS id, m.title AS title, m.year AS year, 0 AS score
                ORDER BY title, id SKIP $skip LIMIT $size
                """, Map.of("userId", userId, "skip", skip, "size", size));
    }

    public boolean isWatchlisted(String userId, int movieId) {
        List<Map<String, Object>> rows = read("""
                RETURN EXISTS { MATCH (:User {id: $userId})-[:WATCHLISTED]->(:Movie {id: $movieId}) } AS watchlisted
                """, Map.of("userId", userId, "movieId", movieId));
        return Boolean.TRUE.equals(rows.get(0).get("watchlisted"));
    }

    // Adds or removes a WATCHLISTED edge. Returns false if the user or movie node does not exist.
    public boolean watch(String userId, int movieId, boolean add) {
        String query = add
                ? """
                  MATCH (u:User {id: $userId}), (m:Movie {id: $movieId})
                  MERGE (u)-[:WATCHLISTED]->(m)
                  RETURN count(m) AS n
                  """
                : """
                  MATCH (u:User {id: $userId}), (m:Movie {id: $movieId})
                  OPTIONAL MATCH (u)-[w:WATCHLISTED]->(m)
                  DELETE w
                  RETURN count(m) AS n
                  """;
        try (var session = driver.session()) {
            return session.executeWrite(tx -> tx.run(query, Map.of("userId", userId, "movieId", movieId))
                    .single().get("n").asLong() > 0);
        }
    }
}
