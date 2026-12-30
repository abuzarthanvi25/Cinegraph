// MongoDB indexes for CineGraph.
// Run in mongosh against the CineGraph database, e.g.:
//   mongosh "mongodb://mongo1:27017/cinegraph_stage_full?replicaSet=rs0" databases/scripts/indexes.js
// databases/import/load.py creates the same indexes after a load; keep both in sync.
// No unique {userId, movieId} index on ratings: _id = "<userId>:<movieId>" already enforces it.

// ratings
db.ratings.createIndex({ genres: 1, ratedAt: 1 });   // query A: demand trend per genre over time
db.ratings.createIndex({ userId: 1, ratedAt: -1 });  // a user's ratings, newest first
db.ratings.createIndex({ movieId: 1 });              // a movie's ratings (title/genres copies on edit, delete)

// movies
db.movies.createIndex({ genres: 1, releaseYear: 1 });   // query B: supply gap by genre and year
db.movies.createIndex({ "movieRoles.personId": 1 });    // a person's films; query D: talent
db.movies.createIndex({ title: "text" });               // catalogue search
db.movies.createIndex(                                  // IMDb refresh matches by imdbId
  { imdbId: 1 },
  { unique: true, partialFilterExpression: { imdbId: { $type: "string" } } }
);

// people
db.people.createIndex({ name: "text" });           // people search
db.people.createIndex({ "knownFor.movieId": 1 });  // update knownFor copies when a movie changes

// users
db.users.createIndex({ username: 1 }, { unique: true });  // login, unique usernames

// Ordered transactional outbox events; counters have no sequence field.
db.pending_sync.createIndex({ sequence: 1 }, { unique: true, partialFilterExpression: { sequence: { $type: "number" } } });
db.pending_sync.updateOne({ _id: "sequence" }, { $setOnInsert: { value: NumberLong(0) } }, { upsert: true });
