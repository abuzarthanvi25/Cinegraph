# Loading a validated snapshot

The data preparation tool is Python; the API stays Java Spring Boot. Install only the import
utilities' drivers when loading an actual database:

```bash
python -m pip install -r databases/import/requirements.txt
```

Set `MONGO_URI`, `NEO4J_URI`, `NEO4J_USER`, `NEO4J_PASSWORD` in your environment. Use the local
services in `deploy/local/` or native VM services; no additional Docker deployment is added.
Never commit real credentials. Example PowerShell settings for a LOCAL, ISOLATED staging run:

```powershell
$env:MONGO_URI = 'mongodb://mongo1:27017,mongo2:27018,mongo3:27019/?replicaSet=rs0&w=majority&journal=true'
$env:NEO4J_URI = 'bolt://localhost:7687'
$env:NEO4J_USER = 'neo4j'
$env:NEO4J_PASSWORD = '<your-local-password>'
python databases/import/load.py mongo --run databases/dataset/runs/dev --database cinegraph_stage_dev
python databases/import/load.py neo4j --run databases/dataset/runs/dev --database neo4j
```

Map replica hostnames as explained in `deploy/local/README.md`. The Mongo target must start
with `cinegraph_stage_`; Neo4j must be a dedicated fresh staging instance/database. The loader
refuses untracked or different existing data. The report marker permits SAME-snapshot retries.
It does not delete another snapshot, overwrite a live database or promote staging automatically.
Pause application writes while loading. After validation, configure the local API to point at
the chosen staging data or agree on a controlled promotion with Abuzar.

Before either load, independent verification and file hashes must pass. Mongo uses batched
upserts, checks stored counts and ratingStats, then creates query-supporting indexes. Neo4j
creates ID uniqueness constraints, nodes first and relationships second, then checks endpoint
matches and stored counts. No data read response is composed across databases.

A marker stays LOADING after a failed batch; COMPLETE is written only after that database's
checks pass. Batches and separate DB loads are not a distributed atomic transaction. Rerun
that same snapshot to complete a partial load; use fresh targets for a new snapshot.

The same indexes and constraints are listed in [`databases/scripts/indexes.js`](../scripts/indexes.js)
and [`databases/scripts/constraints.cypher`](../scripts/constraints.cypher), to apply them by hand;
keep them in sync with `load.py`.

Tested on 2026-12-27 against the local Docker replica set and Neo4j with the full proposed load
(87,585 movies, 15,000 users, 2,398,746 ratings, 304,661 people): both loads COMPLETE.

Runtime mutations need a separate service + transactional Mongo outbox and a version-aware
repair worker. Bulk import is not that worker. Versioning must prevent an old retry from
reverting a newer rating, and catalogue sync must preserve graph-owned watchlists.
