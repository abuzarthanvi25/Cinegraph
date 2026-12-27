// G1: all users who gave both movies at least four stars.
MATCH (m:Movie {id:$id})<-[r1:RATED]-(v:User)-[r2:RATED]->(o:Movie)
WHERE r1.rating >= 4 AND r2.rating >= 4 AND o <> m
RETURN o.id AS id, o.title AS title, count(DISTINCT v) AS sharedViewers
ORDER BY sharedViewers DESC, id LIMIT $limit;

// G2: unseen movies liked by users with similar preferences.
MATCH (u:User {id:$userId})-[s:WATCHLISTED|RATED]->(seed:Movie)
WHERE type(s) = 'WATCHLISTED' OR s.rating >= 4
MATCH (seed)<-[r1:RATED]-(v:User)-[r2:RATED]->(c:Movie)
WHERE v <> u AND r1.rating >= 4 AND r2.rating >= 4
  AND NOT EXISTS { MATCH (u)-[:WATCHLISTED|RATED]->(c) }
RETURN c.id AS id, c.title AS title, count(DISTINCT v) AS score
ORDER BY score DESC, id LIMIT $limit;

// G3: regular = at least two films with the director.
MATCH (d:Person {id:$directorId})-[:DIRECTED]->(m:Movie)<-[:ACTED_IN]-(a:Person)
WHERE a <> d
WITH d, a, count(DISTINCT m) AS films
WITH d, collect(a) AS worked, collect(CASE WHEN films >= 2 THEN a END) AS regulars
UNWIND regulars AS r
MATCH (r)-[:ACTED_IN]->(:Movie)<-[:ACTED_IN]-(cand:Person)
WHERE cand <> d AND NOT cand IN worked AND cand.deathYear IS NULL
WITH cand, count(DISTINCT r) AS sharedCollaborators
WHERE sharedCollaborators >= $minShared
RETURN cand.id AS id, cand.name AS name, sharedCollaborators
ORDER BY sharedCollaborators DESC, id LIMIT $limit;
