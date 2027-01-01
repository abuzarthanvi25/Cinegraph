"""X-06: measure the most-rated movie deletion on an explicitly disposable full clone.

NEVER use the real cinegraph_stage_full deployment. Restore the clone from the same
verified ETL run into both isolated stores, then start the app against that clone.
The deleted movie is not restored by this script.
"""

import json
import os
import time
from urllib.parse import urlparse

from fixture_support import BASE, admin_token, eventually, require, wait_clean
from neo4j import GraphDatabase
from pymongo import MongoClient, ReadPreference
from smoke import call


def main():
    require(
        os.getenv("CINEGRAPH_DISPOSABLE_FULL") == "1",
        "Explicit full-clone consent required",
    )
    require(
        urlparse(BASE).hostname in {"localhost", "127.0.0.1"}, "Local backend required"
    )
    with MongoClient(os.environ["MONGO_URI"], serverSelectionTimeoutMS=5000) as client:
        db = client.get_default_database().with_options(
            read_preference=ReadPreference.PRIMARY
        )
        require(
            db.name == "cinegraph_stage_full_delete_test",
            "Refusing to delete outside full clone",
        )
        require(db.command("hello").get("setName") == "rs0", "Replica set required")
        counts = {
            name: db[name].count_documents({})
            for name in ("movies", "users", "ratings")
        }
        require(counts["ratings"] >= 1_000_000, "Not a full-scale test dataset")
        with GraphDatabase.driver(
            os.environ["NEO4J_URI"],
            auth=(os.getenv("NEO4J_USER", "neo4j"), os.environ["NEO4J_PASSWORD"]),
        ) as graph:
            marker = db.import_runs.find_one({"_id": "snapshot"})
            rows = graph.execute_query(
                "MATCH (r:IngestionRun {id:'snapshot'}) RETURN r.digest AS digest, r.state AS state"
            ).records
            require(
                marker
                and marker["state"] == "COMPLETE"
                and len(rows) == 1
                and rows[0]["state"] == "COMPLETE"
                and marker["digest"] == rows[0]["digest"],
                "Source snapshot mismatch",
            )
            wait_clean(db, graph)
            token = admin_token(call, db)
            movie = db.movies.find_one(sort=[("ratingStats.count", -1), ("_id", 1)])
            mid = movie["_id"]
            rating_count = db.ratings.count_documents({"movieId": mid})
            require(
                rating_count == movie["ratingStats"]["count"] and rating_count > 500,
                "Expected consistent multi-batch movie",
            )
            require(
                call("GET", f"/movies/{mid}")["title"] == movie["title"],
                "API target mismatch",
            )
            require(
                os.getenv("CINEGRAPH_CONFIRM_DELETE_ID") == str(mid),
                f"Disposal test would delete movie {mid} ({movie['title']}); "
                f"set CINEGRAPH_CONFIRM_DELETE_ID={mid} only on the clone",
            )
            start = time.perf_counter()
            result = call("DELETE", f"/admin/movies/{mid}", token=token)
            response_ms = (time.perf_counter() - start) * 1000
            eventually(
                lambda: (
                    db.pending_sync.count_documents(
                        {"$or": [{"sequence": {"$exists": True}}, {"kind": "CASCADE"}]}
                    )
                    == 0
                ),
                timeout=300,
                label="full clone cascade completion",
            )
            wait_clean(db, graph)
            require(db.movies.find_one({"_id": mid}) is None, "Movie remains")
            require(db.ratings.count_documents({"movieId": mid}) == 0, "Orphan ratings")
            require(
                db.people.count_documents({"knownFor.movieId": mid}) == 0,
                "Orphan knownFor",
            )
            require(
                db.ratings.count_documents({}) == counts["ratings"] - rating_count,
                "Unexpected changes to other ratings",
            )
            rows = graph.execute_query(
                "MATCH (m:Movie {id:$id}) RETURN count(m) AS n", id=mid
            ).records
            require(rows[0]["n"] == 0, "Movie graph node remains")
            print(
                json.dumps(
                    {
                        "status": "PASS",
                        "datasetCountsBefore": counts,
                        "snapshotDigest": marker["digest"],
                        "movieId": mid,
                        "ratingsDeleted": rating_count,
                        "apiMs": round(response_ms, 2),
                        "convergenceAndVerificationMs": round(
                            (time.perf_counter() - start) * 1000, 2
                        ),
                        "graphPendingAtResponse": result["graphPending"],
                    },
                    indent=2,
                )
            )


if __name__ == "__main__":
    main()
