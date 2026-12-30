// Same queries as backend GraphRepository.java. Bounds are parameters:
// graph query 1 raters = 500, graph query 2 seeds = 20 and neighbours = 50 (see docs/queries.md, X-01/X-02).

// Graph Query 1: movies also liked (4+) by a sample of the movie's 4+ raters.
MATCH (m:Movie {id: $id})<-[r1:RATED]-(v:User)
WHERE r1.rating >= 4
WITH m, v ORDER BY r1.rating DESC, v.id LIMIT $raters
MATCH (v)-[r2:RATED]->(o:Movie)
WHERE r2.rating >= 4 AND o <> m
RETURN o.id AS id, o.title AS title, o.year AS year, count(v) AS score
ORDER BY score DESC, id LIMIT $limit;

// Graph Query 2: unseen movies liked by the viewers who share most of the user's liked or watchlisted movies.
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
ORDER BY score DESC, id LIMIT $limit;

// Graph Query 3: regular = at least two films with the director.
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
ORDER BY sharedCollaborators DESC, id LIMIT $limit;
