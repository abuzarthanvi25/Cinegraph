package it.unipi.lsmdb.cinegraph.repository.neo4j;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionConfig;
import org.springframework.stereotype.Repository;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Repository
public class GraphRepository {
    private final Driver driver;
    public GraphRepository(Driver driver) { this.driver=driver; }
    private List<Record> read(String query,Map<String,Object> parameters) {
        try(var session=driver.session()) {
            return session.executeRead(tx->tx.run(query,parameters).list(), TransactionConfig.builder().withTimeout(Duration.ofSeconds(30)).build());
        }
    }
    public List<Record> alsoLiked(int id,int limit) {
        return read("""
            MATCH (m:Movie {id:$id})<-[r1:RATED]-(v:User)-[r2:RATED]->(o:Movie)
            WHERE r1.rating >= 4 AND r2.rating >= 4 AND o <> m
            RETURN o.id AS id,o.title AS title,count(DISTINCT v) AS score
            ORDER BY score DESC,id LIMIT $limit
            """,Map.of("id",id,"limit",limit));
    }
    public List<Record> recommendations(String userId,int limit) {
        return read("""
            MATCH (u:User {id:$userId})-[s:WATCHLISTED|RATED]->(seed:Movie)
            WHERE type(s)='WATCHLISTED' OR s.rating >= 4
            MATCH (seed)<-[r1:RATED]-(v:User)-[r2:RATED]->(c:Movie)
            WHERE v <> u AND r1.rating >= 4 AND r2.rating >= 4
            AND NOT EXISTS { MATCH (u)-[:WATCHLISTED|RATED]->(c) }
            RETURN c.id AS id,c.title AS title,count(DISTINCT v) AS score
            ORDER BY score DESC,id LIMIT $limit
            """,Map.of("userId",userId,"limit",limit));
    }
    public List<Record> casting(String directorId,int minShared,int limit) {
        return read("""
            MATCH (d:Person {id:$directorId})-[:DIRECTED]->(m:Movie)<-[:ACTED_IN]-(a:Person)
            WHERE a <> d
            WITH d,a,count(DISTINCT m) AS films
            WITH d,collect(a) AS worked,collect(CASE WHEN films >= 2 THEN a END) AS regulars
            UNWIND regulars AS r
            MATCH (r)-[:ACTED_IN]->(:Movie)<-[:ACTED_IN]-(cand:Person)
            WHERE cand <> d AND NOT cand IN worked AND cand.deathYear IS NULL
            WITH cand,count(DISTINCT r) AS sharedCollaborators
            WHERE sharedCollaborators >= $minShared
            RETURN cand.id AS id,cand.name AS name,sharedCollaborators
            ORDER BY sharedCollaborators DESC,id LIMIT $limit
            """,Map.of("directorId",directorId,"minShared",minShared,"limit",limit));
    }
    public List<Record> watchlist(String userId,int skip,int size) {
        return read("""
            MATCH (u:User {id:$userId})-[:WATCHLISTED]->(m:Movie)
            RETURN m.id AS id,m.title AS title,0 AS score
            ORDER BY title,id SKIP $skip LIMIT $size
            """,Map.of("userId",userId,"skip",skip,"size",size));
    }
    public boolean watch(String userId,int movieId,boolean add) {
        String query=add?"""
            MATCH (u:User {id:$userId}),(m:Movie {id:$movieId})
            MERGE (u)-[:WATCHLISTED]->(m) RETURN count(m) AS n
            """:"""
            MATCH (u:User {id:$userId}),(m:Movie {id:$movieId})
            OPTIONAL MATCH (u)-[r:WATCHLISTED]->(m) DELETE r RETURN count(m) AS n
            """;
        try(var session=driver.session()) {
            return session.executeWrite(tx->tx.run(query,Map.of("userId",userId,"movieId",movieId)).single().get("n").asLong()>0);
        }
    }
}
