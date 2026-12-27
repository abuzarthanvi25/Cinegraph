"""Tiny synthetic dataset with known answers, for quick local loads and smoke tests.

Usage: python databases/tests/fixture.py <new-folder>
Prints the run folder to pass to databases/import/load.py. Not real MovieLens data.
"""
import csv
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "dataset"))
from pipeline import run  # noqa: E402  (import after the path change above)


def timestamp(year):
    """Unix seconds for 1 June of the given year (UTC)."""
    return int(datetime(year, 6, 1, tzinfo=timezone.utc).timestamp())


def write(raw, name, header, rows):
    """Write one source file: .tsv files use tabs (IMDb), others commas (MovieLens)."""
    delimiter = "\t" if ".tsv" in name else ","
    with (raw / name).open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter=delimiter)
        writer.writerow(header)
        writer.writerows(rows)


def create(root):
    root = Path(root)
    raw = root / "raw"
    raw.mkdir(parents=True)

    # MovieLens side: 4 movies, 2 users, 6 ratings.
    write(raw, "movies.csv", ["movieId", "title", "genres"], [
        [1, "First Film (2000)", "Drama"],
        [2, "Second Film (2001)", "Drama"],
        [3, "Third Film (2002)", "Drama|Comedy"],
        [4, "Other Film (2003)", "Comedy"],
    ])
    write(raw, "links.csv", ["movieId", "imdbId", "tmdbId"],
          [[i, i, ""] for i in range(1, 5)])
    write(raw, "ratings.csv", ["userId", "movieId", "rating", "timestamp"], [
        [1, 1, 5, timestamp(2020)], [1, 2, 4, timestamp(2021)], [1, 3, 5, timestamp(2023)],
        [2, 1, 4, timestamp(2020)], [2, 2, 4, timestamp(2021)], [2, 4, 3, timestamp(2023)],
    ])

    # IMDb side: one title per movie (tt0000001..tt0000004).
    write(raw, "title.basics.tsv",
          ["tconst", "titleType", "primaryTitle", "startYear", "runtimeMinutes"],
          [[f"tt{i:07}", "movie", f"Film {i}", 1999 + i, 90] for i in range(1, 5)])
    write(raw, "title.ratings.tsv", ["tconst", "averageRating", "numVotes"],
          [[f"tt{i:07}", 8, 100 * i] for i in range(1, 5)])

    # Roles (movie, person, role). People: 1 director, 2 regular actor,
    # 3 earlier one-time actor, 4 casting candidate, 5 deceased candidate.
    roles = [
        (1, 1, "director"), (1, 2, "actor"), (1, 3, "actor"),
        (2, 1, "director"), (2, 2, "actor"),
        (3, 2, "actor"), (3, 4, "actor"), (3, 5, "actor"),
        (4, 2, "actor"), (4, 3, "actor"),
    ]
    ordering = {}  # IMDb "ordering" counts credits per title: 1, 2, 3, ...
    credits = []
    for movie, person, role in roles:
        ordering[movie] = ordering.get(movie, 0) + 1
        credits.append([f"tt{movie:07}", ordering[movie], f"nm{person:07}", role])
    write(raw, "title.principals.tsv", ["tconst", "ordering", "nconst", "category"], credits)
    write(raw, "name.basics.tsv", ["nconst", "primaryName", "birthYear", "deathYear"],
          [[f"nm{i:07}", f"Person {i}", 1960, 2020 if i == 5 else "\\N"] for i in range(1, 6)])

    report = run(raw, root / "run", "cinegraph-fixture", require_imdb=True)
    assert report["status"] == "PASS", report
    return root / "run"


if __name__ == "__main__":
    print(create(sys.argv[1]))
