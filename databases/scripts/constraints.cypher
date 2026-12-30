// Neo4j uniqueness constraints for CineGraph.
// Each constraint also creates an index, so MATCH/MERGE by id is fast.
// databases/import/load.py creates the same constraints before a load.
CREATE CONSTRAINT user_id IF NOT EXISTS FOR (u:User) REQUIRE u.id IS UNIQUE;
CREATE CONSTRAINT movie_id IF NOT EXISTS FOR (m:Movie) REQUIRE m.id IS UNIQUE;
CREATE CONSTRAINT person_id IF NOT EXISTS FOR (p:Person) REQUIRE p.id IS UNIQUE;

CREATE CONSTRAINT synccursor_id IF NOT EXISTS FOR (s:SyncCursor) REQUIRE s.id IS UNIQUE;
