"""Known-answer checks for Graph queries 1-3 in databases/scripts/graph_queries.cypher.

Only run against the four-movie fixture (databases/tests/fixture.py loaded into an empty Neo4j).
Usage: NEO4J_URI=bolt://localhost:7687 NEO4J_PASSWORD=... python databases/tests/graph_smoke.py
"""
import os
from pathlib import Path

from neo4j import GraphDatabase

QUERIES = Path(__file__).resolve().parents[1] / "scripts" / "graph_queries.cypher"
# Same bounds as GraphRepository.java.
BOUNDS = {"raters": 500, "seeds": 20, "neighbours": 50}
TEST_USER = "graph-smoke-user"


def ids(driver, query, **params):
    return [r["id"] for r in driver.execute_query(query, **params, **BOUNDS).records]


def main():
    graph query 1, graph query 2, graph query 3 = [q for q in QUERIES.read_text().split(";") if q.strip()]
    auth = (os.getenv("NEO4J_USER", "neo4j"), os.environ["NEO4J_PASSWORD"])
    with GraphDatabase.driver(os.environ["NEO4J_URI"], auth=auth) as driver:
        movies = driver.execute_query("MATCH (m:Movie) RETURN count(m) AS n").records[0]["n"]
        assert movies == 4, "Use the four-movie fixture only"

        assert ids(driver, g1, id=1, limit=20)[0] == 2
        print("PASS graph query 1 movies also liked")

        # A temporary user who only watchlisted movie 1.
        driver.execute_query(
            "MERGE (u:User {id: $id}) WITH u MATCH (m:Movie {id: 1}) MERGE (u)-[:WATCHLISTED]->(m)",
            id=TEST_USER)
        try:
            assert ids(driver, graph query 2, userId=TEST_USER, limit=20) == [2, 3]
            driver.execute_query(
                "MATCH (u:User {id: $id}), (m:Movie {id: 2}) MERGE (u)-[:WATCHLISTED]->(m)", id=TEST_USER)
            assert 2 not in ids(driver, graph query 2, userId=TEST_USER, limit=20)
            print("PASS graph query 2 recommends unseen movies only")
        finally:
            driver.execute_query("MATCH (u:User {id: $id}) DETACH DELETE u", id=TEST_USER)

        assert ids(driver, graph query 3, directorId="nm0000001", minShared=1, limit=20) == ["nm0000004"]
        print("PASS graph query 3 regulars, previous cast and deceased actors excluded")


if __name__ == "__main__":
    main()
