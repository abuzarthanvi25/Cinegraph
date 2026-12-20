# CineGraph: project context

What is being built and why. Read this before designing or implementing any feature.
Sources: the pitch deck (`docs/LSMDB-Cinegraph-presentation.pdf`), the scoped plan v2 and the team's design notes (state of 7 Dec 2026).
How the code is organised lives in [`AGENTS.md`](../AGENTS.md); this file covers the product, the data and the database design.

> Mock-up figures (titles, names, counts) are illustrative. Data figures marked "plan" are estimates until the real load.

---

## 1. The product

**CineGraph is a content-intelligence service for the team that runs a streaming or film-distribution catalogue.** Viewers browse, rate and save movies. The content team turns those ratings into decisions about what to **invest in, acquire, promote and cast**.

- **Open catalogue:** anyone can search and filter movies and open a movie to see its cast, tags, ratings and what its viewers also liked.
- **Personal recommendations:** registered users rate movies, keep a watchlist and get suggestions. **No AI**: collaborative filtering by counting shared high ratings in a graph query. Nothing is trained.
- **Genre insights:** analysts see which genres grow or decline and which have strong demand but too few titles.
- **Talent and casting:** analysts rank actors and directors by the audience their films draw, and get casting suggestions close to a director's regular cast.

**Team:** Mohamed Ouballouk, Muhammad Haroon Shahzad, Muhammad Abuzar Thanvi (MSc AI and Data Engineering, University of Pisa).
**Course:** Large Scale and Multi-Structured Data Bases (LSMSDB), 2026-27; instructors Pietro Ducange and Federico Frati.
**Scope (plan):** 4 actors, 13 features, 30 endpoints, 5 views, 4 Mongo aggregations, 3 graph queries, 7 Mongo indexes.

### Hard project rules (the project is rejected if broken)
1. **NoSQL / OLAP-centred:** few collections, no relational feel.
2. **No joins:** no `$lookup`, no `$graphLookup`, no application-side joins (the server never merges two collections or two databases in one response). Embedding and copying data at write time are the accepted price. Every read touches **one collection or one Cypher pattern**; pages are composed by the client from separate calls.
3. **Avoid cross-database queries:** don't build a response from both MongoDB and Neo4j unless absolutely necessary (performance). Each endpoint reads one database; only writes (and the admin health check) touch both.

---

## 2. Actors and features

Each actor has everything the previous one has (role hierarchy ADMIN > ANALYST > USER > Guest).

| Actor | How they get the role | Can do |
|---|---|---|
| Guest | No login | Browse/search movies and people; "viewers also liked" |
| User | Registers (role USER, JWT) | + account, watchlist, ratings, recommendations |
| Analyst | A User promoted by an Admin (endpoint 28) | + Insights and Talent |
| Admin | Seeded account | + catalogue maintenance, roles, IMDb refresh, health |

Everyone logs in on the same page; there is no separate analyst/admin registration.

| ID | Feature | Actor | DB |
|---|---|---|---|
| F1 | Browse catalogue: search/filter movies, movie page (cast and crew, tags, rating stats), person page | Guest | Mongo |
| F2 | Viewers also liked (G1) | Guest | Neo4j |
| F3 | Account: register, log in, edit, delete | User | Both |
| F4 | Watchlist: add, remove, list | User | Neo4j |
| F5 | My ratings: rate, change, delete, list (movie statistics follow) | User | Both |
| F6 | Recommendations (G2) | User | Neo4j |
| F7 | Genre demand trend (A) | Analyst | Mongo |
| F8 | Supply gap (B) | Analyst | Mongo |
| F9 | Under-discovered titles (C) | Analyst | Mongo |
| F10 | Talent performance (D) | Analyst | Mongo |
| F11 | Casting suggestions (G3) | Analyst | Neo4j |
| F12 | Catalogue maintenance: create/update/delete movies, edit people, remove ratings | Admin | Both |
| F13 | Operations: grant Analyst role, refresh IMDb ratings/votes, replica set / Neo4j / pending-sync status | Admin | Both |

---

## 3. Data sources

Real data from two providers (variety: CSV + gzipped TSV, different grains). About 1.6 GB of source files, about 0.75 GB loaded (plan). **Not pre-aggregated:** apart from IMDb's own rating and vote count, every file is one row per event or record; all statistics are computed by us. **Licences forbid committing the data files to the repo.**

**MovieLens ml-32m (CSV):** 32,000,204 ratings and 2,000,072 tag applications, 87,585 movies, 200,948 users, 1995-2023; half-star scale 0.5-5.0; epoch-second timestamps.

| File | Columns | Used for |
|---|---|---|
| ratings.csv | userId, movieId, rating, timestamp | ratings, rating stats, HistoricalViewer graph edges |
| tags.csv | userId, movieId, tag, timestamp | top 5 tags per movie |
| movies.csv | movieId, title, genres (`\|`-separated) | movies |
| links.csv | movieId, imdbId, tmdbId | key to IMDb (`tt` + imdbId zero-padded to 7 digits = `tconst`) |

**IMDb non-commercial (gzipped TSV, `\N` = null, refreshed daily):**

| File | Used for |
|---|---|
| title.basics | release year (`startYear`, fallback: year in MovieLens title), runtime |
| title.ratings | imdbRating, imdbVotes (market awareness, query C) |
| title.principals | movie roles: actor/actress → ACTOR, director → DIRECTOR (`roleType`); `ordering` → `billingOrder`; first 10 actors, at most 4 directors |
| name.basics | person name, birth/death year |

**ETL (once, in `databases/`):** link keys → movies (+ IMDb fields) → top 5 tags → sample **15,000 users** (fixed seed) and keep all their ratings (~2.4M), copying title and genres into each rating and accumulating `ratingStats` → movie roles and people (`actedCount`, `directedCount`, `knownFor` = 5 most-voted credited movies) → graph. Neo4j gets **HistoricalViewer nodes only for sampled raters with ≥ 100 ratings**, plus ~200 synthetic test users. Batches: `insertMany`/`bulkWrite` and Cypher `UNWIND` + `MERGE`. Parse IMDb TSV by splitting on tabs (no CSV quoting).

**Velocity:** IMDb ratings/votes reloaded by the Admin (endpoint 29); users change ratings and watchlists live. MovieLens is a fixed snapshot.

---

## 4. Domain model (final UML, slide 10)

- **RegisteredUser** (userId, username, passwordHash, registrationDate, role: `UserRole`). `UserRole` = USER | ANALYST | ADMIN (no role subclasses).
- **HistoricalViewer** (viewerId, source): a MovieLens rater. `source` = where the viewer comes from (meaning still open, see §11).
- **Rating** (rating, ratedAt): RegisteredUser 0..1 — *rates* — 0..* Rating; HistoricalViewer 0..1 — *rates* — 0..* Rating; constraint `{Each Rating has exactly one rater: RegisteredUser XOR HistoricalViewer}`. Rating 0..* — *about* — 1 Movie.
- **Movie** (movieId, imdbId, title, releaseYear, runtimeMinutes, genres[], imdbRating, imdbVotes) — 1 RatingStats (count, avg), 0..* TagCount (tag, count), 0..* MovieRole.
- **MovieRole** (roleType: `RoleType`, billingOrder, characterName: String[]) 0..* — *by* — 1 Person. `RoleType` = ACTOR | DIRECTOR. One row of `title.principals`; acting and directing the same film = two movie roles.
- **Person** (personId, name, birthYear, deathYear, actedCount, directedCount) — 0..* KnownFor (movieId, title).
- RegisteredUser 0..* — *watchlists (Neo4j)* — 0..* Movie.

Plain associations (no composition diamonds); RatingStats, TagCount, MovieRole and KnownFor are still embedded in MongoDB (§5).

**UML → storage names:** class `MovieRole` = embedded `movies.movieRoles[]` with `roleType`, `billingOrder`, `characterName`; class `HistoricalViewer` = Neo4j label `:HistoricalViewer` and `raterId` `"ml:<viewerId>"` in `ratings`; `UserRole` = `users.role`.

---

## 5. MongoDB design (source of truth)

### Collections (4 + 1 technical)

| Collection | Fields |
|---|---|
| `movies` | `_id` (movieId), imdbId, title, releaseYear, runtimeMinutes, genres[], imdbRating, imdbVotes, `ratingStats {count, sum, avg}`, `topTags[] {tag, count}`, `movieRoles[] {personId, name, roleType, billingOrder, characterName[]}` |
| `ratings` | `_id` (`"ml:<viewerId>:<movieId>"` or `"app:<userId>:<movieId>"`), raterId, movieId, rating, ratedAt, **title, genres[]** (copied) |
| `people` | `_id` (personId = `nconst`), name, birthYear, deathYear, actedCount, directedCount, `knownFor[] {movieId, title}` |
| `users` | `_id`, username (unique), passwordHash (bcrypt), role (USER/ANALYST/ADMIN), registrationDate |
| `pending_sync` | `_id`, operation, payload, createdAt, attempts (Neo4j changes still to apply) |

### Embedding and how copies stay in sync

| Embedded | Inside | Bound | Kept in sync by |
|---|---|---|---|
| movieRoles[] | movies | ≤ 14 (cap open, §11) | person edit (27): `updateMany` on `movies.movieRoles` |
| topTags[] | movies | ≤ 5 (cap open, §11) | loaded once by the ETL |
| ratingStats | movies | 1 | every rating change (10, 15, 16, 26), in the **same transaction** as the rating |
| title, genres[] | ratings | 2 fields | movie edit (24): `updateMany` on `ratings` |
| knownFor[] | people | ≤ 5 (cap open, §11) | snapshot, refreshed on ingestion |

Ratings are **not** embedded in movies (unbounded, 16 MB limit).

### Aggregations

| ID | Requirement | Collection | Pipeline (plan) | Decision |
|---|---|---|---|---|
| A | Demand per genre over time: per genre and year, #ratings, avg, growth vs previous year | ratings | `$match` genres, ratedAt → `$unwind` genres → `$match` → `$group {genre, year}` → `$setWindowFields` (previous year) → `$addFields` growth | Where to invest |
| B | Under-supplied genres: titles, ratings, ratings per title, weighted avg, for a release period | movies | `$match` years → `$unwind` genres → `$group` (sum count, sum sum) → `$addFields` perTitle, avg → `$match` minTitles → `$sort` | Acquisition priorities |
| C | Under-discovered titles: well above genre average, few IMDb votes | movies | `$match` genre, count ≥ min → `$unwind` → `$match` → `$setWindowFields` genre avg → `$match` votes ≤ max → `$addFields` lift → `$sort` → `$limit` | What to promote/acquire |
| D | Rank actors/directors by ratings drawn and weighted avg, by genre, year, min films | movies | `$match` → `$unwind` movieRoles → `$match` roleType → `$group` personId → `$match` minFilms → `$addFields` avg → `$sort` → `$limit` | Talent-led acquisition |

Weighted average = Σ rating sums ÷ Σ rating counts. Implement with `MongoTemplate` + `Aggregation` API (`SetWindowFieldsOperation` for A and C).

### Indexes (each validated: `hint({$natural:1})` vs index, `explain("executionStats")`, 1 warm-up + 7 runs, median and p95)

| # | Index | Supports |
|---|---|---|
| 1 | ratings `{genres, ratedAt}` | A |
| 2 | ratings `{raterId, ratedAt}` | my ratings (14), account delete (10) |
| 3 | ratings `{movieId}` | movie edit/delete sync (24, 25) |
| 4 | movies `{genres, releaseYear}` | B, C, D, catalogue filters (1) |
| 5 | movies `{movieRoles.personId}` | person edit sync (27) |
| 6 | movies `{title: "text"}` | title search (1) |
| 7 | people `{name: "text"}` | name search (4) |
| + | users `{username}` unique | login, register |

---

## 6. Neo4j design (derived from MongoDB)

**Nodes:** `User {id, username}` (all registered users, any role), `HistoricalViewer {id}`, `Movie {id, title, year}`, `Person {id, name}`. Unique constraint on `id` per label. Names/titles live on the nodes so graph answers need no MongoDB lookup.

**Relationships:** `(User)-[:RATED {rating}]->(Movie)`, `(HistoricalViewer)-[:RATED {rating}]->(Movie)`, `(User)-[:WATCHLISTED]->(Movie)`, `(Person)-[:ACTED_IN]->(Movie)`, `(Person)-[:DIRECTED]->(Movie)` (one edge per MovieRole, type from `roleType`).

**Watchlists exist only in Neo4j.** Not in the graph: rating stats, tags, knownFor, ratedAt, billingOrder, characterName, person years, IMDb fields.

| Query | Endpoint | Path | Result |
|---|---|---|---|
| G1 Viewers also liked | `GET /api/movies/{id}/also-liked` | Movie ← RATED(4+) – HistoricalViewer – RATED(4+) → Movie | Movies the same viewers rated 4+, ranked by shared viewers |
| G2 Recommendations | `GET /api/users/me/recommendations` | User – WATCHLISTED or RATED(4+) → Movie ← RATED(4+) – HistoricalViewer – RATED(4+) → Movie | Unseen movies, ranked by viewer count; excludes already rated/saved |
| G3 Casting suggestions | `GET /api/insights/casting/{directorId}` | Person – DIRECTED → Movie ← ACTED_IN – Person – ACTED_IN → Movie ← ACTED_IN – Person | Actors who worked with the director's regular cast but never with the director, ranked by shared co-stars |

```cypher
// G1
MATCH (m:Movie {id:$id})<-[r1:RATED]-(v:HistoricalViewer)-[r2:RATED]->(o:Movie)
WHERE r1.rating >= 4 AND r2.rating >= 4 AND o <> m
RETURN o.id AS id, o.title AS title, count(DISTINCT v) AS sharedViewers
ORDER BY sharedViewers DESC LIMIT $limit

// G2
MATCH (u:User {id:$userId})-[s:WATCHLISTED|RATED]->(seed:Movie)
WHERE type(s) = "WATCHLISTED" OR s.rating >= 4
MATCH (seed)<-[r1:RATED]-(v:HistoricalViewer)-[r2:RATED]->(c:Movie)
WHERE r1.rating >= 4 AND r2.rating >= 4 AND NOT (u)-[:WATCHLISTED|RATED]->(c)
RETURN c.id AS id, c.title AS title, count(DISTINCT v) AS score
ORDER BY score DESC LIMIT $limit

// G3
MATCH (d:Person {id:$directorId})-[:DIRECTED]->(:Movie)<-[:ACTED_IN]-(regular:Person)
WITH d, collect(DISTINCT regular) AS regulars
UNWIND regulars AS r
MATCH (r)-[:ACTED_IN]->(:Movie)<-[:ACTED_IN]-(cand:Person)
WHERE NOT cand IN regulars AND cand <> d
WITH cand, count(DISTINCT r) AS sharedCollaborators WHERE sharedCollaborators >= $minShared
RETURN cand.id AS id, cand.name AS name, sharedCollaborators
ORDER BY sharedCollaborators DESC LIMIT $limit
```

G2 cold start (no ratings, empty watchlist): fall back to the catalogue sorted by most rated. G3 fans out widely (median ~4,000 candidates), so always apply `minShared` and `limit`. Use `Neo4jClient` for these queries; they return small DTOs.

---

## 7. REST API (30 endpoints)

| # | Endpoint | Notes | F | Access |
|---|---|---|---|---|
| 1 | GET /api/movies | q, genre, yearFrom, yearTo, minRatings, sort, page | F1 | Public |
| 2 | GET /api/movies/{id} | | F1 | Public |
| 3 | GET /api/movies/{id}/also-liked | limit | F2 | Public |
| 4 | GET /api/people | q, page | F1 | Public |
| 5 | GET /api/people/{id} | | F1 | Public |
| 6 | POST /api/auth/register | username, password; also creates the User node | F3 | Public |
| 7 | POST /api/auth/login | returns JWT | F3 | Public |
| 8 | GET /api/users/me | | F3 | User |
| 9 | PUT /api/users/me | | F3 | User |
| 10 | DELETE /api/users/me | removes account, its ratings and graph node | F3 | User |
| 11 | GET /api/users/me/watchlist | | F4 | User |
| 12 | POST /api/users/me/watchlist/{movieId} | | F4 | User |
| 13 | DELETE /api/users/me/watchlist/{movieId} | | F4 | User |
| 14 | GET /api/users/me/ratings | page | F5 | User |
| 15 | PUT /api/users/me/ratings/{movieId} | rating 0.5-5.0; create or replace | F5 | User |
| 16 | DELETE /api/users/me/ratings/{movieId} | | F5 | User |
| 17 | GET /api/users/me/recommendations | limit | F6 | User |
| 18 | GET /api/insights/demand-trend | genres, from, to | F7 | Analyst |
| 19 | GET /api/insights/supply-gap | yearFrom, yearTo, minTitles | F8 | Analyst |
| 20 | GET /api/insights/under-discovered | genre, minRatings, maxVotes, limit | F9 | Analyst |
| 21 | GET /api/insights/talent | role, genre, yearFrom, minFilms, limit | F10 | Analyst |
| 22 | GET /api/insights/casting/{directorId} | minShared, limit | F11 | Analyst |
| 23 | POST /api/admin/movies | | F12 | Admin |
| 24 | PUT /api/admin/movies/{id} | | F12 | Admin |
| 25 | DELETE /api/admin/movies/{id} | also its ratings and graph node | F12 | Admin |
| 26 | DELETE /api/admin/ratings/{id} | moderation | F12 | Admin |
| 27 | PUT /api/admin/people/{id} | | F12 | Admin |
| 28 | PUT /api/admin/users/{id}/role | USER \| ANALYST | F13 | Admin |
| 29 | POST /api/admin/ingestions | newer title.ratings file on the server | F13 | Admin |
| 30 | GET /api/admin/health | replica set, Neo4j, pending sync | F13 | Admin |

Mongo reads: 1-2, 4-5, 8, 14, 18-21. Neo4j reads: 3, 11, 17, 22. Only the health check contacts both.

---

## 8. Consistency, deployment, CAP

- **Architecture (final, as implemented):** Java 21 + Spring Boot 4.2.1 REST API (Swagger via springdoc), React + Vite frontend, MongoDB 8.0 replica set `rs0` (3 members), Neo4j 5 single instance. Details in AGENTS.md §2-3.
- **Write path:** (1) MongoDB with `w: majority, j: true` (a rating and its movie's `ratingStats` in one transaction, needs `MongoTransactionManager`); (2) apply the change in Neo4j; (3) if Neo4j fails, insert into `pending_sync` and return success with a warning. A `@Scheduled` job retries with idempotent `MERGE`; `/api/admin/health` shows the backlog.
- **Cascades:** movie delete → its ratings (index 3) + `DETACH DELETE` node; account delete → its ratings (adjust `ratingStats`) + `DETACH DELETE` node; person edit → `updateMany` on `movies.movieRoles` + node name; movie edit → `updateMany` on ratings copies + node title/year.
- **Reads:** `readPreference: nearest`, `readConcern: local`. Writes behave CP, reads lean AP. If Neo4j is down, graph endpoints fail but Mongo insights keep working.
- **Deployment:** Docker locally (`deploy/local/`); 3 Virtual Lab VMs, one `mongod` each in replica set `rs0`, Neo4j single instance, API on one VM.
- **Sharding (argued only):** ~0.75 GB fits one node. With more nodes: shard ratings on hashed `movieId`, movies on hashed `_id`.

---

## 9. UI (mock-ups in `frontend/design/mockups/`)

Theme: navy `#141733` + gold `#F2B33D` on warm off-white. Posters are typographic tiles (initials) because the datasets have no artwork. Top nav: For you · Catalogue · People (+ Insights · Talent for analysts), title search, user menu showing the role.

| File | Screen | Actor | Endpoints |
|---|---|---|---|
| 00 | Screen map (actors × screens × databases) | | |
| 01, 02 | Log in, Create account | Guest | 6, 7 |
| 03 | Catalogue: search, filters, guest banner | Guest | 1 |
| 04 | Movie page: stats, tags, cast, rate, watchlist, viewers also liked (Guest read-only) | User | 2, 3, 12, 13, 15, 16 |
| 05 | People search + person page | Guest | 4, 5 |
| 06 | For you: recommendations, watchlist, recent ratings | User | 11, 13, 14, 17 |
| 07 | My account and my ratings | User | 8-10, 14-16 |
| 08 | Insights: demand trend (A), supply gap (B), under-discovered (C), 4 tiles | Analyst | 18-20 |
| 09 | Talent (D) and casting suggestions (G3) with path explainer | Analyst | 4, 21, 22 |
| 10-13 | Admin movies: list, new, edit, delete confirm | Admin | 1, 2, 4, 23-25 |
| 14 | Admin operations: health, IMDb refresh, roles, rating removal | Admin | 26, 28-30 |

Not drawn: person edit form (27), which reuses the movie form layout. Role change and rating removal take typed IDs (no endpoint lists users or a movie's ratings).

---

## 10. Testing (plan)

| Group | Evidence |
|---|---|
| All 30 endpoints, role checks (401/403), input errors | JUnit 5 + MockMvc, Postman collection |
| ETL rules (keys, caps, dropped persons, idempotent re-ingestion) | JUnit |
| A-D and G1-G3 on small fixtures with known answers | JUnit + Testcontainers |
| Index experiment | docs/keys examined, median, p95 per index |
| Replication/CAP | stop the primary (election, failed writes), stale reads from a secondary |
| Cross-DB consistency | stop Neo4j, rate a movie, 1 pending event, restart, replay; compare **only app users' ratings** (graph holds a subset) |

---

## 11. Open points

| Topic | Resolution / status |
|---|---|
| Security | JWT + `spring-boot-starter-security` with role hierarchy is planned but **not yet added** to the backend |
| Registration (6) | Writes to both: create the `User` node at registration (G2 needs it) |
| Role change (28), IMDb refresh (29) | MongoDB only (graph stores no role or IMDb fields) |
| Graph label `User` | Stands for the UML `RegisteredUser` (all roles) |
| Mock-up 02 text | "Your ratings improve recommendations for everyone" is untrue (G1/G2 bridge only through HistoricalViewer): use "Your ratings shape your own recommendations" |
| Movie search by actor | Not in endpoint 1; actors are found through People search (4, 5) |
| `HistoricalViewer.source` | Meaning unconfirmed (working idea: where the viewer comes from, e.g. MovieLens). Not produced by the ETL yet; decide what it holds and whether it is stored or read from the `ml:` prefix of `raterId` |
| Array caps vs UML `0..*` | UML now shows MovieRole, TagCount and KnownFor as `0..*`; the tested ETL caps them at 10 actors + 4 directors, 5 tags, 5 knownFor (validators `maxItems` 14/5/5), which bounds the embedded arrays (16 MB limit). Keep or drop the caps: open |
| One rating per rater and movie | Dropped from the final UML; the tested design still enforces it through the rating `_id` (`ml:`/`app:<rater>:<movieId>`) and endpoint 15 relies on it. Keep or drop: open |
