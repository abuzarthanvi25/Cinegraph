# Runtime consistency

Rating writes, registration, account deletion, movie create/edit/delete, person edit and
rating moderation use Mongo sessions with SNAPSHOT reads and majority+journal writes.
The business mutation and ordered pending_sync event commit in one transaction. Sequence
and movie ID counters are technical documents in pending_sync, not domain entities. The
global sequence serializes graph-producing mutations and can be a throughput bottleneck.
This is a deliberate simplification for one application VM; measure under concurrent load.

A scheduled worker retries oldest-first, reads current Mongo primary state inside a graph
transaction, applies a MERGE/DELETE and advances a graph SyncCursor atomically. If the
server dies after the graph commit but before deletion of the outbox event, the cursor
rejects the duplicate. Graph updates do not erase watchlists. A graph store restored behind
the acknowledged cursor must be reconciled before resuming; never reset counters while
keeping graph data. Watchlists are Neo4j-owned and must be backed up separately.
Current implementation prioritizes primary reads (read-your-writes) instead of nearest.
Majority loss can make writes unavailable. A failed graph update leaves the event pending
and the mutation result has graphPending=true. The API cannot guarantee an immediate graph
read following a pending write. Graph-related endpoints may be unavailable while repair runs.

Security: short-lived signed JWTs, BCrypt, current role check on the primary, inactive
imported accounts cannot log in. Use a random production JWT_SECRET; dev may generate a
new ephemeral key on startup. A role change/deletion takes effect on the next authenticated
request. No account password is returned. Admin bootstrap is optional via environment.
JWTs remain valid until expiry after a password change; token revocation and login rate
limiting are future hardening tasks. Only deploy behind HTTPS outside localhost.

Large deletes/edits involve multi-document transactions. Test against the full dataset
and plan maintenance batches if a single administrative cascade exceeds transaction limits.
IMDb refresh uses a configured server-side file and idempotent replacement batches;
an error may leave earlier batches applied. Rerun a validated snapshot to complete.
