# CineGraph

**A content-intelligence service for movie catalogues, built on MongoDB and Neo4j.**

Course project for *Large Scale and Multi-Structured Data Bases* (University of Pisa, MSc in Artificial Intelligence and Data Engineering, a.y. 2026/27).

![Java](https://img.shields.io/badge/Java%2021-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![React](https://img.shields.io/badge/React-20232A?style=for-the-badge&logo=react&logoColor=61DAFB)
![MongoDB](https://img.shields.io/badge/MongoDB-47A248?style=for-the-badge&logo=mongodb&logoColor=white)
![Neo4j](https://img.shields.io/badge/Neo4j-4581C3?style=for-the-badge&logo=neo4j&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white)

Viewers browse, rate and save movies. The content team that runs a streaming or film-distribution catalogue turns those ratings into decisions about what to **invest in, acquire, promote and cast**. CineGraph combines real audience data from MovieLens with cast, crew and market data from IMDb. MongoDB holds the catalogue and runs the analytics; Neo4j answers the questions that follow links between viewers, movies and people.

---

## Table of contents

1. [Goals and scope](#goals-and-scope)
2. [Architecture](#architecture)
3. [Technologies](#technologies)
4. [Components](#components)
5. [Data model](#data-model)
6. [Analytics](#analytics)
7. [Write flow](#write-flow)
8. [Design and consistency rules](#design-and-consistency-rules)
9. [Deployment](#deployment)
10. [Repository structure](#repository-structure)
11. [Getting started](#getting-started)
12. [Team](#team)

---

## Goals and scope

**Goal:** build a REST service and web app over a large, multi-source movie dataset where analytics are the main feature: genre demand, supply gaps, under-discovered titles, talent ranking, recommendations and casting suggestions.

**Actors:** Guest (browse) → User (ratings, watchlist, recommendations) → Analyst (insights, talent) → Admin (catalogue, roles, data operations). Each actor can do everything the previous one can.

**In scope**

- Open catalogue: search and filter movies, movie and person pages
- Accounts, ratings and a watchlist for registered users
- Recommendations by collaborative filtering (counting shared high ratings in the graph, no machine learning)
- Four MongoDB aggregations and three graph queries, each tied to a business decision
- A 3-member MongoDB replica set and a Neo4j instance, kept consistent with each other
- 30 REST endpoints, documented in Swagger

**Out of scope**

- Budgets, licence fees or revenue (insights measure engagement and quality, not financial return)
- Trained recommendation models
- Implemented sharding (it is argued in the documentation, not deployed)
- Movie artwork (the datasets have none; the UI uses typographic tiles)

Full product and database design: [`docs/PROJECT_CONTEXT.md`](docs/PROJECT_CONTEXT.md).

---

## Architecture

```mermaid
flowchart TB
    subgraph CLIENT["Browser"]
        FE["React frontend<br/>catalogue, movie and person pages,<br/>For you, insights, talent, admin"]
    end

    subgraph API["Spring Boot REST API (/api)"]
        direction TB
        C["Controllers<br/>validation, DTOs, Swagger"]
        S["Services<br/>business logic,<br/>MongoDB-first writes"]
        R["Repositories<br/>Mongo aggregations,<br/>Cypher queries"]
        J["Scheduled job<br/>replays pending_sync"]
        C --> S --> R
        J --> R
    end

    subgraph MONGO["MongoDB replica set rs0 (source of truth)"]
        M1[("mongo1<br/>primary")]
        M2[("mongo2<br/>secondary")]
        M3[("mongo3<br/>secondary")]
    end

    NEO[("Neo4j<br/>graph of users,<br/>movies and people")]

    FE <-->|"HTTP / JSON"| C
    R <-->|"catalogue, ratings, analytics A-D"| M1
    M1 -.->|"replication"| M2
    M1 -.->|"replication"| M3
    R <-->|"graph queries G1-G3, MERGE writes"| NEO
```

Every read uses one database and one collection or one Cypher pattern. Writes go to MongoDB first (together with a `pending_sync` event in the same transaction) and then to Neo4j; if the Neo4j write fails, the event stays and a scheduled job replays it.

---

## Technologies

**Frontend**

![React](https://img.shields.io/badge/React-20232A?style=for-the-badge&logo=react&logoColor=61DAFB)
![Vite](https://img.shields.io/badge/Vite-646CFF?style=for-the-badge&logo=vite&logoColor=white)
![React Router](https://img.shields.io/badge/React%20Router-CA4245?style=for-the-badge&logo=reactrouter&logoColor=white)
![JavaScript](https://img.shields.io/badge/JavaScript-F7DF1E?style=for-the-badge&logo=javascript&logoColor=black)

**Backend**

![Java](https://img.shields.io/badge/Java%2021-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot%204-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)
![Swagger](https://img.shields.io/badge/Swagger-85EA2D?style=for-the-badge&logo=swagger&logoColor=black)

**Databases**

![MongoDB](https://img.shields.io/badge/MongoDB%208-47A248?style=for-the-badge&logo=mongodb&logoColor=white)
![Neo4j](https://img.shields.io/badge/Neo4j%205-4581C3?style=for-the-badge&logo=neo4j&logoColor=white)

**Data and deployment**

![Python](https://img.shields.io/badge/Python-3776AB?style=for-the-badge&logo=python&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white)

| Layer | Technology | Why |
|---|---|---|
| Frontend | React + Vite, React Router | One page per screen; all calls go through `src/api/` with relative `/api` URLs |
| REST API | Java 21, Spring Boot 4.2.1, springdoc-openapi | Layered Controller → Service → Repository; Swagger UI for every endpoint |
| Document database | MongoDB 8, replica set `rs0` (3 members), Spring Data MongoDB | Source of truth; embedding avoids joins; aggregation pipelines for analytics |
| Graph database | Neo4j 5, Spring Data Neo4j | Multi-hop queries over viewers, movies and people |
| Data preparation | Python 3 | Links, cleans and samples MovieLens + IMDb, then loads both databases |
| Local infrastructure | Docker Compose | Same replica set and Neo4j on every laptop |
| Production | University of Pisa VMs, native installs | No Docker in production |

---

## Components

### Frontend (React)

- Catalogue with title search, genre/year filters and sorting
- Movie page: rating statistics, cast and directors, rate and watchlist, "viewers also liked"
- People search and person page
- For you: recommendations, watchlist and recent ratings
- My account and my ratings
- Analyst insights (demand trend, supply gap, under-discovered titles) and talent/casting pages
- Admin movie list, create/edit/delete forms and an operations page (health, IMDb refresh, roles)

UI mock-ups for every screen: [`frontend/design/mockups/`](frontend/design/mockups/) (start with `00_Screen_map.png`).

### REST API (Spring Boot)

- Controllers validate input, call one service method and return DTOs
- Services hold the business logic and are the only place that writes to both databases
- Repositories run the MongoDB aggregations and the Cypher queries
- A global handler returns every error as `{ "status": ..., "error": "..." }`
- A scheduled job replays failed Neo4j writes from `pending_sync`

### MongoDB (source of truth)

- `movies` with embedded movie roles (actors and directors, no cap) and rating statistics
- `ratings` with the movie's title and genres copied in, so analytics read one collection
- `people`, `users` and the `pending_sync` outbox
- Writes use `w: majority, j: true`; a rating, its movie's statistics and the `pending_sync` event are saved in one transaction

### Neo4j (derived graph)

- Nodes: `User`, `Movie`, `Person`
- Relationships: `RATED`, `WATCHLISTED`, `ACTED_IN`, `DIRECTED`
- Stores only IDs and display names; watchlists exist only in the graph

### Data pipeline

- MovieLens ml-32m (ratings, movies, links) and IMDb non-commercial datasets (titles, ratings, principals, names), about 1.6 GB of source files
- Links the two sources, cleans credits, imports 15,000 sampled MovieLens raters as normal (inactive) users with their ~2.4M ratings, and builds the documents and the graph
- The data itself is never committed: both licences forbid it

---

## Data model

| Entity | MongoDB | Neo4j |
|---|---|---|
| User (any role) | `users` (account, role) | `(:User {id})` |
| Movie | `movies` (+ movie roles, rating stats) | `(:Movie {id, title, year})` |
| Person | `people` (+ 5 known-for titles) | `(:Person {id, name, deathYear})` |
| Acted in / directed | `movies.movieRoles[]` | `[:ACTED_IN]` / `[:DIRECTED]` |
| Rating | `ratings` | `[:RATED {rating}]` |
| Watchlist | | `[:WATCHLISTED]` (Neo4j only, the owner) |
| Pending graph writes | `pending_sync` (outbox) | |

Collections, fields, indexes and the UML: [`docs/PROJECT_CONTEXT.md`](docs/PROJECT_CONTEXT.md).

---

## Write flow

Example: a user rates a movie (`PUT /api/users/me/ratings/{movieId}`).

```mermaid
sequenceDiagram
    autonumber
    participant B as Browser
    participant A as Spring Boot API
    participant M as MongoDB (rs0)
    participant N as Neo4j
    participant J as Scheduled job

    B->>A: Rate movie
    A->>M: Transaction: upsert rating + update ratingStats + insert pending_sync event (w: majority)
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

1. The API writes MongoDB first, because it is the source of truth.
2. The rating, the movie's statistics and a `pending_sync` event are saved in one transaction.
3. The API then applies the change to Neo4j and, if that succeeds, deletes the event.
4. If Neo4j fails, the event stays and the user still gets a success with a warning.
5. A scheduled job replays events by reading the current MongoDB state, so an old event never overwrites a newer rating.

---

## Design and consistency rules

- **No joins:** no `$lookup`, no `$graphLookup`, no application-side joins. Data read together is embedded or copied at write time.
- **One database per read:** each endpoint reads MongoDB or Neo4j, never both (the admin health check is the only exception).
- **MongoDB is authoritative:** Neo4j is derived from it, except watchlists, which live only in the graph.
- **Copies stay in step:** editing a person updates the movie roles embedded in movies; editing a movie updates the title and genres copied into its ratings and the titles in `people.knownFor`.
- **Writes are CP, reads lean AP:** majority writes with journaling; reads use `nearest` with read concern `local`, since insights are historical.
- **Graph outage:** if Neo4j is down, only the graph endpoints fail; catalogue and insights keep working.

---

## Deployment

| Environment | MongoDB | Neo4j | API and frontend |
|---|---|---|---|
| **Local** | 3 Docker containers (`mongo1..3`), replica set `rs0` | 1 Docker container | `./mvnw spring-boot:run` and the Vite dev server |
| **University VMs** | 1 native `mongod` per VM, replica set `rs0` across 3 VMs | Native, single instance on one VM | One JAR (React build included) run by systemd |

- Docker is used for local development only.
- Sharding is argued, not deployed: the planned data volume fits one node and every member holds a full copy.

---

## Repository structure

```
cinegraph/
├── backend/            # Spring Boot REST API (Maven)
│   └── src/main/java/it/unipi/lsmdb/cinegraph/
│       ├── controller/ service/ repository/{mongo,neo4j}/
│       ├── model/{mongo,neo4j}/ dto/ config/ scheduler/ exception/
├── frontend/           # React + Vite
│   ├── design/mockups/ # UI mock-ups (reference only)
│   └── src/{api,pages,components,context}/
├── databases/          # dataset preparation, import, indexes and constraints
├── deploy/
│   ├── local/          # Docker Compose: MongoDB replica set + Neo4j (development only)
│   └── vm/             # native install on the university VMs
├── docs/               # project context, presentation, diagrams, report
├── AGENTS.md           # rules for AI coding agents (CLAUDE.md imports it)
└── README.md
```

---

## Getting started

> **Status:** implementation branches contain the data pipeline, catalogue, analytics, graph features, account and admin workflows, and React interface. See [test plan](docs/TEST_PLAN.md) for verified and pending integration checks.

### Prerequisites

- Docker Desktop with Docker Compose
- JDK 21 or newer (the Maven wrapper `mvnw` is included)
- Node.js with npm

### Run locally

Run these from the repository root.

**1. Map the replica set hostnames (once)**

The MongoDB members advertise themselves as `mongo1`, `mongo2` and `mongo3`, so your machine must resolve them:

```bash
sudo sh -c 'echo "127.0.0.1 mongo1 mongo2 mongo3" >> /etc/hosts'    # Windows: edit C:\Windows\System32\drivers\etc\hosts
```

**2. Start MongoDB and Neo4j**

```bash
cd deploy/local
docker compose up -d
docker compose ps        # mongo-init should show "Exited (0)": replica set rs0 is ready
```

Details and checks: [`deploy/local/README.md`](deploy/local/README.md).

**3. Start the backend**

```bash
cd backend
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Or run `CinegraphApplication` from IntelliJ. The `dev` profile is the default.

**4. Start the frontend**

```bash
cd frontend
npm install
npm run dev
```

Open <http://localhost:5173>. The page should show **"CineGraph backend: ok"**. Vite forwards `/api` to the backend on port 8080.

| URL | What |
|---|---|
| <http://localhost:5173> | Frontend (Vite dev server) |
| <http://localhost:8080/api/health> | Backend health check |
| <http://localhost:8080/swagger-ui.html> | Swagger UI |
| <http://localhost:7474> | Neo4j browser (user `neo4j`, password `devpassword`) |

### Configuration

Copy `.env.example` to `.env` for your own values; never commit `.env`. Spring Boot reads these as environment variables (in IntelliJ: Run configuration, Environment variables).

| Variable | Required | Default | Purpose |
|---|---|---|---|
| `NEO4J_PASSWORD` | no (dev), yes (prod) | `devpassword` | Neo4j password |
| `MONGO_USER` | prod only | | MongoDB user on the VMs |
| `MONGO_PASSWORD` | prod only | | MongoDB password on the VMs |

### Troubleshooting

| Symptom | Likely cause |
|---|---|
| Backend cannot reach MongoDB (`UnknownHostException: mongo1`) | The hosts file entry from step 1 is missing |
| `docker compose up` fails with "port is already allocated" | Another MongoDB or Neo4j (for example a Homebrew install) is using 27017-27019, 7474 or 7687; stop it first |
| Neo4j rejects the password | The volume was created with another password: `docker compose down -v` and start again (this wipes local data) |
| The page shows an error instead of "ok" | The backend is not running on port 8080 |
| IntelliJ: "Could not find or load main class" | An old run configuration; run `CinegraphApplication` instead |

---

## Team

| Member | GitHub |
|---|---|
| **Muhammad Abuzar Thanvi** | [@abuzarthanvi25](https://github.com/abuzarthanvi25) |
| **Muhammad Haroon Shahzad** | [@HaroonMalik771](https://github.com/HaroonMalik771) |
| **Mohamed Ouballouk** | [@Mohamedoub-debruyne](https://github.com/Mohamedoub-debruyne) |

---

## Course

*Large Scale and Multi-Structured Data Bases*, MSc in Artificial Intelligence and Data Engineering, University of Pisa. Instructors: Pietro Ducange and Federico Frati.

Data: [MovieLens](https://grouplens.org/datasets/movielens/) (F. M. Harper and J. A. Konstan, 2015) and [IMDb non-commercial datasets](https://developer.imdb.com/non-commercial-datasets/), used under their research and non-commercial licences.

## Setup and review

- [Data preparation](databases/dataset/README.md) and [isolated loading](databases/import/README.md)
- [Query catalogue](docs/queries.md), [runtime consistency](docs/runtime-consistency.md)
- [Testing and evidence](docs/TEST_PLAN.md), [native VM deployment](deploy/vm/README.md)

After a validated load, point `MONGO_URI` at its staging database, and `NEO4J_URI` at its
corresponding graph. Set `ADMIN_USERNAME` and `ADMIN_PASSWORD` for one-time bootstrap,
and a random `JWT_SECRET`. Start the application in the dev profile; frontend development
uses the Vite proxy. Do not re-run the offline import after enabling runtime mutations.
