"""Known-answer Cypher checks. Only run against the dedicated four-movie fixture."""
import os
from pathlib import Path
from neo4j import GraphDatabase

def main():
    queries=(Path(__file__).resolve().parents[1]/"scripts/graph_queries.cypher").read_text().split(";")
    g1,g2,g3=[q for q in queries if q.strip()]
    with GraphDatabase.driver(os.environ["NEO4J_URI"],auth=(os.getenv("NEO4J_USER","neo4j"),os.environ["NEO4J_PASSWORD"])) as driver:
        assert driver.execute_query("MATCH (m:Movie) RETURN count(m) AS n").records[0]["n"]==4,"Use fixture only"
        assert driver.execute_query(g1,id=1,limit=20).records[0]["id"]==2
        print("PASS G1 distinct shared viewers")
        driver.execute_query("MERGE (u:User {id:'graph-smoke-user'}) WITH u MATCH (m:Movie {id:1}) MERGE (u)-[:WATCHLISTED]->(m)")
        try:
            records=driver.execute_query(g2,userId="graph-smoke-user",limit=20).records
            assert [r["id"] for r in records]==[2,3]
            print("PASS G2 unseen recommendations")
            records=driver.execute_query(g3,directorId="nm0000001",minShared=1,limit=20).records
            assert [r["id"] for r in records]==["nm0000004"]
            print("PASS G3 regular cast threshold, previous cast and deceased exclusions")
        finally:driver.execute_query("MATCH (u:User {id:'graph-smoke-user'}) DETACH DELETE u")

if __name__=="__main__":main()
