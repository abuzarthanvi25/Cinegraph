# Analytics and access paths

All product reads use one collection or one graph query. Security checks on protected
operations read the current account/role from Mongo primary; these are authorization,
not application-data joins.

| Query | Pipeline / path | Index | Interpretation |
|---|---|---|---|
| A demand trend | match date/genre, unwind, group genre/year, window exact previous year, growth | ratings genres/ratedAt | Rating activity, not actual viewership |
| B supply gap | match release years, unwind genre, group title count and rating count/sum, divide | movies genres/releaseYear (year-only queries may scan) | Ratings per title, not market demand |
| C under-discovered | eligible genre films, weighted baseline window, filter known low IMDb votes, positive lift, top N | movies genres/releaseYear | Candidate ranking, not causal recommendation |
| D talent | match genre/year, unwind roles, match role, group person, weighted average, rank | movies genres/releaseYear | Retained principal credits only |
| G1 | Movie <- RATED - User - RATED -> Movie | Movie.id | Distinct shared high raters |
| G2 | user seeds -> other raters -> unseen movies | User.id | Collaborative filtering |
| G3 | Director -> works <- regulars -> films <- candidates | Person.id | At least two joint films, exclude all prior cast and known deceased actors |

Runnable pipelines: `AnalyticsRepository.java`. Cypher: `GraphRepository.java` and
`databases/scripts/graph_queries.cypher`. Mongo indexes and graph constraints are
in `databases/scripts/`. Index performance is not measured by creating indexes alone;
run the benchmark on the loaded dataset. Unknown death year means no recorded death,
not independently verified alive. MovieLens rating and IMDb rating scales stay separate.
