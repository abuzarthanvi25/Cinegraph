// Initiates replica set rs0 for local development. Run by the mongo-init service.
// Idempotent: rs.status() throws if the set is not initiated yet, so we only initiate once.
try {
  rs.status();
  print("rs0 already initiated, nothing to do");
} catch (e) {
  rs.initiate({
    _id: "rs0",
    members: [
      { _id: 0, host: "mongo1:27017", priority: 2 }, // preferred primary
      { _id: 1, host: "mongo2:27018", priority: 1 },
      { _id: 2, host: "mongo3:27019", priority: 1 },
    ],
  });
  print("rs0 initiated");
}
