# Data contract — revised UML (24 December)

The final design in [PROJECT_CONTEXT](../PROJECT_CONTEXT.md) supersedes the earlier data
proposal. Four domain collections, one User entity, integer MovieLens movie IDs, UUID strings
for all user IDs (UUIDv5 for imports, UUIDv4 for registrations). Imported users have a
deterministic generated username, role USER, unusable password hash `!`, and first observed
rating date as a migration proxy for registration date, not a real registration timestamp.
No source, tags, billing or character attributes are stored. No cast cap; retain all resolved
principal actor/director pairs. KnownFor remains a snapshot of five titles.

Mongo stores the full rating date; Neo4j only stores rating score. Person graph nodes copy
deathYear for casting. The data stage is offline and does not implement live consistency.
Never combine MovieLens snapshots as if anonymous IDs belong to the same people.
