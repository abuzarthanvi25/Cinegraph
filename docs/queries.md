# Analytics Queries (MongoDB Queries A–D, Neo4j Queries 1–3)

This document covers the four MongoDB OLAP aggregations implemented in Step 4b (`AnalyticsRepository.java`, `AnalyticsService.java`, `AnalyticsController.java`, and `AnalyticsDtos.java`). The Neo4j graph queries (`1–3`, Step 5a) are documented in the last section.

## Design & Access Rules

- **Single collection, zero joins:** Every aggregation reads a single MongoDB collection (`ratings` for Query A; `movies` for Queries B–D) with no `$lookup`, no `$graphLookup`, and no application-side joins.
- **Single database per read (Decision D-2):** All `/api/insights/**` endpoints require `ANALYST` or `ADMIN` role. Protected `GET` requests authorize directly from the verified 15-minute HS256 JWT role claim without an extra MongoDB `users` lookup.
- **Safety bounds:** Every pipeline executes with `allowDiskUse(true)` and a 60-second `maxTime` cap.
- **Separate rating scales:** MovieLens ratings (`0.5–5.0`) and IMDb scores (`1–10`, `imdbVotes`) are never combined into one scale.

## Summary

| Query | Endpoint | Collection | Business Decision | Primary Supporting Index |
|---|---|---|---|---|
| **A — Demand trend** | `GET /api/insights/demand-trend` | `ratings` | Where to invest (growing vs. declining genres) | `ratings { genres: 1, ratedAt: 1 }` |
| **B — Supply gap** | `GET /api/insights/supply-gap` | `movies` | Acquisition priorities (high activity per title) | `movies { genres: 1, releaseYear: 1 }` *(year-only scans use `COLLSCAN`)* |
| **C — Under-discovered** | `GET /api/insights/under-discovered` | `movies` | What to promote or acquire (high quality, low awareness) | `movies { genres: 1, releaseYear: 1 }` |
| **D — Talent performance** | `GET /api/insights/talent` | `movies` | Talent-led acquisition (actors & directors drawing ratings) | `movies { genres: 1, releaseYear: 1 }` *(when `genre` is set)* |

---

## Query A — Genre Demand Trend

- **Business question:** How is audience rating activity per genre changing from year to year?
- **Collection:** `ratings` (uses denormalized `genres[]` copied from `movies` at write/ETL time so no join is needed).
- **Endpoint:** `GET /api/insights/demand-trend`
- **Authorization:** `ANALYST` or `ADMIN` (JWT role claim on `GET`).
- **Query parameters & validation:**
  - `genres` (`List<String>`, default empty → all genres; trimmed, deduplicated, max `30`)
  - `from` (`int`, default `2000`; `1800 <= from <= to <= 2100`)
  - `to` (`int`, default `2026`)
- **Aggregation stages:**
  1. Matches `ratedAt` across `[Jan 1 (from - 1) UTC, Jan 1 (to + 1) UTC)` so the first requested year (`from`) has a previous-calendar-year baseline.
  2. Uses three prefix paths (safe X-03 pipeline optimization preserving optional `genres`):
     - **Single genre (`genres.size() == 1`):** `$match { genres: genre, ratedAt: ... }` → `$project { rating, ratedAt }` → `$group` by `$year(ratedAt)` → `$project` with `genre: { $literal: genre }`. Skips `$unwind` completely, allowing MongoDB 8 to push grouping into its Slot-Based Execution Engine (`IXSCAN (SBE ixseek)`).
     - **Multiple genres (`genres.size() > 1`):** `$match { genres: { $in: genres }, ratedAt: ... }` → `$project` using `$filter` on `$genres` to drop non-requested genres *before* `$unwind` → `$group` by `{ genre, year }`.
     - **All genres (`genres.isEmpty()`):** `$match { ratedAt: ... }` → `$project { genres, rating, ratedAt }` → `$unwind "$genres"` → `$group` by `{ genre, year }`.
  3. `$setWindowFields` partitioned by `$genre`, sorted by `{ year: 1 }`, computing `previousRatings` over `window: { range: [-1, -1] }`.
  4. `$set` computes `growthPct` using document-form `$cond`:
     - When `previousRatings > 0`: `100 * (ratings - previousRatings) / previousRatings`
     - Otherwise (first year of data, or calendar gaps such as 2023 → 2026): `null`
  5. `$match { year: { $gte: from } }` drops the `(from - 1)` baseline year, `$project` emits final fields, `$sort { genre: 1, year: 1 }`.
- **Example JSON response (`AnalyticsDtos.Trend`):**
  ```json
  [
    { "genre": "Drama", "year": 2020, "ratings": 2, "avgRating": 4.5, "growthPct": null },
    { "genre": "Drama", "year": 2021, "ratings": 2, "avgRating": 4.0, "growthPct": 0.0 },
    { "genre": "Drama", "year": 2023, "ratings": 1, "avgRating": 5.0, "growthPct": null }
  ]
  ```
- **Indexes & limitations:**
  - Single-genre and multi-genre calls use `ratings { genres: 1, ratedAt: 1 }`.
  - When `genres` is omitted (all genres), the leading `genres` key is absent so MongoDB executes a `COLLSCAN` over `ratings`.
  - Measures **rating activity**, not streaming viewership or revenue.

---

## Query B — Genre Supply Gap

- **Business question:** Which genres draw the most ratings per available title in a release period?
- **Collection:** `movies` (reads embedded `genres[]` and pre-aggregated `ratingStats { count, sum, avg }`).
- **Endpoint:** `GET /api/insights/supply-gap`
- **Authorization:** `ANALYST` or `ADMIN`.
- **Query parameters & validation:**
  - `yearFrom` (`int`, default `2000`; `1800 <= yearFrom <= yearTo <= 2100`)
  - `yearTo` (`int`, default `2026`)
  - `minTitles` (`int`, default `5`; must be `>= 1`)
- **Aggregation stages:**
  1. `$match { releaseYear: { $gte: yearFrom, $lte: yearTo } }`.
  2. `$project { genres: 1, ratingStats: 1 }` (drops embedded `movieRoles` before unwinding).
  3. `$unwind "$genres"`.
  4. `$group` by `$genres`: `titles = $sum(1)`, `ratings = $sum("$ratingStats.count")`, `total = $sum("$ratingStats.sum")`. Zero-rating titles are included in `titles`.
  5. `$match { titles: { $gte: minTitles } }`.
  6. `$project`: `ratingsPerTitle = ratings / titles`; weighted `avgRating = ratings > 0 ? total / ratings : null` (never an unweighted average of movie averages; `null` if zero ratings).
  7. `$sort { ratingsPerTitle: -1, genre: 1 }`.
- **Example JSON response (`AnalyticsDtos.Supply`):**
  ```json
  [
    { "genre": "Drama", "titles": 3, "ratings": 5, "ratingsPerTitle": 1.6667, "avgRating": 4.4 },
    { "genre": "Comedy", "titles": 2, "ratings": 2, "ratingsPerTitle": 1.0, "avgRating": 4.0 }
  ]
  ```
- **Indexes & limitations:**
  - Because `movies { genres: 1, releaseYear: 1 }` leads with `genres`, a year-only filter scans `movies` (`COLLSCAN`). On 87,585 movies this is still fast, but must be confirmed by full-dataset benchmarking.
  - Multi-genre films count toward each of their genres; `ratingsPerTitle` proxies demand intensity, not financial return.

---

## Query C — Under-Discovered Titles

- **Business question:** Which films outperform their genre's weighted average while having low mainstream awareness (few IMDb votes)?
- **Collection:** `movies`.
- **Endpoint:** `GET /api/insights/under-discovered`
- **Authorization:** `ANALYST` or `ADMIN`.
- **Query parameters & validation:**
  - `genre` (`String`, default `"Drama"`; required, non-blank)
  - `minRatings` (`int`, default `20`; must be `>= 1`)
  - `maxVotes` (`long`, default `10000`; must be `>= 0`)
  - `limit` (`int`, default `20`; `1..100`)
- **Aggregation stages:**
  1. `$match { genres: genre, "ratingStats.count": { $gte: minRatings } }`.
  2. `$project { _id: 1, title: 1, imdbVotes: 1, ratingStats: 1 }` (drops `movieRoles`).
  3. `$setWindowFields` with `window: { documents: ["unbounded", "unbounded"] }` sums `genreSum = $sum("$ratingStats.sum")` and `genreCount = $sum("$ratingStats.count")` across **all** eligible titles in the genre **before** filtering by `imdbVotes`.
  4. `$match { imdbVotes: { $type: "number", $lte: maxVotes } }` (excludes titles with null/missing IMDb vote counts).
  5. Sequential `$set` stages: first `genreAverage = genreSum / genreCount`, then `lift = ratingStats.avg - genreAverage`.
  6. `$match { lift: { $gt: 0 } }` → `$sort { lift: -1, _id: 1 }` → `$limit` → `$project` final fields.
- **Example JSON response (`AnalyticsDtos.Discovery`):**
  ```json
  [
    {
      "id": 3,
      "title": "Third Film (2002)",
      "avgRating": 5.0,
      "ratings": 1,
      "imdbVotes": 300,
      "genreAverage": 4.4,
      "lift": 0.6
    }
  ]
  ```
- **Indexes & limitations:**
  - Uses the leading `genres` prefix of `movies { genres: 1, releaseYear: 1 }` (`IXSCAN`).
  - Titles without IMDb vote counts (`imdbVotes: null`) are excluded so missing data is not mistaken for zero awareness.

---

## Query D — Talent Performance

- **Business question:** Which actors or directors draw the largest and highest-rated audiences across their credited films?
- **Collection:** `movies` (reads embedded `movieRoles[] { personId, name, roleType }` and `ratingStats`).
- **Endpoint:** `GET /api/insights/talent`
- **Authorization:** `ANALYST` or `ADMIN`.
- **Query parameters & validation:**
  - `role` (`String`, default `"ACTOR"`; must be `"ACTOR"` or `"DIRECTOR"`)
  - `genre` (`String`, optional; blank treated as unfiltered)
  - `yearFrom` (`int`, default `2000`; `1800 <= yearFrom <= 2100`)
  - `minFilms` (`int`, default `3`; must be `>= 1`)
  - `limit` (`int`, default `20`; `1..100`)
- **Aggregation stages:**
  1. `$match { releaseYear: { $gte: yearFrom }, "movieRoles.roleType": role }` (plus `genres: genre` when provided).
  2. `$project` filters embedded `movieRoles` via `$filter` to retain only entries with `roleType == role` *before* unwinding.
  3. `$unwind "$movieRoles"`.
  4. `$group` by `$movieRoles.personId`: `name = $first("$movieRoles.name")`, `films = $sum(1)`, `ratings = $sum("$ratingStats.count")`, `total = $sum("$ratingStats.sum")`.
  5. `$match { films: { $gte: minFilms } }`.
  6. `$project`: `id`, `name`, `films`, `ratings`, and weighted `avgRating = ratings > 0 ? total / ratings : null`.
  7. `$sort { ratings: -1, id: 1 }` → `$limit`.
- **Example JSON response (`AnalyticsDtos.Talent`):**
  ```json
  [
    { "id": "nm0000002", "name": "Person 2", "films": 4, "ratings": 6, "avgRating": 4.1667 },
    { "id": "nm0000003", "name": "Person 3", "films": 2, "ratings": 3, "avgRating": 4.0 }
  ]
  ```
- **Indexes & limitations:**
  - When `genre` is provided, uses `movies { genres: 1, releaseYear: 1 }` (`IXSCAN`). When `genre` is omitted, scans `movies` (`COLLSCAN`).
  - Reflects IMDb **principal** actor/director credits only (one merged entry per `(person, movie, roleType)` so multi-character credits never inflate counts).

---

## Benchmark Methodology (X-04) & Verification Status (X-03)

### Why the Old Benchmark Method Was Replaced (X-04)
The reference script ran `find(..., limit: 1000)` on `ratings { genres, ratedAt }` and `movies { genres, releaseYear }`. Truncating at 1,000 documents invalidates OLAP index comparisons because a `$natural` collection scan also stops early once 1,000 matches are found, whereas real Queries A–D aggregate **all** matching documents.

### Read-Only Full-Pipeline Benchmark (`databases/tests/benchmark_indexes.py`)
`databases/tests/benchmark_indexes.py` executes the **exact complete aggregation pipelines** from `AnalyticsRepository.java` (never creating, modifying, or dropping indexes or documents):
- **Warm-up & repetitions:** `1` warm-up run + `7` measured runs per pipeline (configurable via `--warmup` and `--runs`), reporting `minMs`, `medianMs`, `p95Ms`, and `maxMs` of end-to-end client+server wall-clock execution time.
- **Server-side plan evidence:** Runs `explain("executionStats")` on the full aggregation for both the default query planner and `hint: { $natural: 1 }`, reporting the winning scan stage (classic `IXSCAN`/`COLLSCAN` and MongoDB 8 SBE `ixseek`/`scan`), `indexName`, `docsExamined`, `keysExamined`, and `pipelineReturnedRows`.
- **Point/text lookups separated:** CRUD and text-search indexes (`userId/ratedAt`, `movieId`, `movieRoles.personId`, `title` text, `name` text) are benchmarked in a separate `pointLookups` section so OLAP metrics stay unpolluted.

### Reproducible Command
```powershell
# Replace database name with cinegraph_stage_full for full-dataset benchmarking
$env:MONGO_URI = 'mongodb://mongo1:27017,mongo2:27018,mongo3:27019/cinegraph_stage_fixture?replicaSet=rs0'
.venv\Scripts\python.exe databases/tests/benchmark_indexes.py --max-votes 300
```

### Fixture-Only Validation Run (**NOT** Full-Dataset Evidence)

Executed read-only on **2026-12-29** against **`cinegraph_stage_fixture`** (MongoDB `8.0.40` replica set `rs0`; **4 movies, 6 ratings, 5 people, 2 users**; `1` warm-up + `7` runs, `--genre Drama --second-genre Comedy --year-from 2000 --year-to 2026 --min-titles 1 --min-ratings 1 --max-votes 300 --min-films 2 --limit 20`):

| Pipeline (Collection) | Default Plan & Index | Docs / Keys | Rows | Default Median / p95 | `$natural` Median / p95 |
|---|---|---|---:|---|---|
| **Query A — single genre** (`ratings`) | `IXSCAN (SBE ixseek)` · `genres_1_ratedAt_1` | 5 / 5 | 3 | 4.64 ms / 5.03 ms | 4.37 ms / 5.25 ms |
| **Query A — multi-genre** (`ratings`) | `IXSCAN` · `genres_1_ratedAt_1` | 6 / 7 | 4 | 3.93 ms / 4.98 ms | 4.02 ms / 5.41 ms |
| **Query A — all genres** (`ratings`) | `COLLSCAN` · *(none)* | 6 / 0 | 4 | 3.73 ms / 6.74 ms | 3.99 ms / 8.68 ms |
| **Query B — supply gap** (`movies`) | `COLLSCAN` · *(none)* | 4 / 0 | 2 | 3.30 ms / 4.66 ms | 3.39 ms / 3.93 ms |
| **Query C — under-discovered** (`movies`) | `IXSCAN` · `genres_1_releaseYear_1` | 3 / 3 | 2 | 4.61 ms / 5.21 ms | 3.53 ms / 5.18 ms |
| **Query D — talent (actor + genre)** (`movies`) | `IXSCAN` · `genres_1_releaseYear_1` | 3 / 3 | 1 | 3.59 ms / 3.80 ms | 3.42 ms / 4.11 ms |
| **Query D — talent (actor, all genres)** (`movies`) | `COLLSCAN` · *(none)* | 4 / 0 | 2 | 3.42 ms / 3.91 ms | 3.52 ms / 4.63 ms |

> **Important verification status (X-03 & X-04):**
> - The table above validates **script correctness, query plans, and index selection only** on the 4-movie fixture (where 3–5 ms is pure driver/network overhead, not scan cost).
> - **X-03 (`< 1.5 s` target on Query A) and full-scale X-04 index speedup measurements are NOT yet verified** because `cinegraph_stage_full` (87,585 movies, 15,000 users, ~2.4M ratings) is not loaded locally yet.
> - Before marking X-03 or X-04 fully complete for the final report, run `benchmark_indexes.py` against `cinegraph_stage_full` (with production-realistic defaults such as `--min-titles 5 --min-ratings 20 --max-votes 10000 --min-films 3`) and update this section with the measured full-dataset numbers; if all-genre Query A still exceeds 1.5 s, decide with the team whether to add a `ratings { ratedAt: 1 }` index or require at least one genre.

---

# Graph Queries (Neo4j 1–3)

Step 5a: `GraphRepository.java`, `GraphService.java`, `GraphController.java`, `GraphDtos.java`; the same Cypher is in `databases/scripts/graph_queries.cypher` (checked by `databases/tests/graph_smoke.py` on the fixture).

- **One database per read:** every endpoint runs one Cypher statement on Neo4j. `GET` requests authorize from the JWT role (D-2), so they never touch MongoDB.
- **Indexes:** the uniqueness constraints `movie_id`, `user_id` and `person_id` in `databases/scripts/constraints.cypher` give the index lookup for the starting node. The rest of each query is relationship traversal, so no other index is needed.
- **Bounds:** the reference graph queries 1 and 2 followed every matching path. On the full graph (87,585 movies, 15,001 users, 2,398,746 `RATED`) that was too slow (X-01, X-02), so both now sample a fixed number of paths (constants in `GraphRepository`).

| Query | Endpoint | Access | Decision it supports |
|---|---|---|---|
| **Graph query 1 — Also liked** | `GET /api/movies/{id}/also-liked?limit=20` | public | Movie page: what to watch next |
| **Graph query 2 — Recommendations** | `GET /api/users/me/recommendations?limit=20` | signed-in user | "For you" page |
| **Graph query 3 — Casting suggestions** | `GET /api/insights/casting/{directorId}?minShared=2&limit=20` | `ANALYST`, `ADMIN` | Which actors a director could cast next |

The watchlist (`GET /api/users/me/watchlist`, and `GET/POST/DELETE /api/users/me/watchlist/{movieId}` to check, add or remove one movie) is a `WATCHLISTED` edge owned by Neo4j. It is not queued in the outbox: if Neo4j is down the write fails. A newly registered user gets a `User` node through the outbox; until then a watchlist write returns 404.

## Graph query 1 — Also Liked

```cypher
MATCH (m:Movie {id: $id})<-[r1:RATED]-(v:User)
WHERE r1.rating >= 4
WITH m, v ORDER BY r1.rating DESC, v.id LIMIT $raters        // 500
MATCH (v)-[r2:RATED]->(o:Movie)
WHERE r2.rating >= 4 AND o <> m
RETURN o.id AS id, o.title AS title, o.year AS year, count(v) AS score
ORDER BY score DESC, id LIMIT $limit
```

- Follows at most 500 of the movie's 4+ raters. They are picked by rating and then by user id; ids are UUIDs, so this is a stable, effectively random sample. `score` = sampled viewers who also gave the other movie 4+.
- The sample keeps the same top results: for movie 318 the top 5 with all 4+ raters and with 500 are the same five movies (Pulp Fiction, The Silence of the Lambs, Forrest Gump, The Matrix, Schindler's List), only in a different order.

## Graph query 2 — Recommendations

```cypher
MATCH (u:User {id: $userId})-[s:RATED|WATCHLISTED]->(seed:Movie)
WHERE type(s) = 'WATCHLISTED' OR s.rating >= 4
WITH u, seed, max(coalesce(s.rating, 5.0)) AS weight
ORDER BY weight DESC, seed.id LIMIT $seeds                     // 20
MATCH (seed)<-[r1:RATED]-(v:User)
WHERE v <> u AND r1.rating >= 4
WITH u, v, count(*) AS overlap
ORDER BY overlap DESC, v.id LIMIT $neighbours                  // 50
MATCH (v)-[r2:RATED]->(c:Movie)
WHERE r2.rating >= 4
WITH u, c, count(v) AS score
WHERE NOT EXISTS { MATCH (u)-[:RATED|WATCHLISTED]->(c) }
RETURN c.id AS id, c.title AS title, c.year AS year, score
ORDER BY score DESC, id LIMIT $limit
```

1. **Seeds:** the user's 20 best-rated (4+) or watchlisted movies (a watchlisted movie counts as 5). `RATED` edges carry no date, so "latest" is not available.
2. **Neighbours:** the 50 viewers who gave 4+ to the most of those seeds (user-based collaborative filtering).
3. **Candidates:** movies those neighbours rated 4+, grouped first and then filtered against what the user has already rated or watchlisted. Grouping first means the "already seen" check runs once per movie instead of once per path; this matters for heavy raters (5,812 ratings).

## Graph query 3 — Casting Suggestions

Unchanged from the reference: actors who worked with the director's regulars (2+ films with the director) but never with the director, alive (`deathYear IS NULL`), ranked by how many regulars they share. Already fast, because a director's films are few.

## Measured on the full graph (X-01, X-02)

Neo4j 5 in local Docker, `cinegraph_stage_full` snapshot, warm cache, `cypher-shell` timing (2026-12-30). Users are picked by number of ratings (median user = 73).

| Query | Input | Reference (unbounded) | Step 5a |
|---|---|---:|---:|
| Graph query 1 | movie 318 (most rated, 7,619 ratings) | 1.31 s | 0.09–0.11 s |
| Graph query 1 | movies 356, 1 | — | 0.11–0.13 s |
| Graph query 2 | median user (73 ratings) | **109.5 s** | 0.10 s |
| Graph query 2 | 300-rating user | — | 0.07 s |
| Graph query 2 | heaviest user (5,812 ratings) | — | 0.11 s |
| Graph query 3 | Spielberg (`nm0000229`) | 0.01 s | same query |
| Graph query 3 | Michael Curtiz (most director–cast links) | 0.02 s | same query |

Through the API (`/api/movies/318/also-liked`, warm): 0.13 s; `/api/users/me/recommendations` for a new account with one rating and two watchlisted movies: 0.06–0.09 s. Targets were graph query 1 < 500 ms and graph query 2 < 2 s.
