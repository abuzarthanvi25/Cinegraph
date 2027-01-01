"""Shared safety checks for mutating acceptance tests (disposable local fixtures only)."""

import os
import time
from collections import Counter
from urllib.parse import urlparse

from neo4j import GraphDatabase
from pymongo import MongoClient, ReadPreference

BASE = os.getenv("CINEGRAPH_TEST_URL", "http://127.0.0.1:8080").rstrip("/")


def require(ok, message):
    if not ok:
        raise AssertionError(message)


def eventually(check, timeout=90, label="condition"):
    """Retry false results, but surface unexpected driver or HTTP errors."""
    end = time.monotonic() + timeout
    while True:
        if check():
            return
        if time.monotonic() >= end:
            raise AssertionError(f"Timed out: {label}")
        time.sleep(1)


def open_fixture():
    require(
        os.getenv("CINEGRAPH_DISPOSABLE_FIXTURE") == "1",
        "Set CINEGRAPH_DISPOSABLE_FIXTURE=1 only for dedicated synthetic containers",
    )
    require(urlparse(BASE).hostname in {"localhost", "127.0.0.1"}, "Local API required")
    client = MongoClient(os.environ["MONGO_URI"], serverSelectionTimeoutMS=5000)
    driver = GraphDatabase.driver(
        os.environ["NEO4J_URI"],
        auth=(os.getenv("NEO4J_USER", "neo4j"), os.environ["NEO4J_PASSWORD"]),
    )
    try:
        db = client.get_default_database().with_options(
            read_preference=ReadPreference.PRIMARY
        )
        require(
            db.name == "cinegraph_stage_fixture",
            "Use cinegraph_stage_fixture, not real data",
        )
        require(db.command("hello").get("setName") == "rs0", "Replica set rs0 required")
        require(
            set(db.movies.distinct("_id")) == {1, 2, 3, 4}
            and db.ratings.count_documents({}) == 6
            and db.people.count_documents({}) == 5
            and db.users.count_documents({"passwordHash": "!"}) == 2
            and db.users.count_documents({}) == 3,
            "Expected fresh four-movie synthetic fixture",
        )
        marker = db.import_runs.find_one({"_id": "snapshot"})
        graph = driver.execute_query(
            "MATCH (r:IngestionRun {id:'snapshot'}) RETURN r.digest AS digest, r.state AS state"
        ).records
        require(
            marker
            and marker["state"] == "COMPLETE"
            and len(graph) == 1
            and graph[0]["state"] == "COMPLETE"
            and marker["digest"] == graph[0]["digest"],
            "Both stores must contain the same completed ETL snapshot",
        )
        graph_movies = driver.execute_query("MATCH (m:Movie) RETURN m.id AS id").records
        require(
            {r["id"] for r in graph_movies} == {1, 2, 3, 4},
            "Expected four fixture movies in Neo4j",
        )
        wait_clean(db, driver)
        require(
            driver.execute_query(
                "MATCH ()-[r:WATCHLISTED]->() RETURN count(r) AS n"
            ).records[0]["n"]
            == 0,
            "Unexpected existing watchlist data",
        )
        assert_consistent(db, driver)
        return client, db, driver
    except BaseException:
        driver.close()
        client.close()
        raise


def wait_clean(db, driver):
    """No sequenced events (including parked) and no unfinished cascades; cursors agree."""
    eventually(
        lambda: (
            db.pending_sync.count_documents(
                {"$or": [{"sequence": {"$exists": True}}, {"kind": "CASCADE"}]}
            )
            == 0
        ),
        label="outbox and cascades drain",
    )
    seq = db.pending_sync.find_one({"_id": "sequence"})["value"]
    rows = driver.execute_query(
        "OPTIONAL MATCH (c:SyncCursor {id:'mongo-outbox'}) RETURN coalesce(c.sequence,0) AS n"
    ).records
    require(rows[0]["n"] == seq, "Mongo sequence and graph cursor differ")


def assert_consistent(db, driver):
    ratings = list(db.ratings.find())
    expected = Counter((r["userId"], r["movieId"], r["rating"]) for r in ratings)
    rows = driver.execute_query(
        "MATCH (u:User)-[r:RATED]->(m:Movie) RETURN u.id AS userId,m.id AS movieId,r.rating AS rating"
    ).records
    actual = Counter((r["userId"], r["movieId"], r["rating"]) for r in rows)
    require(expected == actual, "Rating values or relationship multiplicities differ")
    for movie in db.movies.find():
        scores = [r["rating"] for r in ratings if r["movieId"] == movie["_id"]]
        stats = movie["ratingStats"]
        require(
            stats["count"] == len(scores) and stats["sum"] == sum(scores),
            f"Bad count or sum for movie {movie['_id']}",
        )
        avg = sum(scores) / len(scores) if scores else None
        require(stats.get("avg") == avg, f"Bad average for movie {movie['_id']}")
    for label, coll in [("User", "users"), ("Person", "people"), ("Movie", "movies")]:
        rows = driver.execute_query(f"MATCH (n:{label}) RETURN n.id AS id").records
        require(
            Counter(r["id"] for r in rows) == Counter(db[coll].distinct("_id")),
            f"{label} identifiers differ",
        )


def admin_token(api, db):
    credentials = {
        "username": os.environ["ADMIN_USERNAME"],
        "password": os.environ["ADMIN_PASSWORD"],
    }
    result = api("POST", "/auth/login", credentials)
    require(result["account"]["role"] == "ADMIN", "Test administrator required")
    require(
        db.users.find_one({"_id": result["account"]["id"], "role": "ADMIN"}),
        "API and fixture MongoDB are not aligned",
    )
    return result["token"]
