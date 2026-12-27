# Data verification
The real MovieLens latest-small pilot yielded 9,742 movies, 610 users and 100,836 ratings.
Only 3 people / 3 roles were retained from the deliberately truncated IMDb pilot. Both
exports passed independent verification; this is not full IMDb coverage or live ingestion.
See the JSON reports for exact coverage and input checksums. Run the full 32M + full IMDb
snapshot on team infrastructure before evaluating graph analytics or storage size.
