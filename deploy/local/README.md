# Local databases (development only)

A 3-node MongoDB replica set (`rs0`) and a single Neo4j 5 instance, in Docker.
Production does **not** use Docker; see `deploy/vm/`.

| Service  | Address from your laptop                  |
|----------|-------------------------------------------|
| mongo1   | `mongo1:27017` (preferred primary)        |
| mongo2   | `mongo2:27018`                            |
| mongo3   | `mongo3:27019`                            |
| Neo4j    | bolt `localhost:7687`, browser http://localhost:7474 (user `neo4j`, password `devpassword`) |

## One-time setup: hosts file

The replica set members advertise themselves as `mongo1`, `mongo2`, `mongo3`. Your laptop must
resolve these names, or the Mongo driver cannot connect.

- **macOS / Linux:** `sudo sh -c 'echo "127.0.0.1 mongo1 mongo2 mongo3" >> /etc/hosts'`
- **Windows:** add `127.0.0.1 mongo1 mongo2 mongo3` to `C:\Windows\System32\drivers\etc\hosts` (editor run as administrator)

## Commands (run from this folder)

```bash
docker compose up -d          # start everything (first run also initiates rs0)
docker compose ps             # mongo-init should show "Exited (0)"
docker compose logs mongo-init
docker compose down           # stop, keep data
docker compose down -v        # stop and WIPE all data
```

Check the replica set:

```bash
docker compose exec mongo1 mongosh --quiet --eval "rs.status().members.map(m => m.name + ' ' + m.stateStr)"
```

## Notes

- Mongo runs without authentication locally; the prod URI uses credentials.
- To use a different Neo4j password, set `NEO4J_PASSWORD` in your shell before `docker compose up`
  (and before starting the backend). Neo4j only reads it when its data volume is first created,
  so run `docker compose down -v` after changing it.

## Step 6 acceptance

Use the separate Compose project `cinegraph-step6` with a **new synthetic fixture**.
The production-profile JAR, live Java tests, browser and failure drills are described
in [TEST_PLAN.md](../../docs/TEST_PLAN.md). On Windows, run
`powershell -ExecutionPolicy Bypass -File deploy/local/test-step6.ps1` from the repository root.
Stop other services using the default DB/API ports before starting. Never point the
mutating scripts at the full project data.
