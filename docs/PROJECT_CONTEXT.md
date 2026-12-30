# CineGraph: project context

What is being built and why. Read this before designing or implementing any feature.
Sources: the pitch deck (`docs/LSMDB-Cinegraph-presentation.pdf`), the scoped plan v2, the team's design notes and the professor's feedback (state of 24 Dec 2026). Where the deck and this file differ, this file wins.
How the code is organised lives in [`AGENTS.md`](../AGENTS.md); this file covers the product, the data and the database design.

> Mock-up figures (titles, names, counts) are illustrative. Data figures marked "plan" are estimates until the real load.

---

## 1. The product

**CineGraph is a content-intelligence service for the team that runs a streaming or film-distribution catalogue.** Viewers browse, rate and save movies. The content team turns those ratings into decisions about what to **invest in, acquire, promote and cast**.

- **Open catalogue:** anyone can search and filter movies and open a movie to see its cast, ratings and what its viewers also liked.
- **Personal recommendations:** registered users rate movies, keep a watchlist and get suggestions. **No AI**: collaborative filtering by counting shared high ratings in a graph query. Nothing is trained.
- **Genre insights:** analysts see which genres grow or decline and which have strong demand but too few titles.
- **Talent and casting:** analysts rank actors and directors by the audience their films draw, and get casting suggestions close to a director's regular cast.

**Team:** Mohamed Ouballouk, Muhammad Haroon Shahzad, Muhammad Abuzar Thanvi (MSc AI and Data Engineering, University of Pisa).
**Course:** Large Scale and Multi-Structured Data Bases (LSMSDB), 2026-27; instructors Pietro Ducange and Federico Frati.
**Scope (plan):** 4 actors, 13 features, 30 endpoints, 5 views, 4 Mongo aggregations, 3 graph queries, 7 benchmarked Mongo indexes.

### Hard project rules (the project is rejected if broken)
1. **NoSQL / OLAP-centred:** few collections, no relational feel.
2. **No joins:** no `$lookup`, no `$graphLookup`, no application-side joins (the server never merges two collections or two databases in one response). Embedding and copying data at write time are the accepted price. Every read touches **one collection or one Cypher pattern**; pages are composed by the client from separate calls.
3. **Avoid cross-database queries:** don't build a response from both MongoDB and Neo4j unless absolutely necessary (performance). Each endpoint reads one database; only writes, the sync job and the admin health check touch both.

### Design principle (professor's feedback)
**Design around the requirements, not around the dataset.** We don't have to use everything the dataset contains; the ETL moulds the data to fit the model. Every class, attribute and limit must be justified by a feature. If no feature needs it, remove it.

| Feedback | Decision |
|---|---|
| What is the difference between a historical viewer and a user? | None in the domain. There is one `User`; the ETL imports MovieLens raters as users. |
| Why at most 14 roles per movie? | No requirement asked for it. The cap is removed. |
| Don't use every field of the dataset | Removed: tags, `billingOrder`, `characterName`, `actedCount`, `directedCount`, `source`. |

---

## 2. Actors and features

Each actor has everything the previous one has (role hierarchy ADMIN > ANALYST > USER > Guest).

| Actor | How they get the role | Can do |
|---|---|---|
| Guest | No login | Browse/search movies and people; "viewers also liked" |
| User | Registers (role USER, JWT). Users imported by the ETL have the same role, but their accounts are inactive | + account, watchlist, ratings, recommendations |
| Analyst | A User promoted by an Admin (endpoint 28) | + Insights and Talent |
| Admin | Seeded account | + catalogue maintenance, roles, IMDb refresh, health |

Everyone logs in on the same page; there is no separate analyst/admin registration.

| ID | Feature | Actor | DB |
|---|---|---|---|
| F1 | Browse catalogue: search/filter movies, movie page (cast and directors, rating stats), person page | Guest | Mongo |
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

Real data from two providers (variety: CSV + gzipped TSV, different grains). About 1.6 GB of source files, about 0.75 GB loaded (old plan; **re-estimate**, see §11). **Not pre-aggregated:** apart from IMDb's own rating and vote count, every file is one row per event or record; all statistics are computed by us. **Licences forbid committing the data files to the repo.**

**MovieLens ml-32m (CSV):** 32,000,204 ratings, 87,585 movies, 200,948 users, 1995-2023; half-star scale 0.5-5.0; epoch-second timestamps.

| File | Columns | Used for |
|---|---|---|
| ratings.csv | userId, movieId, rating, timestamp | users, ratings, rating stats, graph edges |
| movies.csv | movieId, title, genres (`\|`-separated) | movies |
| links.csv | movieId, imdbId, tmdbId | key to IMDb (`tt` + imdbId zero-padded to 7 digits = `tconst`) |

`tags.csv` is not used: no requirement needs tags.

**IMDb non-commercial (gzipped TSV, `\N` = null, refreshed daily):**

| File | Used for |
|---|---|
| title.basics | release year (`startYear`, fallback: year in MovieLens title), runtime |
| title.ratings | imdbRating, imdbVotes (market awareness, query C) |
| title.principals | movie roles: actor/actress → ACTOR, director → DIRECTOR (`roleType`); **all listed actors and directors, no cap**; `ordering` only sorts the array |
| name.basics | person name, birth/death year |

**ETL (once, in `databases/`):**
1. Link the keys and load movies with their IMDb fields. MovieLens "(no genres listed)" becomes an empty `genres` array.
2. Sample **15,000 MovieLens raters** (fixed seed) and import each one as a normal `User`: role USER, generated username, `registrationDate` = date of their first rating, ID in the same format as every other user. IDs are generated deterministically so a re-run gives the same ones.
3. Load all their ratings (~2.4M), copying title and genres into each rating and accumulating `ratingStats`.
4. Load movie roles (one entry per person, movie and role type) and people, with `knownFor` = 5 most-voted credited movies.
5. Load the graph: **all** users, movies, people and relationships.

**Imported accounts:** MovieLens raters are anonymous, so usernames are generated (`viewer_<uuid>`). Imported users get an unusable `passwordHash` (`"!"`) and can't log in, as in a real migration before account activation. Only 3-5 demo accounts have a real password. Account activation is out of scope.

Batches: `insertMany`/`bulkWrite` and Cypher `UNWIND` + `MERGE`. Parse IMDb TSV by splitting on tabs (no CSV quoting).

**Velocity:** IMDb ratings/votes reloaded by the Admin (endpoint 29); users change ratings and watchlists live. MovieLens is a fixed snapshot.

---

## 4. Domain model (final UML)

```plantuml
@startuml
hide circle
hide methods

class User {
  userId: String
  username: String
  passwordHash: String
  registrationDate: Date
  role: UserRole
}
class Rating {
  rating: Double
  ratedAt: DateTime
}
class Movie {
  movieId: Int
  title: String
  releaseYear: Int
  runtimeMinutes: Int [0..1]
  genres: String [0..*]
  imdbRating: Double [0..1]
  imdbVotes: Int [0..1]
  ratingCount: Int
  avgRating: Double [0..1]
}
class Person {
  personId: String
  name: String
  birthYear: Int [0..1]
  deathYear: Int [0..1]
}
enum UserRole {
  USER
  ANALYST
  ADMIN
}

User "1" -- "0..*" Rating : rates
Rating "0..*" -- "1" Movie : about
User "0..*" -- "0..*" Movie : watchlists
Person "0..*" -- "0..*" Movie : actedIn
Person "0..*" -- "0..*" Movie : directed
note right of Rating : {at most one Rating\nper User and Movie}
@enduml
```

- **One `User`:** imported raters and new registrations are the same entity. There are no role subclasses.
- **`Rating` is a class** because the link between User and Movie has its own data (score and date).
- **`actedIn` and `directed` are associations** because the link has no data of its own. Many-to-many is normal in a domain model.
- The UML describes the domain, not storage, so it names no database and no storage limit.

**Why each class exists**

| Class | Features |
|---|---|
| User | F3-F6, F13 |
| Rating | F2, F5-F10 |
| Movie | F1, F2, F4-F12 |
| Person | F1, F10-F12 |

**UML → storage names**

| UML | MongoDB | Neo4j |
|---|---|---|
| `User` | `users` | `:User` |
| `Rating` | `ratings` | `[:RATED {rating}]` |
| `actedIn`, `directed` | `movies.movieRoles[]` with `roleType` | `[:ACTED_IN]`, `[:DIRECTED]` |
| `watchlists` | not stored | `[:WATCHLISTED]` |
| `ratingCount`, `avgRating` | `movies.ratingStats.count`, `.avg` | not stored |

**Storage only (not in the UML):** `movies.imdbId` (IMDb refresh), `ratingStats.sum` (weighted averages), `people.knownFor[]` (precomputed for the person page), copies in `ratings`, `pending_sync`.

---

## 5. MongoDB design (source of truth, except watchlists)

### Collections (4 + 1 technical)

| Collection | Fields |
|---|---|
| `movies` | `_id` (movieId), imdbId, title, releaseYear, runtimeMinutes, genres[], imdbRating, imdbVotes, `ratingStats {count, sum, avg}`, `movieRoles[] {personId, name, roleType}` |
| `ratings` | `_id` (`"<userId>:<movieId>"`), userId, movieId, rating, ratedAt, **title, genres[]** (copied) |
| `people` | `_id` (personId = `nconst`), name, birthYear, deathYear, `knownFor[] {movieId, title}` |
| `users` | `_id` (userId), username (unique), passwordHash (bcrypt, or `"!"` for inactive imported accounts), role (USER/ANALYST/ADMIN), registrationDate |
| `pending_sync` | `_id`, operation, payload (keys only), createdAt, attempts (Neo4j changes still to apply) |

`ratings.userId` always equals a `users._id`. The rating `_id` enforces one rating per user and movie.

### Embedding and how copies stay in sync

| Embedded | Inside | Size | Kept in sync by |
|---|---|---|---|
| movieRoles[] | movies | no cap; naturally small (measured on full data: max 14 roles, avg 10.4, largest movie document 1.5 KB) | person edit (27): `updateMany` on `movies.movieRoles` |
| ratingStats | movies | 1 | every rating change (10, 15, 16, 26), in the **same transaction** as the rating |
| title, genres[] | ratings | 2 fields | movie edit (24): `updateMany` on `ratings` |
| knownFor[] | people | ≤ 5 (feature: "five best-known movies") | movie edit (24): update title; movie delete (25): `$pull`. The choice of the 5 movies is a snapshot from the ETL |

**Why roles are embedded and ratings are not:** a cast is naturally small, barely changes after release and is read with the movie. Ratings keep growing for as long as the application runs.

`movieRoles[]` is stored in display order. The movie page shows the first 10 actors with a "show all" button (display choice, not a data limit). Catalogue lists exclude `movieRoles` with a projection.

```js
// Movie title edited (24)
db.people.updateMany(
  { "knownFor.movieId": movieId },
  { $set: { "knownFor.$[k].title": newTitle } },
  { arrayFilters: [{ "k.movieId": movieId }] }
)
// Movie deleted (25)
db.people.updateMany(
  { "knownFor.movieId": movieId },
  { $pull: { knownFor: { movieId: movieId } } }
)
```

### Aggregations

| ID | Requirement | Collection | Pipeline (plan) | Decision |
|---|---|---|---|---|
| A | Demand per genre over time: per genre and year, #ratings, avg, growth vs previous year | ratings | `$match` genres, ratedAt → `$unwind` genres → `$match` → `$group {genre, year}` → `$setWindowFields` (previous year) → `$addFields` growth | Where to invest |
| B | Under-supplied genres: titles, ratings, ratings per title, weighted avg, for a release period | movies | `$match` years → `$unwind` genres → `$group` (sum count, sum sum) → `$addFields` perTitle, avg → `$match` minTitles → `$sort` | Acquisition priorities |
| C | Under-discovered titles: well above genre average, few IMDb votes | movies | `$match` genre, count ≥ min → `$unwind` → `$match` → `$setWindowFields` genre avg → `$match` votes ≤ max → `$addFields` lift → `$sort` → `$limit` | What to promote/acquire |
| D | Rank actors/directors by ratings drawn and weighted avg, by genre, year, min films | movies | `$match` → `$unwind` movieRoles → `$match` roleType → `$group` personId → `$match` minFilms → `$addFields` avg → `$sort` → `$limit` | Talent-led acquisition |

Weighted average = Σ rating sums ÷ Σ rating counts. Implement with `MongoTemplate` + `Aggregation` API (`SetWindowFieldsOperation` for A and C).

**Query A, previous year:** MovieLens ends in 2023 and app ratings start in 2026, so the previous row is not always the previous year. Use a window on the year value (`range: [-1, -1]`), not on the row position, and return no growth when that year is missing. Also read the year before `from`, so the first year shown has a growth value.

### Indexes (1-7 validated: `hint({$natural:1})` vs index, `explain("executionStats")`, 1 warm-up + 7 runs, median and p95)

| # | Index | Supports |
|---|---|---|
| 1 | ratings `{genres, ratedAt}` | A |
| 2 | ratings `{userId, ratedAt}` | my ratings (14), account delete (10) |
| 3 | ratings `{movieId}` | movie edit/delete sync (24, 25) |
| 4 | movies `{genres, releaseYear}` | B, C, D, catalogue filters (1) |
| 5 | movies `{movieRoles.personId}` | person edit sync (27) |
| 6 | movies `{title: "text"}` | title search (1) |
| 7 | people `{name: "text"}` | name search (4) |
| + | users `{username}` unique | login, register |
| + | movies `{imdbId}` unique | IMDb refresh (29); check for duplicate IDs during the load |

Optional: people `{knownFor.movieId}`, only if the sync in 24/25 is too slow.

---

## 6. Neo4j design (derived from MongoDB, owner of watchlists)

**Nodes:** `User {id}` (all users, any role), `Movie {id, title, year}`, `Person {id, name, deathYear}`. Unique constraint on `id` per label. Names and titles live on the nodes so graph answers need no MongoDB lookup; `deathYear` is there so G3 can exclude people who have died.

**Relationships:** `(User)-[:RATED {rating}]->(Movie)`, `(User)-[:WATCHLISTED]->(Movie)`, `(Person)-[:ACTED_IN]->(Movie)`, `(Person)-[:DIRECTED]->(Movie)` (one edge per entry in `movieRoles[]`, type from `roleType`).

**Watchlists exist only in Neo4j**, which is their owner: they can't be rebuilt from MongoDB, so Neo4j must be backed up. Not in the graph: rating stats, knownFor, ratedAt, usernames, birth years, IMDb fields.

| Query | Endpoint | Path | Result |
|---|---|---|---|
| G1 Viewers also liked | `GET /api/movies/{id}/also-liked` | Movie ← RATED(4+) – User – RATED(4+) → Movie | Movies the same users rated 4+, ranked by shared users (sample of 500 raters) |
| G2 Recommendations | `GET /api/users/me/recommendations` | User – WATCHLISTED or RATED(4+) → Movie ← RATED(4+) – other User – RATED(4+) → Movie | Unseen movies liked by the 50 most similar users (from 20 seed movies), ranked by user count; excludes already rated/saved |
| G3 Casting suggestions | `GET /api/insights/casting/{directorId}` | Person – DIRECTED → Movie ← ACTED_IN – Person – ACTED_IN → Movie ← ACTED_IN – Person | Living actors who worked with the director's regular cast but never with the director, ranked by shared co-stars |

```cypher
// G1: follow at most 500 of the movie's 4+ raters
MATCH (m:Movie {id:$id})<-[r1:RATED]-(v:User)
WHERE r1.rating >= 4
WITH m, v ORDER BY r1.rating DESC, v.id LIMIT 500
MATCH (v)-[r2:RATED]->(o:Movie)
WHERE r2.rating >= 4 AND o <> m
RETURN o.id AS id, o.title AS title, o.year AS year, count(v) AS score
ORDER BY score DESC, id LIMIT $limit

// G2: 20 seed movies -> 50 most similar users -> their unseen 4+ movies
MATCH (u:User {id:$userId})-[s:RATED|WATCHLISTED]->(seed:Movie)
WHERE type(s) = "WATCHLISTED" OR s.rating >= 4
WITH u, seed, max(coalesce(s.rating, 5.0)) AS weight
ORDER BY weight DESC, seed.id LIMIT 20
MATCH (seed)<-[r1:RATED]-(v:User)
WHERE v <> u AND r1.rating >= 4
WITH u, v, count(*) AS overlap
ORDER BY overlap DESC, v.id LIMIT 50
MATCH (v)-[r2:RATED]->(c:Movie)
WHERE r2.rating >= 4
WITH u, c, count(v) AS score
WHERE NOT EXISTS { MATCH (u)-[:RATED|WATCHLISTED]->(c) }
RETURN c.id AS id, c.title AS title, c.year AS year, score
ORDER BY score DESC, id LIMIT $limit

// G3: "regular" = acted in at least 2 of the director's films
MATCH (d:Person {id:$directorId})-[:DIRECTED]->(m:Movie)<-[:ACTED_IN]-(a:Person)
WHERE a <> d
WITH d, a, count(DISTINCT m) AS films
WITH d, collect(a) AS worked, collect(CASE WHEN films >= 2 THEN a END) AS regulars
UNWIND regulars AS r
MATCH (r)-[:ACTED_IN]->(:Movie)<-[:ACTED_IN]-(cand:Person)
WHERE cand <> d AND NOT cand IN worked AND cand.deathYear IS NULL
WITH cand, count(DISTINCT r) AS sharedCollaborators WHERE sharedCollaborators >= $minShared
RETURN cand.id AS id, cand.name AS name, sharedCollaborators
ORDER BY sharedCollaborators DESC LIMIT $limit
```

Without the bounds, G1 took 1.3 s and G2 up to 110 s on the full graph; with them both run in about 0.1 s (measurements in `docs/queries.md`). G2 cold start (no ratings of 4+, empty watchlist): the client falls back to the catalogue sorted by most rated (endpoint 1). G3 fans out widely, and more so without the role cap, so always apply `minShared` and `limit`. Use `Neo4jClient` for these queries; they return small DTOs.

**Known limitation of G3:** IMDb's file lists only the principal cast and crew, so "never worked with the director" means "not according to the principal credits".

---

## 7. REST API (30 endpoints)

| # | Endpoint | Notes | F | Access |
|---|---|---|---|---|
| 1 | GET /api/movies | q, genre, yearFrom, yearTo, minRatings, sort, page | F1 | Public |
| 2 | GET /api/movies/{id} | | F1 | Public |
| 3 | GET /api/movies/{id}/also-liked | limit | F2 | Public |
| 4 | GET /api/people | q, page | F1 | Public |
| 5 | GET /api/people/{id} | includes knownFor | F1 | Public |
| 6 | POST /api/auth/register | username, password; also creates the User node | F3 | Public |
| 7 | POST /api/auth/login | returns JWT; inactive accounts get the same 401 as a wrong password | F3 | Public |
| 8 | GET /api/users/me | | F3 | User |
| 9 | PUT /api/users/me | MongoDB only | F3 | User |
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
| 25 | DELETE /api/admin/movies/{id} | also its ratings, knownFor entries and graph node | F12 | Admin |
| 26 | DELETE /api/admin/ratings/{id} | moderation | F12 | Admin |
| 27 | PUT /api/admin/people/{id} | | F12 | Admin |
| 28 | PUT /api/admin/users/{id}/role | USER \| ANALYST | F13 | Admin |
| 29 | POST /api/admin/ingestions | newer title.ratings file on the server | F13 | Admin |
| 30 | GET /api/admin/health | replica set, Neo4j, pending sync | F13 | Admin |

Mongo reads: 1-2, 4-5, 8, 14, 18-21. Neo4j reads: 3, 11, 17, 22. Only the health check contacts both.

---

## 8. Consistency, deployment, CAP

- **Architecture (final, as implemented):** Java 21 + Spring Boot 4.2.1 REST API (Swagger via springdoc), React + Vite frontend, MongoDB 8.0 replica set `rs0` (3 members), Neo4j 5 single instance. Details in AGENTS.md §2-3.
- **Write path:**
  1. One MongoDB transaction (`w: majority, j: true`, needs `MongoTransactionManager`) saves the change, updates `ratingStats` for ratings **and inserts the `pending_sync` event**.
  2. Apply the change in Neo4j.
  3. If Neo4j succeeds, delete the event. If it fails, keep the event and return success with a warning.
- **Replay:** a `@Scheduled` job reads the pending events, reads the **current** MongoDB state for each key from the primary, and makes Neo4j match it (`MERGE` if it exists, `DELETE` if not). An old event can therefore never overwrite a newer rating. `/api/admin/health` shows the backlog.
- **Concurrent ratings:** ratings of the same movie update the same `ratingStats`, so the transaction must retry on write conflicts.
- **Watchlist writes** go only to Neo4j. If Neo4j is down they fail with an error; they are not queued.

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant A as Spring Boot API
    participant M as MongoDB (rs0)
    participant N as Neo4j
    participant J as Scheduled job
    B->>A: Rate movie
    A->>M: Transaction: upsert rating + update ratingStats + insert pending_sync event
    M-->>A: Commit
    A->>N: MERGE (User)-[:RATED]->(Movie)
    alt Neo4j write succeeds
        A->>M: Delete pending_sync event
        A-->>B: Saved
    else Neo4j write fails
        A-->>B: Saved, graph update pending
    end
    loop On schedule, for each pending event
        J->>M: Read event and current state
        J->>N: Apply current state (MERGE or DELETE)
        J->>M: Delete event
    end
```

- **Cascades:**
  - Movie delete → its ratings (index 3) + `$pull` from `people.knownFor` + `DETACH DELETE` node.
  - Account delete → its ratings (adjust `ratingStats`) + `DETACH DELETE` node.
  - Person edit → the `people` document + `updateMany` on `movies.movieRoles` names + node name/deathYear.
  - Movie edit → `updateMany` on `ratings` copies and `people.knownFor` titles + node title/year + `ACTED_IN`/`DIRECTED` edges if the cast changed.
- **Reads:** catalogue and analytics use `nearest`; authentication, account data, rating mutations and sync replay use `primary`. Public/analytic reads may lag. Writes behave CP, reads lean AP. If Neo4j is down, graph endpoints fail but Mongo insights keep working.
- **Deployment:** Docker locally (`deploy/local/`); 3 Virtual Lab VMs, one `mongod` each in replica set `rs0`, Neo4j single instance, API on one VM.
- **Sharding (argued only):** the planned volume fits one node. With more nodes: shard ratings on hashed `movieId`, movies on hashed `_id`.

---

## 9. UI (mock-ups in `frontend/design/mockups/`)

Theme: navy `#141733` + gold `#F2B33D` on warm off-white. Posters are typographic tiles (initials) because the datasets have no artwork. Top nav: For you · Catalogue · People (+ Insights · Talent for analysts), title search, user menu showing the role.

| File | Screen | Actor | Endpoints |
|---|---|---|---|
| 00 | Screen map (actors × screens × databases) | | |
| 01, 02 | Log in, Create account | Guest | 6, 7 |
| 03 | Catalogue: search, filters, guest banner | Guest | 1 |
| 04 | Movie page: stats, cast (first 10 + "show all"), rate, watchlist, viewers also liked (Guest read-only) | User | 2, 3, 12, 13, 15, 16 |
| 05 | People search + person page | Guest | 4, 5 |
| 06 | For you: recommendations, watchlist, recent ratings | User | 11, 13, 14, 17 |
| 07 | My account and my ratings | User | 8-10, 14-16 |
| 08 | Insights: demand trend (A), supply gap (B), under-discovered (C), 4 tiles | Analyst | 18-20 |
| 09 | Talent (D) and casting suggestions (G3) with path explainer | Analyst | 4, 21, 22 |
| 10-13 | Admin movies: list, new, edit, delete confirm | Admin | 1, 2, 4, 23-25 |
| 14 | Admin operations: health, IMDb refresh, roles, rating removal | Admin | 26, 28-30 |

**Mock-ups to update:** remove tags, character names, billing order and acted/directed counts wherever they appear.

Not drawn: person edit form (27), which reuses the movie form layout. Role change and rating removal take typed IDs (no endpoint lists users or a movie's ratings).

---

## 10. Testing (plan)

| Group | Evidence |
|---|---|
| All 30 endpoints, role checks (401/403), input errors | JUnit 5 + MockMvc, Postman collection |
| ETL rules (keys, raters imported as users, no role cap, one role entry per person/movie/type, dropped persons, idempotent re-ingestion) | JUnit |
| A-D and G1-G3 on small fixtures with known answers, including: a year gap in A; a deceased actor and a one-time co-star in G3 | JUnit + Testcontainers |
| Index experiment | docs/keys examined, median, p95 per index |
| Replication/CAP | stop the primary (election, failed writes), stale reads from a secondary |
| Cross-DB consistency | stop Neo4j, rate a movie twice, restart, replay, check that the latest rating wins; compare **all** ratings in both databases |

---

## 11. Open points

| Topic | Status |
|---|---|
| Security | JWT + `spring-boot-starter-security` with role hierarchy is planned but **not yet added** to the backend |
| Data volume | Re-estimate after the changes: no tags, no role cap, all 15,000 users and their ratings in Neo4j |
| G1-G3 performance | Measure again with the larger graph |
| Own rating on the movie page | No endpoint returns the user's rating of one movie, so screen 04 can't show it directly |
| Reading your own writes | With `nearest`, a user may not see a rating they just saved. Decision D-1: use the primary for login and `/api/users/me/*` |
| Movie search by actor | The deck promises it, endpoint 1 doesn't support it. Proposal: add a `personId` filter (index 5 covers it) |

### Closed
| Topic | Resolution |
|---|---|
| `HistoricalViewer` and `source` | Removed; one `User` |
| Array caps | `movieRoles` has no cap; `knownFor` stays at 5 because it is a feature |
| One rating per user and movie | Kept; in the UML and enforced by the rating `_id` |
| Tags | Removed; no requirement needs them |
| Registration (6) | Writes to both databases: creates the `User` node (G2 needs it) |
| Role change (28), IMDb refresh (29) | MongoDB only (the graph stores no role or IMDb fields) |
| Mock-up 02 text | "Your ratings improve recommendations for everyone" is now true, because G1 and G2 use all users |
| Imported raters | Normal `User` documents with inactive accounts. Rejected: a `raterType` field (no feature needs it), ratings without a user (breaks G1 and G2) |