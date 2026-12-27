# CineGraph data preparation

Run commands below from the repository root. Python 3.11+ is required. Cleaning and
verification use the standard library, including disk-backed key/value staging for ratings. No SQL database or extra backend service is introduced.

## Quick checks

```bash
python -m unittest discover -s databases/dataset/tests -v
```

Tests create tiny synthetic inputs in temporary folders. Raw/downloaded and transformed data
must stay out of Git.

## Download and validate a development sample

MovieLens latest-small (about 100k ratings) with the full IMDb files:

```bash
python databases/dataset/download_sources.py --out databases/dataset/raw/dev --movielens small --imdb full
python databases/dataset/pipeline.py --raw databases/dataset/raw/dev --out databases/dataset/runs/dev --dataset movielens-latest-small --require-imdb
python databases/dataset/verify.py --run databases/dataset/runs/dev
```

Full IMDb files are needed even for the small sample: a partial IMDb file drops almost all
people and roles. Changing source snapshots can change counts: input digests identify the
exact tested bytes.

A successful run produces:

| Output | Meaning |
|---|---|
| `cleaned/*.jsonl` | Canonical User, Movie, Rating and Person records |
| `mongo/*.jsonl` | Four collection files, with dates in Extended JSON |
| `neo4j/*.jsonl` | Three node files plus ratings and movieRoles edge files |
| `quarantine.jsonl` | Rejected source rows with file, line and reason |
| `validation_report.json` | Counts, quality gate, coverage, provenance and file digests |
| `staging/` | Temporary key/value files; never an application database |

`verify.py` independently compares endpoint IDs, names, titles, years, scores, Mongo UTC timestamps,
embedded/graph roles, counts and statistics. It also checks uniqueness and changed-file hashes.
A PASS describes these offline checks. It is not approval of the UML or evidence of live sync.

## Synthetic fixture

```bash
python databases/tests/fixture.py /tmp/cinegraph-fixture   # prints the run folder
```

Four movies, two users, six ratings and five people with known answers. Use it for a fast local
load (`databases/import/README.md`) instead of a real sample.

## Full proposed load

```bash
python databases/dataset/download_sources.py --out databases/dataset/raw/full --movielens 32m --imdb full
python databases/dataset/pipeline.py --raw databases/dataset/raw/full --out databases/dataset/runs/full --dataset movielens-32m --max-users 15000 --seed cinegraph-1 --require-imdb
python databases/dataset/verify.py --run databases/dataset/runs/full
```

Full IMDb downloads and 32M ratings are large. Reserve space for raw files, staging and
three export copies. Omit `--max-users` to retain every valid user. User sampling scans ratings
twice and chooses users by stable SHA-256 ranking, retaining their entire valid rating history.
Users and catalogue metadata are kept in memory; ratings use disk through Python's `dbm`.
The first available backend is used: `dbm.gnu`, then `dbm.sqlite3` (Python 3.13+), then
`dbm.dumb`. The macOS default `dbm.ndbm` is skipped because it overflows on large runs.
`dbm.dumb` works everywhere but is slow on the full run (verification ~16 min); on macOS
use Python 3.13+ or `brew install python-gdbm@3.12` for a faster backend.

Output directories must be new; no raw data or past run is overwritten. `--require-imdb`
checks file presence, not enrichment coverage. Default rejected-row tolerance is zero. Review
quarantined records before explicitly choosing `--max-reject-rate` greater than zero.
No fixed claim of 2.4M ratings, 0.75 GB or a complete cast should replace measured results.

## Rules implemented

- One User entity. Deterministic UUIDs; inactive users have generated usernames and unusable passwords.
- Stable integer movie IDs and UUID user IDs shared across Mongo and Neo4j. One current rating per User/Movie pair.
- IMDb IDs are padded to at least seven digits, never truncated when longer.
- Separate MovieLens 0.5–5 and IMDb 1–10 scales; UTC epoch seconds become dates.
- IMDb missing markers become null, never invented zeros.
- Newest duplicate rating wins. Same timestamp with different scores is quarantined.
- IMDb TSV is parsed without CSV quote handling; character fields are ignored.
- Repeated actor/principal rows for different characters merge into ONE movie/person/role;
  earliest ordering determines display order. This prevents doubled
  actor film/rating counts. Repeated ordering within the same title is a source conflict.
- Missing people cause role exclusion in both exports; the exact count is reported.
- Retain all resolved principal actors/directors; known-for at most 5; tags omitted.
- Rating statistics are recomputed from retained current ratings, after deduplication.
- All retained ratings/users go to both stores. No hidden >=100-rating graph-only cohort.
- No runtime collection/database joins. Linking source files happens offline before ingestion.

See the [data contract](../../docs/data/CONTRACT.md) and
[database loader](../import/README.md).
