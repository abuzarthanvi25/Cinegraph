# AGENTS.md: Project context for AI coding agents

> Single source of truth for Claude Code, Codex and Antigravity.
> `CLAUDE.md` only imports this file. Edit THIS file; never duplicate its content elsewhere.
> Keep it under ~20 KB (Antigravity truncates rule files over 24,000 bytes).
> Last updated: 2026-12-25

---

## 1. Project at a glance

- **Course:** Large Scale and Multi-Structured Data Bases (LSMSDB), 2026-27, MSc Artificial Intelligence and Data Engineering, University of Pisa. Instructors: Pietro Ducange, Federico Frati.
- **App name:** CineGraph
- **One-line description:** content-intelligence service for a streaming/film catalogue team: viewers browse, rate and save movies; analysts turn the ratings into invest/acquire/promote/cast decisions. Data: MovieLens ml-32m + IMDb.
- **Product context:** read [`docs/PROJECT_CONTEXT.md`](docs/PROJECT_CONTEXT.md) before designing or implementing a feature. UI mock-ups: `frontend/design/mockups/`.
- **What is graded:** the database work: MongoDB document design, Neo4j graph design, analytics queries (Mongo aggregations, Cypher), replica set deployment, and consistency between the two databases. The UI exists to exercise these features; it is not the focus.
- **Team:** new to Java, experienced with React. See §10 for how this affects code style.

### Hard rules (the project is rejected if broken)

1. **NoSQL-focused and OLAP-centred.** No relational feel: keep collections and relationships few.
2. **No joins.** No `$lookup`, no `$graphLookup`, no application-side joins. Embed instead, and copy data at write time (the accepted price of embedding). Every read uses one collection or one Cypher pattern.
3. **Avoid cross-database queries.** Don't build a response by querying both MongoDB and Neo4j unless absolutely necessary; it hurts performance. Each endpoint reads one database (writes still go to both, see §5).

Check every new query, endpoint and schema change against these rules; if a request breaks one, say so (§10).

---

## 2. Tech stack

| Layer           | Technology                                                         |
|-----------------|--------------------------------------------------------------------|
| Backend         | Java 21, Spring Boot 4.2.1, Maven (use the wrapper `./mvnw`)          |
| Document DB     | MongoDB, 3-node replica set `rs0`, via Spring Data MongoDB          |
| Graph DB        | Neo4j 5, via Spring Data Neo4j                                      |
| Frontend        | React + Vite, React Router (`react-router-dom`)                     |
| API docs        | springdoc-openapi 3.2.1 (Swagger UI)                                      |
| API authorization | Spring Security, BCrypt, signed JWT |
| Boilerplate     | Lombok                                                              |
| Data prep       | Python 3 (`databases/dataset/requirements.txt`)                     |
| Local infra     | Docker Compose (development only)                                   |
| Production      | University of Pisa VMs, native installs, **no Docker**              |

---

## 3. Environments (hard rules)

|                  | `dev` (laptops)                         | `prod` (university VMs)                          |
|------------------|-----------------------------------------|--------------------------------------------------|
| MongoDB          | 3 containers (`mongo1..3`), Docker      | 1 native `mongod` per VM, replica set `rs0`      |
| Neo4j            | 1 container, Docker                     | Native install on one VM                         |
| Backend          | `./mvnw spring-boot:run`, profile `dev` | `java -jar` via systemd, profile `prod`          |
| Frontend         | Vite dev server, proxies `/api` → 8080  | Built and served from Spring Boot `static/`      |
| Config file      | `application-dev.yml`                   | `application-prod.yml`                           |

Rules:
- Docker lives ONLY in `deploy/local/`. Never add Dockerfiles, compose files or container steps to `deploy/vm/`, `backend/` or `frontend/`.
- Java code must not depend on the environment. Only the profile YAML files differ.
- When adding a config property, add it to `application.yml` (shared) or to BOTH profile files.

---

## 4. Directory map

```
cinegraph/
├── AGENTS.md                         # this file (source of truth for agents)
├── CLAUDE.md                         # imports AGENTS.md, nothing else
├── README.md                         # human quick start
├── .env.example                      # template for secrets; real .env is gitignored
├── .gitignore
│
├── backend/                          # Spring Boot app (Maven)
│   ├── pom.xml
│   └── src/main/
│       ├── java/it/unipi/lsmdb/cinegraph/
│       │   ├── controller/           # REST endpoints only, no logic
│       │   ├── service/              # business logic + Mongo/Neo4j consistency
│       │   ├── repository/
│       │   │   ├── mongo/            # Spring Data Mongo repos + aggregations
│       │   │   └── neo4j/            # Spring Data Neo4j repos + Cypher
│       │   ├── model/
│       │   │   ├── mongo/            # @Document classes
│       │   │   └── neo4j/            # @Node classes
│       │   ├── dto/                  # API request/response objects
│       │   ├── config/               # DB config, CORS (dev only), Swagger
│       │   ├── scheduler/            # @Scheduled jobs (stats, repairs)
│       │   └── exception/            # custom exceptions + global handler
│       └── resources/
│           ├── application.yml       # shared settings
│           ├── application-dev.yml   # Docker containers on localhost
│           ├── application-prod.yml  # VM IPs, replica set URI, write concern
│           └── static/               # BUILD OUTPUT of frontend; do not edit
│
├── frontend/                         # React (Vite)
│   ├── package.json
│   ├── vite.config.js                # dev proxy /api → http://localhost:8080
│   ├── design/mockups/               # UI mock-ups (PNG); reference only, not bundled
│   └── src/
│       ├── api/                      # ALL backend calls, one file per resource
│       ├── components/               # reusable UI pieces
│       ├── pages/                    # one file per route
│       └── context/                  # auth / current-user state
│
├── databases/
│   ├── dataset/                      # Python scraping + cleaning
│   ├── import/                       # load cleaned data into Mongo and Neo4j
│   └── scripts/                      # indexes, constraints, sample queries
│
├── deploy/
│   ├── local/                        # DOCKER, development only
│   │   ├── docker-compose.yml        # mongo1, mongo2, mongo3, neo4j
│   │   ├── mongo-init/init-replica.js
│   │   └── README.md
│   └── vm/                           # NATIVE install on university VMs, no Docker
│       ├── 01-install-mongodb.sh
│       ├── 02-mongod.conf
│       ├── 03-init-replica.js
│       ├── 04-install-neo4j.sh
│       ├── 05-load-data.sh
│       ├── cinegraph.service         # systemd unit
│       ├── build-and-deploy.sh       # React build → static/ → JAR → scp to VM
│       └── README.md                 # which VM runs what
│
└── docs/
    ├── PROJECT_CONTEXT.md            # what is built: features, data, DB design, API, UI
    ├── LSMDB-Cinegraph-presentation.pdf  # approved pitch deck
    ├── documentation.pdf             # final report (graded)
    ├── diagrams/                     # UML use case, class, architecture
    └── queries.md                    # every analytics query + explanation
```

---

## 5. Backend architecture rules

**Request flow:** `Controller → Service → Repository → Database`. Never skip a layer.

- **Controllers:** validate input, call ONE service method, return a DTO. No database access, no business logic.
- **Services:** all business logic. The only place that coordinates MongoDB and Neo4j.
- **Repositories:** data access only. Simple CRUD via Spring Data interfaces; complex queries via `@Aggregation` / custom implementations (Mongo) or `@Query` (Neo4j).
- **Models vs DTOs:** never return `@Document` or `@Node` classes from controllers. Map to DTOs in the service.

### Data ownership

MongoDB is the source of truth for entity data, except watchlists, which Neo4j owns. Neo4j stores only IDs and the minimal properties needed for graph queries (e.g. a name for display).

| Data                   | MongoDB                         | Neo4j                          |
|------------------------|---------------------------------|--------------------------------|
| User (any role, incl. MovieLens raters imported as inactive accounts) | `users` (full account, role) | `(:User {id})` |
| Movie                  | `movies` (+ embedded movieRoles, ratingStats) | `(:Movie {id, title, year})` |
| Person                 | `people` (+ embedded knownFor, max 5) | `(:Person {id, name, deathYear})` |
| actedIn / directed     | `movies.movieRoles[] {personId, name, roleType}`, no cap | `[:ACTED_IN]` / `[:DIRECTED]` |
| Rating                 | `ratings` (`_id` = `<userId>:<movieId>`, copies title, genres) | `(:User)-[:RATED {rating}]->(:Movie)` |
| Watchlist              | n/a                             | `(:User)-[:WATCHLISTED]->(:Movie)` (Neo4j only, the owner) |
| Pending Neo4j writes   | `pending_sync` (outbox)         | n/a                            |

Full design (fields, embedding, aggregations A-D, graph queries G1-G3, indexes, 30 endpoints): [`docs/PROJECT_CONTEXT.md`](docs/PROJECT_CONTEXT.md).
Every design here must respect the hard rules in §1 (no joins, one database per read).

Update this table whenever an entity or relationship is added or changed.

### Cross-database writes

There is no distributed transaction across MongoDB and Neo4j. Every service method that writes to both must:
1. In ONE MongoDB transaction: save the change (and `ratingStats` for ratings) and insert a `pending_sync` event.
2. Then apply the change in Neo4j.
3. If Neo4j succeeds, delete the event. If it fails, keep the event and return success with a warning. A scheduled worker replays current primary state. Mongo event sequence and a Neo4j transaction cursor enforce ordered, idempotent application. The global sequence creates a write serialization point.
4. Include a short comment explaining the order and the failure handling. This is an exam topic; keep it explicit.

Watchlist writes go only to Neo4j and are not queued: if Neo4j is down they fail with an error.

### Analytics queries

- Mongo aggregations go in `repository/mongo/`; Cypher queries go in `repository/neo4j/`.
- Every analytics query must be documented in `docs/queries.md` (purpose, the query, the index it relies on).
- Every index the query needs goes in `databases/scripts/`.

---

## 6. Frontend rules

- All HTTP calls live in `src/api/`, one file per backend resource (e.g. `src/api/users.js`). Components and pages never call `fetch` / axios directly.
- Always use relative URLs starting with `/api`. Never hardcode `localhost` or a VM IP. (Vite proxies in dev; same origin in prod.)
- `pages/` = one component per route; `components/` = reusable pieces; `context/` = global state like the logged-in user.
- Lists must use the backend's pagination (§7).

---

## 7. API conventions

- Base path `/api`, plural nouns: `GET /api/users/{id}`, `POST /api/users/{id}/follow`.
- List endpoints are always paginated: `?page=0&size=20`. Never return an unbounded list; datasets are large.
- Errors are handled centrally in `exception/` and returned as JSON: `{ "status": 404, "error": "User not found" }`.
- Swagger UI: `http://localhost:8080/swagger-ui.html` (dev).

---

## 8. Commands

```bash
# Start databases (dev)
cd deploy/local && docker compose up -d

# Reset databases (wipes all data)
cd deploy/local && docker compose down -v

# Run backend (dev)
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# Run frontend (dev)
cd frontend && npm install && npm run dev

# Checks before finishing a task
cd backend && ./mvnw -q compile
cd frontend && npm run build

# Deploy to VMs
./deploy/vm/build-and-deploy.sh
```

TODO: add the data import command once `databases/import/` exists.

---

## 9. Playbooks for common changes

### Add a new entity
1. Model: `model/mongo/<Name>.java` (`@Document`) and/or `model/neo4j/<Name>Node.java` (`@Node`).
2. Repository: `repository/mongo/<Name>Repository.java` and/or `repository/neo4j/<Name>NodeRepository.java`.
3. DTOs in `dto/`.
4. Service in `service/` (follow §5 cross-database rules if it touches both DBs).
5. Controller in `controller/`.
6. Indexes in `databases/scripts/`.
7. Frontend client in `frontend/src/api/`.
8. Update the data ownership table (§5).

### Add an endpoint
1. Service method first, then controller method.
2. Paginate if it returns a list.
3. Add the matching function in `frontend/src/api/`.

### Add an analytics query
1. Query in the right repository (§5).
2. Supporting index in `databases/scripts/`.
3. Service + controller + DTO for the result.
4. Document it in `docs/queries.md`.

### Add a frontend page
1. Page in `src/pages/`, route registered in the router.
2. Data via `src/api/` only.

### Add a config property or secret
1. Non-secret: `application.yml` or both profile files.
2. Secret: reference an environment variable in YAML (`${MONGO_PASSWORD}`), add the key to `.env.example`, never commit the real value.

### Change the VM deployment
1. Edit scripts in `deploy/vm/` only.
2. Keep `deploy/vm/README.md` (which VM runs what) and `application-prod.yml` in sync.

### Change the project structure
1. Make the change.
2. Update §4 (directory map), any affected playbook in §9, and add a row to §13.

---

## 10. Guidelines for AI agents

- **The team is learning Java.** Prefer simple, explicit code over clever abstractions. When introducing a Spring annotation or pattern for the first time, add a one-line comment explaining it. In your summary, explain what changed in plain words.
- Use Lombok (`@Getter`, `@Setter`, `@NoArgsConstructor`, `@AllArgsConstructor`, `@Builder`) to cut boilerplate.
- No JPA, Hibernate or SQL databases.
- Don't add dependencies without saying why; add significant ones to §2.
- Keep changes scoped to the task. Don't reformat or refactor unrelated files.
- Never edit build output: `backend/target/`, `backend/src/main/resources/static/`, `frontend/dist/`, `frontend/node_modules/`.
- Never commit secrets or real `.env` files.
- Run the checks in §8 before declaring a task done.
- If a request conflicts with a rule in this file, point out the conflict instead of silently breaking the rule.

---

## 11. Known gotchas

- **Mongo replica set in Docker:** members advertise their container hostnames (`mongo1`, `mongo2`, `mongo3`). The host machine must resolve them (e.g. `127.0.0.1 mongo1 mongo2 mongo3` in the hosts file) or the driver can't connect. See `deploy/local/README.md`.
- **16 MB document limit:** never embed unbounded arrays (e.g. all reviews inside a product). Use a separate collection, or embed only the latest N items.
- **Transactions:** a `@Transactional` method applies to one database's transaction manager, never both. With both Spring Data modules present, check which transaction manager it uses, and name it explicitly in `config/` when needed.
- **Write concern / read preference:** set in `application-prod.yml`; the choice must be justified in the documentation.

---

## 12. Maintaining this file

Update this file in the same commit as the change when:
- a folder is added, renamed or removed → §4
- a dependency or version changes → §2
- a new convention is agreed → the relevant section
- an architectural decision is made → §13
- an agent makes the same mistake twice → add a rule to §10 or §11

Style: short imperative rules, no long explanations. Put long material in `docs/` and link to it.

If one folder later needs many rules of its own, create `<folder>/AGENTS.md` for it (Codex and Antigravity pick up nested files) and a `<folder>/CLAUDE.md` containing only `@AGENTS.md`.

---

## 13. Decision log

| Date       | Decision                                         | Reason                                                       |
|------------|--------------------------------------------------|--------------------------------------------------------------|
| 2026-12-20 | Spring Boot REST API + React frontend            | Team knows React; Java limited to a simple layered backend   |
| 2026-12-20 | Monorepo                                         | One clone, one place for code, scripts and docs              |
| 2026-12-20 | Docker for local dev only                        | Same setup on all laptops; VMs deploy natively               |
| 2026-12-20 | Native install on university VMs                 | Simpler replica set networking; matches past projects        |
| 2026-12-20 | React build served by Spring Boot in prod        | Single JAR, same origin, no CORS                             |
| 2026-12-20 | MongoDB = source of truth, Neo4j = relationships | Clear ownership; simpler consistency handling                |
| 2026-12-24 | One `User`; MovieLens raters imported as inactive users; no tags, no role cap | Professor's feedback: design around requirements, not the dataset |
| 2026-12-24 | `pending_sync` written in the same Mongo transaction; replay reads current state | No lost or stale graph updates                               |
Runtime tests and benchmark: `databases/tests/`. Native deployment notes: `deploy/vm/README.md`.
