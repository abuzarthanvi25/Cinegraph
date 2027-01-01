#!/usr/bin/env python3
"""Read-only MongoDB benchmark for full OLAP aggregation pipelines (Queries A-D) and index access paths.

Replaces the old limit-1000 find benchmark (fix X-04) with complete aggregation pipeline runs
matching backend/src/main/java/it/unipi/lsmdb/cinegraph/repository/mongo/AnalyticsRepository.java.
Never creates, modifies, or drops indexes or documents.

Usage:
  MONGO_URI='mongodb://mongo1:27017,mongo2:27018,mongo3:27019/cinegraph_stage_fixture?replicaSet=rs0' \
      python databases/tests/benchmark_indexes.py
"""
import argparse
import json
import math
import os
import statistics
import time
from datetime import datetime, timezone
from pymongo import MongoClient

MAX_TIME_MS = 60_000


def start_of_year_utc(year):
    return datetime(year, 1, 1, tzinfo=timezone.utc)


def cond(condition, then_value, else_value):
    return {"$cond": {"if": condition, "then": then_value, "else": else_value}}


def build_query_a_pipeline(genres, year_from, year_to):
    """Exact MongoDB pipeline for Query A (demand trend), matching AnalyticsRepository.java."""
    date_range = {"$gte": start_of_year_utc(year_from - 1), "$lt": start_of_year_utc(year_to + 1)}
    pipeline = []
    if len(genres) == 1:
        genre = genres[0]
        pipeline.extend([
            {"$match": {"genres": genre, "ratedAt": date_range}},
            {"$project": {"_id": 0, "rating": 1, "ratedAt": 1}},
            {"$group": {
                "_id": {"year": {"$year": "$ratedAt"}},
                "ratings": {"$sum": 1},
                "avgRating": {"$avg": "$rating"},
            }},
            {"$project": {
                "_id": 0,
                "genre": {"$literal": genre},
                "year": "$_id.year",
                "ratings": 1,
                "avgRating": 1,
            }},
        ])
    elif len(genres) > 1:
        pipeline.extend([
            {"$match": {"genres": {"$in": genres}, "ratedAt": date_range}},
            {"$project": {
                "_id": 0,
                "genres": {"$filter": {"input": "$genres", "as": "g", "cond": {"$in": ["$$g", genres]}}},
                "rating": 1,
                "ratedAt": 1,
            }},
            {"$unwind": "$genres"},
            {"$group": {
                "_id": {"genre": "$genres", "year": {"$year": "$ratedAt"}},
                "ratings": {"$sum": 1},
                "avgRating": {"$avg": "$rating"},
            }},
            {"$project": {"_id": 0, "genre": "$_id.genre", "year": "$_id.year", "ratings": 1, "avgRating": 1}},
        ])
    else:
        pipeline.extend([
            {"$match": {"ratedAt": date_range}},
            {"$project": {"_id": 0, "genres": 1, "rating": 1, "ratedAt": 1}},
            {"$unwind": "$genres"},
            {"$group": {
                "_id": {"genre": "$genres", "year": {"$year": "$ratedAt"}},
                "ratings": {"$sum": 1},
                "avgRating": {"$avg": "$rating"},
            }},
            {"$project": {"_id": 0, "genre": "$_id.genre", "year": "$_id.year", "ratings": 1, "avgRating": 1}},
        ])

    growth_formula = {
        "$multiply": [
            100,
            {"$divide": [{"$subtract": ["$ratings", "$previousRatings"]}, "$previousRatings"]},
        ]
    }
    pipeline.extend([
        {"$setWindowFields": {
            "partitionBy": "$genre",
            "sortBy": {"year": 1},
            "output": {"previousRatings": {"$sum": "$ratings", "window": {"range": [-1, -1]}}},
        }},
        {"$set": {"growthPct": cond({"$gt": ["$previousRatings", 0]}, growth_formula, None)}},
        {"$match": {"year": {"$gte": year_from}}},
        {"$project": {"_id": 0, "genre": 1, "year": 1, "ratings": 1, "avgRating": 1, "growthPct": 1}},
        {"$sort": {"genre": 1, "year": 1}},
    ])
    return pipeline


def build_query_b_pipeline(year_from, year_to, min_titles):
    """Exact MongoDB pipeline for Query B (supply gap), matching AnalyticsRepository.java."""
    return [
        {"$match": {"releaseYear": {"$gte": year_from, "$lte": year_to}}},
        {"$project": {"_id": 0, "genres": 1, "ratingStats": 1}},
        {"$unwind": "$genres"},
        {"$group": {
            "_id": "$genres",
            "titles": {"$sum": 1},
            "ratings": {"$sum": "$ratingStats.count"},
            "total": {"$sum": "$ratingStats.sum"},
        }},
        {"$match": {"titles": {"$gte": min_titles}}},
        {"$project": {
            "_id": 0,
            "genre": "$_id",
            "titles": 1,
            "ratings": 1,
            "ratingsPerTitle": {"$divide": ["$ratings", "$titles"]},
            "avgRating": cond({"$gt": ["$ratings", 0]}, {"$divide": ["$total", "$ratings"]}, None),
        }},
        {"$sort": {"ratingsPerTitle": -1, "genre": 1}},
    ]


def build_query_c_pipeline(genre, min_ratings, max_votes, limit):
    """Exact MongoDB pipeline for Query C (under-discovered), matching AnalyticsRepository.java."""
    unbounded = {"documents": ["unbounded", "unbounded"]}
    return [
        {"$match": {"genres": genre, "ratingStats.count": {"$gte": min_ratings}}},
        {"$project": {"_id": 1, "title": 1, "imdbVotes": 1, "ratingStats": 1}},
        {"$setWindowFields": {
            "output": {
                "genreSum": {"$sum": "$ratingStats.sum", "window": unbounded},
                "genreCount": {"$sum": "$ratingStats.count", "window": unbounded},
            }
        }},
        {"$match": {"imdbVotes": {"$type": "number", "$lte": max_votes}}},
        {"$set": {"genreAverage": {"$divide": ["$genreSum", "$genreCount"]}}},
        {"$set": {"lift": {"$subtract": ["$ratingStats.avg", "$genreAverage"]}}},
        {"$match": {"lift": {"$gt": 0}}},
        {"$sort": {"lift": -1, "_id": 1}},
        {"$limit": limit},
        {"$project": {
            "_id": 0,
            "id": "$_id",
            "title": 1,
            "avgRating": "$ratingStats.avg",
            "ratings": "$ratingStats.count",
            "imdbVotes": 1,
            "genreAverage": 1,
            "lift": 1,
        }},
    ]


def build_query_d_pipeline(role, genre, year_from, min_films, limit):
    """Exact MongoDB pipeline for Query D (talent performance), matching AnalyticsRepository.java."""
    match_filter = {"releaseYear": {"$gte": year_from}, "movieRoles.roleType": role}
    if genre:
        match_filter["genres"] = genre
    return [
        {"$match": match_filter},
        {"$project": {
            "_id": 0,
            "ratingStats": 1,
            "movieRoles": {
                "$filter": {"input": "$movieRoles", "as": "r", "cond": {"$eq": ["$$r.roleType", role]}}
            },
        }},
        {"$unwind": "$movieRoles"},
        {"$group": {
            "_id": "$movieRoles.personId",
            "name": {"$first": "$movieRoles.name"},
            "films": {"$sum": 1},
            "ratings": {"$sum": "$ratingStats.count"},
            "total": {"$sum": "$ratingStats.sum"},
        }},
        {"$match": {"films": {"$gte": min_films}}},
        {"$project": {
            "_id": 0,
            "id": "$_id",
            "name": 1,
            "films": 1,
            "ratings": 1,
            "avgRating": cond({"$gt": ["$ratings", 0]}, {"$divide": ["$total", "$ratings"]}, None),
        }},
        {"$sort": {"ratings": -1, "id": 1}},
        {"$limit": limit},
    ]


def extract_scan_summary(stage):
    """Walks classic and MongoDB 8 SBE executionStages trees to find the scan stage and index name."""
    if not isinstance(stage, dict):
        return {"scanStage": "UNKNOWN", "indexName": None}
    name = stage.get("stage")
    if name in ("IXSCAN", "COLLSCAN", "TEXT_MATCH", "TEXT_OR", "IDHACK"):
        return {"scanStage": name, "indexName": stage.get("indexName")}
    if name == "ixseek":
        return {"scanStage": "IXSCAN (SBE ixseek)", "indexName": stage.get("indexName")}
    if name == "scan":
        return {"scanStage": "COLLSCAN (SBE scan)", "indexName": None}
    for child_key in ("inputStage", "outerStage", "innerStage"):
        if child_key in stage:
            found = extract_scan_summary(stage[child_key])
            if found["scanStage"] != "UNKNOWN":
                return found
    if "inputStages" in stage:
        for child in stage["inputStages"]:
            found = extract_scan_summary(child)
            if found["scanStage"] != "UNKNOWN":
                return found
    return {"scanStage": name or "UNKNOWN", "indexName": stage.get("indexName")}


def extract_cursor_stats(explain_doc):
    """Extracts executionStats from either a pipeline $cursor stage or top-level explain output."""
    if "executionStats" in explain_doc:
        return explain_doc["executionStats"]
    stages = explain_doc.get("stages", [])
    if stages and "$cursor" in stages[0]:
        return stages[0]["$cursor"].get("executionStats", {})
    return {}


def summarize_timings(samples):
    ordered = sorted(samples)
    p95_index = max(0, math.ceil(0.95 * len(ordered)) - 1)
    return {
        "runs": len(ordered),
        "minMs": round(ordered[0], 3),
        "medianMs": round(statistics.median(ordered), 3),
        "p95Ms": round(ordered[p95_index], 3),
        "maxMs": round(ordered[-1], 3),
    }


def benchmark_pipeline(db, collection_name, pipeline, warmup, runs, hint=None):
    """Measures real end-to-end aggregation wall time plus server-side explain executionStats."""
    collection = db[collection_name]
    kwargs = {"allowDiskUse": True, "maxTimeMS": MAX_TIME_MS}
    if hint is not None:
        kwargs["hint"] = hint

    def execute():
        started = time.perf_counter()
        rows = list(collection.aggregate(pipeline, **kwargs))
        elapsed_ms = (time.perf_counter() - started) * 1000.0
        return elapsed_ms, len(rows)

    for _ in range(warmup):
        execute()

    samples = []
    returned_rows = 0
    for _ in range(runs):
        elapsed_ms, returned_rows = execute()
        samples.append(elapsed_ms)

    explain_cmd = {
        "aggregate": collection_name,
        "pipeline": pipeline,
        "cursor": {},
        "allowDiskUse": True,
    }
    if hint is not None:
        explain_cmd["hint"] = hint

    explain_doc = db.command("explain", explain_cmd, verbosity="executionStats")
    cursor_stats = extract_cursor_stats(explain_doc)
    scan = extract_scan_summary(cursor_stats.get("executionStages"))

    return {
        "wallClock": summarize_timings(samples),
        "serverExplain": {
            "scanStage": scan["scanStage"],
            "indexName": scan["indexName"],
            "cursorExecutionTimeMs": cursor_stats.get("executionTimeMillis"),
            "docsExamined": cursor_stats.get("totalDocsExamined"),
            "keysExamined": cursor_stats.get("totalKeysExamined"),
            "cursorReturned": cursor_stats.get("nReturned"),
        },
        "pipelineReturnedRows": returned_rows,
    }


def benchmark_find(db, collection_name, query_filter, warmup, runs, hint=None):
    """Measures a non-OLAP point/text lookup (for CRUD/search indexes) without truncating OLAP queries."""
    collection = db[collection_name]
    kwargs = {"max_time_ms": MAX_TIME_MS}
    if hint is not None:
        kwargs["hint"] = hint

    def execute():
        started = time.perf_counter()
        rows = list(collection.find(query_filter, **kwargs))
        elapsed_ms = (time.perf_counter() - started) * 1000.0
        return elapsed_ms, len(rows)

    for _ in range(warmup):
        execute()

    samples = []
    returned_rows = 0
    for _ in range(runs):
        elapsed_ms, returned_rows = execute()
        samples.append(elapsed_ms)

    explain_cmd = {"find": collection_name, "filter": query_filter}
    if hint is not None:
        explain_cmd["hint"] = hint

    explain_doc = db.command("explain", explain_cmd, verbosity="executionStats")
    stats = explain_doc.get("executionStats", {})
    scan = extract_scan_summary(stats.get("executionStages"))

    return {
        "wallClock": summarize_timings(samples),
        "serverExplain": {
            "scanStage": scan["scanStage"],
            "indexName": scan["indexName"],
            "executionTimeMs": stats.get("executionTimeMillis"),
            "docsExamined": stats.get("totalDocsExamined"),
            "keysExamined": stats.get("totalKeysExamined"),
        },
        "returnedRows": returned_rows,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--genre", default="Drama")
    parser.add_argument("--second-genre", default="Comedy")
    parser.add_argument("--year-from", type=int, default=2000)
    parser.add_argument("--year-to", type=int, default=2026)
    parser.add_argument("--min-titles", type=int, default=1)
    parser.add_argument("--min-ratings", type=int, default=1)
    parser.add_argument("--max-votes", type=int, default=10000)
    parser.add_argument("--min-films", type=int, default=2)
    parser.add_argument("--limit", type=int, default=20)
    parser.add_argument("--warmup", type=int, default=1)
    parser.add_argument("--runs", type=int, default=7)
    parser.add_argument("--require-full", action="store_true",
                        help="Fail unless the selected database is the full staging benchmark")
    args = parser.parse_args()
    if args.runs < 1 or args.warmup < 0:
        parser.error("--runs must be positive and --warmup non-negative")

    mongo_uri = os.environ.get("MONGO_URI")
    if not mongo_uri:
        raise SystemExit("Set MONGO_URI (including database name) before running benchmark_indexes.py")

    with MongoClient(mongo_uri, serverSelectionTimeoutMS=10_000) as client:
        db = client.get_default_database()
        counts = {
            name: db[name].count_documents({})
            for name in ("movies", "ratings", "people", "users")
        }
        if counts["movies"] == 0 or counts["ratings"] == 0:
            raise SystemExit(f"Database '{db.name}' is empty; load a dataset before benchmarking")
        if args.require_full and (db.name != "cinegraph_stage_full" or counts["ratings"] < 1_000_000):
            raise SystemExit("Full-dataset gate requires cinegraph_stage_full with at least 1M ratings")
        marker = db.import_runs.find_one({"_id": "snapshot"}, {"digest": 1, "state": 1})
        if args.require_full and (not marker or marker.get("state") != "COMPLETE"):
            raise SystemExit("Full-dataset benchmark requires a completed import marker")


        olap_cases = [
            ("Query A (single genre)", "ratings",
             build_query_a_pipeline([args.genre], args.year_from, args.year_to)),
            ("Query A (multi-genre)", "ratings",
             build_query_a_pipeline([args.genre, args.second_genre], args.year_from, args.year_to)),
            ("Query A (all genres)", "ratings",
             build_query_a_pipeline([], args.year_from, args.year_to)),
            ("Query B (supply gap)", "movies",
             build_query_b_pipeline(args.year_from, args.year_to, args.min_titles)),
            ("Query C (under-discovered)", "movies",
             build_query_c_pipeline(args.genre, args.min_ratings, args.max_votes, args.limit)),
            ("Query D (talent, actor + genre)", "movies",
             build_query_d_pipeline("ACTOR", args.genre, args.year_from, args.min_films, args.limit)),
            ("Query D (talent, actor, all genres)", "movies",
             build_query_d_pipeline("ACTOR", None, args.year_from, args.min_films, args.limit)),
        ]

        olap_results = []
        for label, collection_name, pipeline in olap_cases:
            olap_results.append({
                "name": label,
                "collection": collection_name,
                "defaultPlan": benchmark_pipeline(db, collection_name, pipeline, args.warmup, args.runs),
                "naturalScan": benchmark_pipeline(
                    db, collection_name, pipeline, args.warmup, args.runs, hint={"$natural": 1}
                ),
            })

        sample_rating = db.ratings.find_one()
        sample_movie = db.movies.find_one({"movieRoles.0": {"$exists": True}})
        sample_person = db.people.find_one()
        point_results = []
        if sample_rating and sample_movie and sample_person:
            point_cases = [
                ("ratings by user", "ratings", {"userId": sample_rating["userId"]}, True),
                ("ratings by movie", "ratings", {"movieId": sample_rating["movieId"]}, True),
                ("movies by cast personId", "movies",
                 {"movieRoles.personId": sample_movie["movieRoles"][0]["personId"]}, True),
                ("movie title text search", "movies",
                 {"$text": {"$search": sample_movie["title"].split()[0]}}, False),
                ("person name text search", "people",
                 {"$text": {"$search": sample_person["name"].split()[0]}}, False),
            ]
            for label, collection_name, query_filter, can_natural in point_cases:
                entry = {
                    "name": label,
                    "collection": collection_name,
                    "defaultPlan": benchmark_find(db, collection_name, query_filter, args.warmup, args.runs),
                }
                if can_natural:
                    entry["naturalScan"] = benchmark_find(
                        db, collection_name, query_filter, args.warmup, args.runs, hint={"$natural": 1}
                    )
                else:
                    entry["naturalScan"] = "Not applicable: MongoDB $text requires the text index"
                point_results.append(entry)

        is_full_scale = counts["ratings"] >= 1_000_000
        output = {
            "database": db.name,
            "snapshotDigest": marker.get("digest") if marker else None,
            "readPreference": db.read_preference.name,
            "measuredAtUtc": datetime.now(timezone.utc).isoformat(),
            "serverVersion": db.command("buildInfo")["version"],
            "datasetCounts": counts,
            "datasetScope": (
                "full-scale dataset"
                if is_full_scale
                else "FIXTURE / SMALL DATASET ONLY — not valid as full-dataset X-03/X-04 performance evidence"
            ),
            "methodology": {
                "warmupRuns": args.warmup,
                "measuredRuns": args.runs,
                "timing": "End-to-end client+server wall-clock ms (full pipeline execution, no limit-1000 truncation) "
                          "plus server-side explain('executionStats') plan and doc/key examination counts.",
                "parameters": {
                    "genre": args.genre,
                    "secondGenre": args.second_genre,
                    "yearFrom": args.year_from,
                    "yearTo": args.year_to,
                    "minTitles": args.min_titles,
                    "minRatings": args.min_ratings,
                    "maxVotes": args.max_votes,
                    "minFilms": args.min_films,
                    "limit": args.limit,
                },
            },
            "olapPipelines": olap_results,
            "pointLookups": point_results,
        }
        print(json.dumps(output, indent=2))


if __name__ == "__main__":
    main()
