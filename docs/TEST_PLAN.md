# CineGraph acceptance and deployment evidence

The database design is the focus: prove data integrity, query correctness, availability
limits and consistency before the presentation. A test passing on four movies is **not**
a measurement on the MovieLens/IMDb full snapshot.

## Evidence at the beginning of Step 6 (1 January 2027)

| Check | Result | Scope/source |
|---|---|---|
| Java | 124/124 passed, 0 skipped | Team's 31 Dec report, PR #27 head 6106c5c before merge; 14 live DB tests |
| React | 42/42 tests, lint and build passed | Team report and fresh local rerun at b46a756 |
| ETL | 17/17 passed | Fresh local rerun at b46a756 |
| Step 6 helper tests | 9/9 passed | Offline guards, cursor/duplicate detection and Maven report gate |
| npm audit | 0 findings | Updated only two transitive dev dependencies (minimatch and @isaacs/nonrecursive-glob-match); 42 frontend tests re-passed |
| G1 | 1.31 s → 0.09–0.11 s; API 0.13 s | Team full graph report, movie 318 |
| G2 | 109.5 s → 0.10 s; API 0.06–0.09 s | Team full graph report, median user |
| X-06 | 1,050-rating multi-batch removal and 10 races passed | Team live test; not most-rated full-data movie |

The latest main at preparation is b46a756. Step 6 adds the workflow and test runners;
their live integration results must be recorded after execution. Maven dependency resolution was blocked/slow in the preparation workspace; fresh Java results have not been obtained there. No new VM deployment,
full-data benchmark, production JAR execution or live browser/fault test is asserted
by this document.

## Reproducible automated checks

The Application checks workflow runs Java unit tests, frontend lint/tests/build, and a
separate integration job. Data integrity workflow independently runs ETL unit tests.
The integration job uses disposable Docker services, not the lab VMs.

1. Start a new three-member MongoDB rs0 and an empty Neo4j. Wait for healthy replicas.
2. Generate **one** synthetic ETL run (4 movies, 2 imported users, 6 ratings, 5 people).
   Import MongoDB first. Maven's live Neo4j sync test needs an empty graph; never load
   the fixture graph before running it. Run `clean test` before copying the generated
   React assets into the backend classpath. This preserves the absent-build MVC test.
   Package without rerunning the completed Java suite, retaining its Surefire reports.
   Fail if any Java tests were skipped (including assumptions).
3. Import the Neo4j side of the **same digest**, run G1–G3 known-answer tests.
4. Start the packaged JAR with prod profile, fixture credentials and admin seed.
   Check account lifecycle, full API/analytics, graph convergence, recovery, then browser
   interactions. The test scripts explicitly reject non-fixture data.
5. Collect Surefire XML, backend logs, screenshots and console evidence. CI cleans only
   its runner's own fixture volumes. CI contains no production deployment credentials.

### Windows (PowerShell)

Use a fresh checkout, Java 21, Node 24, Python 3.11+, Docker Desktop, and the hosts entries
described in deploy/local/README.md (mongo1, mongo2, mongo3 → 127.0.0.1). Stop any old backend
and containers occupying ports 8080, 27017–27019, 7474, 7687. Do not remove old data.

From repo root:

```powershell
powershell -ExecutionPolicy Bypass -File deploy/local/test-step6.ps1
```

This runs the same sequence locally, with the exact fixture DB and named Compose project
`cinegraph-step6`. Evidence is in `test-evidence/`; Python and frontend dependencies are
installed locally. If a check fails, stop and inspect logs rather than skip it. The script
stops only its own application process; the fixture containers are retained.

When evidence has been saved and **only if this is the disposable Step 6 project**, remove
its fixture containers and volumes before a fresh retry:

```powershell
docker compose -p cinegraph-step6 -f deploy/local/docker-compose.yml down -v
```

## Acceptance matrix

| Test | Expected evidence |
|---|---|
| ETL/ingestion | Matching digest, verified counts, no invalid references and correct aggregates |
| Auth/RBAC | Anonymous 401, USER 403 on analytics; ANALYST after re-login; ADMIN writes; stale JWT role still allows previous GET permissions until expiry; invalid account writes rejected |
| MongoDB A–D | Known answers on fixed fixture, missing-year growth null and weighted averages |
| Neo4j G1–G3 | Related movies, unseen recommendations and candidate exclusions |
| Watchlist and ratings | One composite rating ID; correct count/sum/avg; preserved watchlist after movie edit; Neo4j-owned watchlist |
| Admin and cascades | Movie/person update propagated; moderation/delete/account cleanup; no orphans or pending cascades |
| Graph outage | Acknowledged ratings persist in Mongo, graphPending and 2 outbox records; restart → one edge with newest value |
| Mongo primary failover | Old/new primary recorded, acknowledged state preserved, successful post-election write with two members |
| Duplicate delivery | Reinsert one already acknowledged event in isolated test, cursor prevents repeated graph mutation |
| Poison/repair | Five reachable failures park and skip synthetic event; later event advances; validate fixture before removing synthetic park record |
| Production JAR | Actual static HTML/assets, deep-link reload and disabled OpenAPI |
| Browser | Guest, USER, ANALYST, ADMIN sessions; half-star rating, watchlist, casting and cast picker, account/delete modals, mobile viewport; screenshots |

The recovery runner does not simulate loss of a Mongo majority or actual process crashes
at arbitrary transaction boundaries. The synthetic poison repair is a demonstration of
the mechanism, not proof that arbitrary production errors can be repaired automatically.

## Full dataset measurement (X-03, X-04, X-06)

Use the validated full team snapshot (reported 87,585 movies, 15,000 users, 2,398,746 ratings)
on the intended hardware. Record actual counts and digest, database version, hardware,
read preference, date/time, warmups, measured runs, median and p95. Confirm no writes
during the read-only benchmark; use the existing full-pipeline benchmark, NOT truncated finds.

Set MONGO_URI to the full database's replica-set URI yourself, then:

```powershell
.\.venv\Scripts\python.exe databases/tests/benchmark_indexes.py --require-full --warmup 1 --runs 7 > test-evidence/index-results.json
```

Report A single genre, two genres and all genres separately against the 1.5 s target;
B/C/D and index vs natural scans are additional evidence. Explain where Mongo uses
COLLSCAN/IXSCAN and docs/keys examined, not just wall-clock time. Nearest reads can be
stale. Do not claim a target was met without actual output.

For X-06 create a fresh **isolated full clone** named `cinegraph_stage_full_delete_test`
and a dedicated graph from the same run. Start a separate local app targeting that clone.
Use the normal admin credentials via environment variables, set `CINEGRAPH_DISPOSABLE_FULL=1`,
and run `python databases/tests/benchmark_cascade.py`. The first run prints the most-rated
movie ID and refuses deletion until `CINEGRAPH_CONFIRM_DELETE_ID` equals that ID. Repeat
with confirmation only after checking both stores are disposable. Record API latency
and convergence/check time separately; verify removed ratings, graph node and knownFor.

Also measure heavy account deletion separately on a disposable clone (account deletes
still use a single transaction). Verify no majority writes during a controlled majority
loss, then restore and check data. These are outstanding checks, not proven by a unit test.

## Native VM acceptance

Follow deploy/vm/README.md. No Docker on university VMs. Configure secure private addresses,
Mongo authentication/keyfile (same key on all members), separate application credentials,
Neo4j authentication, JDK 21, environment file, and systemd service. Keep the two data
stores' snapshot aligned and back up both (watchlists exist only in Neo4j). Build one
production JAR on a development machine, transfer once approved by the team, then verify
HTTP, role UI, live admin health, replica primary/secondaries and graph queue.

## Final results to attach before submission

- PR/check run URLs and tested commit; Maven/Node/Python reports.
- Full dataset benchmark JSON and most-rated clone deletion output.
- Recovery logs, actual election latency, screenshots and browser run status.
- VM mapping, native systemd status, replica health and independent graph health.
- In the report, distinguish completed tests from unevaluated cases and describe known
  limits (single Neo4j instance, eventual cross-store consistency, bounded graph results,
  single outbox counter, account-delete transaction size). Step 7 is the report and slides.
