"""Bounded DB readiness check for the intentionally isolated replica-set fixture."""

import os
import time

from neo4j import GraphDatabase
from neo4j.exceptions import DriverError, Neo4jError
from pymongo import MongoClient
from pymongo.errors import PyMongoError


def main():
    with (
        MongoClient(os.environ["MONGO_URI"], serverSelectionTimeoutMS=2500) as mongo,
        GraphDatabase.driver(
            os.environ["NEO4J_URI"],
            auth=(os.getenv("NEO4J_USER", "neo4j"), os.environ["NEO4J_PASSWORD"]),
            connection_timeout=3,
        ) as graph,
    ):
        end = time.monotonic() + 180
        last_error = "Replica set has not elected a primary"
        while time.monotonic() < end:
            try:
                status = mongo.admin.command("replSetGetStatus")
                if (
                    sum(
                        m["health"] == 1 and m["stateStr"] in ("PRIMARY", "SECONDARY")
                        for m in status["members"]
                    )
                    == 3
                    and mongo.primary
                ):
                    graph.verify_connectivity()
                    print("All replica members and Neo4j are ready", flush=True)
                    return
            except (PyMongoError, Neo4jError, DriverError) as error:
                # Avoid logging endpoints/credentials; a refused connection is expected at startup.
                last_error = type(error).__name__
            time.sleep(2)
        raise SystemExit(f"Database readiness timed out: {last_error}")


if __name__ == "__main__":
    main()
