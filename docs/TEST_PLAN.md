# Test and presentation evidence

## Automated checks

- Python: `python -m unittest discover -s databases/dataset/tests -v`.
- Java: `cd backend && ./mvnw test`.
- React: `cd frontend && npm ci && npm run build && npm run lint`.
- Dedicated integration environment: create fixture with
  `python databases/tests/fixture.py /tmp/cinegraph-test`, import both exports as described
  in databases/import/README.md. Choose the fixture DB in MONGO_URI and a **fresh separate
  Neo4j instance**; configure ADMIN_USERNAME / ADMIN_PASSWORD and start Spring Boot.
- `python databases/tests/graph_smoke.py` validates known-answer G1–G3.
- `python databases/tests/smoke.py` runs the API, analytics, role checks and cascades.
  Never run the modifying smoke test against the full dataset.
- After full load: `python databases/tests/benchmark_indexes.py > index-results.json`.
  Include actual median/p95, keys/documents examined. The text probes cannot use natural
  hints because MongoDB requires the text index. These are access-path probes; measure
  full aggregation response times separately.

## Failure test (fresh local or lab deployment only)

1. Log in as a regular user and save one movie. Confirm empty outbox.
2. Stop only Neo4j. Update the same movie rating to 3 then 5. Both successful Mongo mutations
   should report graphPending; stats must count the user's rating once. Watchlist-only
   writes fail while Neo4j is unavailable. Mongo catalogue/insights still work.
3. Restart Neo4j. Wait for the worker. Confirm pendingSync=0, graph rating=5, and stats
   total unchanged by replays. Record times and screenshots.
4. Stop the Mongo primary (first identify it using hello). With two healthy members,
   wait for a new primary then rate again. Record interruption and new primary.
5. Stop another member. A majority write must not be reported as successfully committed.
   Restore the stopped members and wait until healthy. Confirm matching counts/scores.
6. Simulate process interruption after graph commit before event acknowledgment by
   pausing the worker at that boundary in a test deployment. Restart and confirm cursor
   deduplication (never manually reset the cursor in a real project database).

## Current evidence (26 December)

- The revised data export has 9,742 real catalogue entries, 610 raters and 100,836 ratings.
  Only 3 credits from a truncated IMDb source, so no complete talent analysis claim.
- Offline independent export verification passed.
- A dedicated Neo4j 5.26.0 instance loaded the four-movie synthetic fixture and all three
  known-answer graph queries passed. Actual Spring Boot G1 endpoint and anonymous
  authorization gates also passed against that fixture.
- MongoDB 8 could not start because the execution environment lacked CPU topology access;
  MongoDB 7 fallback also failed with an OS permission error. Consequently live Mongo
  ingestion, write transactions, A–D, synchronized cascades, failover and benchmarks still
  need to run on the team machines. Unit/build checks do not replace these experiments.
- Final source checks: 15 Python tests passed, 6 Java tests passed (including BSON pipeline
  construction and Spring context, not live Mongo), React production build and ESLint passed.
- CI includes an isolated Docker Compose integration job which will exercise the full fixture
  and API when run on GitHub Actions. This job has not run in the current environment.
