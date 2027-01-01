"""Stop/restart services in a dedicated local Compose project and verify recovery."""

import json
import os
import subprocess
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

from fixture_support import (
    admin_token,
    assert_consistent,
    eventually,
    open_fixture,
    require,
    wait_clean,
)
from neo4j.exceptions import DriverError, Neo4jError
from pymongo import ReturnDocument
from pymongo.errors import PyMongoError
from pymongo.read_concern import ReadConcern
from pymongo.write_concern import WriteConcern
from smoke import call

ROOT = Path(__file__).resolve().parents[2]
PROJECT = "cinegraph-step6"
COMPOSE = [
    "docker",
    "compose",
    "-p",
    PROJECT,
    "-f",
    str(ROOT / "deploy/local/docker-compose.yml"),
]


def compose(*args):
    subprocess.run(COMPOSE + list(args), check=True, timeout=180)


def ready(test, label):
    def probe():
        try:
            return test()
        except (PyMongoError, Neo4jError, DriverError):
            return False

    eventually(probe, timeout=120, label=label)


def primary(db):
    return db.command("hello").get("primary")


def graph_score(driver, uid):
    rows = driver.execute_query(
        "MATCH (:User {id:$id})-[r:RATED]->(:Movie {id:1}) RETURN r.rating AS score",
        id=uid,
    ).records
    return [r["score"] for r in rows]


def verify_stats(db, uid, score):
    rating = db.ratings.find_one({"_id": uid + ":1"})
    stats = db.movies.find_one({"_id": 1})["ratingStats"]
    require(rating and rating["rating"] == score, "Acknowledged rating missing")
    require(
        stats["count"] == 3 and stats["sum"] == 9 + score, "Rating changed count twice"
    )


def inject_poison(client, db):
    # Synthetic no-op event: deliberately unknown operation, does not alter any domain entity.
    # Counter and event are committed together, preserving the actual queue contract.
    def insert(session):
        counter = db.pending_sync.find_one_and_update(
            {"_id": "sequence"},
            {"$inc": {"value": 1}},
            return_document=ReturnDocument.AFTER,
            session=session,
        )
        seq = counter["value"]
        db.pending_sync.insert_one(
            {
                "_id": f"event:{seq}",
                "sequence": seq,
                "operation": "TEST_INVALID",
                "payload": {},
                "attempts": 0,
                "createdAt": datetime.now(timezone.utc),
            },
            session=session,
        )
        return seq

    with client.start_session() as session:
        return session.with_transaction(
            insert,
            read_concern=ReadConcern("snapshot"),
            write_concern=WriteConcern("majority", j=True),
        )


def run(client, db, driver):
    # Verify live Compose project before stopping anything. No VM endpoints are accepted.
    expected = {"mongo1:27017", "mongo2:27018", "mongo3:27019"}
    require(
        os.getenv("CINEGRAPH_RECOVERY_COMPOSE") == PROJECT,
        f"Explicitly set CINEGRAPH_RECOVERY_COMPOSE={PROJECT} for an isolated project",
    )
    require(
        set(db.command("hello")["hosts"]) == expected, "Unexpected replica addresses"
    )
    require(
        os.environ["NEO4J_URI"] in {"bolt://localhost:7687", "bolt://127.0.0.1:7687"},
        "Unexpected graph address",
    )
    services = subprocess.check_output(
        COMPOSE + ["ps", "--status", "running", "--services"], text=True, timeout=30
    ).split()
    require(
        {"mongo1", "mongo2", "mongo3", "neo4j"}.issubset(services),
        "All four dedicated Compose services must be running",
    )
    admin = admin_token(call, db)
    name = "recovery_" + uuid.uuid4().hex[:12]
    auth = call(
        "POST",
        "/auth/register",
        {"username": name, "password": "Fixture-only-password!"},
    )
    uid, token = auth["account"]["id"], auth["token"]
    wait_clean(db, driver)
    try:
        # Keep the outage entirely within the dedicated fixture project.
        compose("stop", "neo4j")
        start = time.monotonic()
        try:
            for score in (3, 5):
                result = call("PUT", "/users/me/ratings/1", {"rating": score}, token)
                require(result["graphPending"], "Expected durable pending graph update")
                verify_stats(db, uid, score)
            require(
                db.pending_sync.count_documents(
                    {"operation": "RATING", "payload.userId": uid}
                )
                == 2,
                "Outage lost an outbox event",
            )
            require(
                db.pending_sync.count_documents({"parked": True}) == 0,
                "Outage incorrectly exhausted poison budget",
            )
            require(
                len(call("GET", "/movies?size=2")) == 2,
                "Mongo catalogue unavailable during graph outage",
            )
        finally:
            compose("start", "neo4j")
        ready(lambda: driver.verify_connectivity() is None, "Neo4j restart")
        wait_clean(db, driver)
        require(
            graph_score(driver, uid) == [5], "Replay did not converge to latest rating"
        )
        verify_stats(db, uid, 5)
        print(
            f"PASS Neo4j outage, durable outbox and replay ({time.monotonic() - start:.2f} s)",
            flush=True,
        )

        old = primary(db)
        require(old in expected, "Unexpected primary")
        member = old.split(":")[0]
        start = time.monotonic()
        compose("stop", member)
        try:
            ready(lambda: primary(db) in expected - {old}, "new Mongo primary")
            new = primary(db)
            verify_stats(db, uid, 5)
            call("PUT", "/users/me/ratings/1", {"rating": 4.5}, token)
            verify_stats(db, uid, 4.5)
            wait_clean(db, driver)
            require(
                graph_score(driver, uid) == [4.5], "Post-election graph rating mismatch"
            )
            print(
                json.dumps(
                    {
                        "check": "Mongo primary failover",
                        "status": "PASS",
                        "oldPrimary": old,
                        "newPrimary": new,
                        "elapsedSeconds": round(time.monotonic() - start, 2),
                    }
                ),
                flush=True,
            )
        finally:
            compose("start", member)
        ready(
            lambda: (
                len(db.command("hello").get("hosts", [])) == 3
                and sum(
                    m["health"] == 1
                    for m in client.admin.command("replSetGetStatus")["members"]
                )
                == 3
            ),
            "all replica members healthy",
        )

        # Replay an already acknowledged sequence (simulates crash between graph commit and
        # Mongo acknowledgment). The cursor must make this harmless.
        seq = db.pending_sync.find_one({"_id": "sequence"})["value"]
        db.pending_sync.insert_one(
            {
                "_id": f"event:{seq}",
                "sequence": seq,
                "operation": "RATING",
                "payload": {"id": uid + ":1", "userId": uid, "movieId": 1},
                "attempts": 0,
                "createdAt": datetime.now(timezone.utc),
            }
        )
        wait_clean(db, driver)
        require(graph_score(driver, uid) == [4.5], "Duplicate delivery changed graph")
        print("PASS retry after graph commit", flush=True)

        poison = inject_poison(client, db)
        call("PUT", "/users/me/ratings/1", {"rating": 4}, token)
        event_id = f"event:{poison}"
        eventually(
            lambda: (
                db.pending_sync.count_documents(
                    {
                        "_id": event_id,
                        "parked": True,
                        "skipped": True,
                        "attempts": {"$gte": 5},
                    }
                )
                == 1
            ),
            timeout=150,
            label="poison event parked and skipped",
        )
        eventually(
            lambda: (
                db.pending_sync.count_documents(
                    {"sequence": {"$exists": True}, "skipped": {"$ne": True}}
                )
                == 0
            ),
            label="later events replay",
        )
        health = call("GET", "/admin/health", token=admin)
        require(
            health["parkedSync"] == 1 and health["pendingSync"] == 0,
            "Poison evidence not exposed",
        )
        require(graph_score(driver, uid) == [4], "Later valid event blocked")
        # No domain state was associated with TEST_INVALID. Reconcile all fixture ratings
        # and IDs before removing only our synthetic park record; no cursor reset.
        assert_consistent(db, driver)
        require(
            db.pending_sync.delete_one(
                {
                    "_id": event_id,
                    "operation": "TEST_INVALID",
                    "skipped": True,
                    "parked": True,
                }
            ).deleted_count
            == 1,
            "Synthetic repair record missing",
        )
        wait_clean(db, driver)
        print(
            "PASS poison parking, later event and verified synthetic repair", flush=True
        )
    finally:
        call("DELETE", "/users/me", token=token)
    wait_clean(db, driver)
    assert_consistent(db, driver)
    print("PASS final consistency after recovery drills", flush=True)


if __name__ == "__main__":
    client, db, driver = open_fixture()
    try:
        run(client, db, driver)
    finally:
        driver.close()
        client.close()
