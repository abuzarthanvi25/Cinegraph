# Runtime consistency

MongoDB is authoritative for account and rating state. Registration, rating edits/removals
and account deletion write domain data, rating aggregates and an ordered outbox event
in a single MongoDB transaction (snapshot, primary, majority+journal).
No distributed two-phase commit is attempted. Neo4j is a derived graph for these entities;
watchlists are Neo4j-owned.

The scheduler retries oldest-first. In a Neo4j transaction, writing the unique SyncCursor
obtains a lock. Read current MongoDB primary state and MERGE/DELETE the graph entity,
then advance the cursor atomically. A retry of an already committed sequence is a no-op.
If graph synchronization is unavailable, the source write is still committed and
the API returns graphPending=true. The client must not promise immediate graph freshness.

## Read routing (D-1)

Catalogue and analytics use nearest, which can read from a secondary and see stale data.
Account/authentication, own ratings, mutations and outbox replay use primary. A primary
read is not a general linearizability guarantee; this design prioritizes read-your-writes
after successful primary majority writes. A majority loss can make writes unavailable.
Imported accounts retain viewer_<uuid> (D-3) and unusable password hashes.

## Failed updates

A repeated failure while Neo4j responds to a ping increments attempts. At five attempts
the event is durably marked parked. The next drain advances the cursor without applying
the event, marks it skipped, and preserves the payload for manual repair.
A cursor gap still blocks: a no-op cannot advance across a missing sequence.
A failed ping does not consume the poison budget. A successful ping does not prove a
failure is permanent, so parked events must be reviewed. /api/admin/sync-health exposes
active pending and parked counts. A parked event still reports graphPending=true.

Before repairing: pause application writes and scheduled sync, inspect the parked event
and reconcile its entity from current MongoDB primary state in Neo4j; verify the result.
Record the repair, then remove the parked record only after verification. Never reset
the cursor or replay an old payload blindly. Resume writes after validating the queue.
This one-application-VM design does not claim high-throughput parallel dispatch.

## Existing staging databases

Run databases/scripts/indexes.js and databases/scripts/constraints.cypher before
starting the new backend. Fresh imports use the same unique sequence index and cursor
constraint. Do not offline-reload a database that contains runtime mutations.

## Acceptance checks (live replica set and Neo4j)

- Register and login, reject duplicate/inactive users, edit password and username.
- Insert/update/remove a rating: compare Mongo ratingStats with actual ratings and
  Neo4j RATED edge; check account read from primary.
- Concurrent writes to a movie: verify count/sum and unique rating IDs.
- Stop Neo4j, write rating, verify graphPending and durable outbox; restart, verify
  cursor and exactly one edge after retry. Repeat for account deletion.
- Simulate a poison event, verify parking and later valid events, repair and verify.
- Stop a Mongo primary; verify election, acknowledged data and no double writes.
- Repeat on the team's full loaded database before final integration.

These are required integration checks; mocked unit checks are not a substitute.

## Repeatable Step 6 drills

The dedicated fixture runner in `docs/TEST_PLAN.md` includes graph outage and recovery,
MongoDB primary election and post-election write, duplicate delivery after graph commit,
and one deliberately invalid synthetic outbox event. The latter is not a real domain repair:
it verifies parking, skip, subsequent progress and removal only after consistency checks.
Do not run it against real data. The full-dataset and university VM runs remain separate.
