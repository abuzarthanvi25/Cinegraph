package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.*;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.mongo.MutationRepository;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.springframework.stereotype.Service;

@Service
public class RatingService {
  private final MutationRepository mongo;
  private final SyncService sync;

  public RatingService(MutationRepository mongo, SyncService sync) {
    this.mongo = mongo;
    this.sync = sync;
  }

  public List<Rating> list(String userId, int page, int size) {
    return mongo.ratings(userId, Inputs.skip(page, size), size).stream()
        .map(RatingService::dto)
        .toList();
  }

  public Rating own(String userId, int movieId) {
    Document value = mongo.current("ratings", id(userId, movieId));
    return value == null ? null : dto(value);
  }

  private static String id(String userId, int movieId) {
    return userId + ":" + movieId;
  }

  public static Rating dto(Document d) {
    return new Rating(
        d.getString("_id"),
        d.getInteger("movieId"),
        d.getString("title"),
        d.getList("genres", String.class, List.of()),
        ((Number) d.get("rating")).doubleValue(),
        d.getDate("ratedAt").toInstant());
  }

  public RatingResult rate(String userId, int movieId, Double value) {
    if (value == null) throw new IllegalArgumentException("Rating required");
    double score = Inputs.rating(value);
    Date at = new Date();
    record Change(Document rating, long sequence) {}
    Change result =
        mongo.transaction(
            tx -> {
              Document user = tx.get("users", userId);
              if (user == null || "!".equals(user.getString("passwordHash")))
                throw new NotFoundException("User not found");
              Document movie = tx.get("movies", movieId);
              if (movie == null) throw new NotFoundException("Movie not found");
              String id = id(userId, movieId);
              Document old = tx.get("ratings", id);
              Document rating =
                  new Document("_id", id)
                      .append("userId", userId)
                      .append("movieId", movieId)
                      .append("rating", score)
                      .append("ratedAt", at)
                      .append("title", movie.getString("title"))
                      .append("genres", movie.get("genres"));
              tx.replace("ratings", rating);
              adjust(
                  tx,
                  movie,
                  old == null ? 1 : 0,
                  score - (old == null ? 0 : ((Number) old.get("rating")).doubleValue()));
              // The rating, its aggregate and recovery record commit together.
              long sequence = tx.enqueue("RATING", keys(rating));
              return new Change(rating, sequence);
            });
    return new RatingResult(dto(result.rating()), sync.pendingAfter(result.sequence()));
  }

  public Mutation remove(String userId, int movieId) {
    return removeById(id(userId, movieId));
  }

  public Mutation removeById(String ratingId) {
    Long sequence =
        mongo.transaction(
            tx -> {
              Document old = tx.get("ratings", ratingId);
              if (old == null) return null;
              removeInTransaction(tx, old);
              return tx.enqueue("RATING", keys(old));
            });
    return new Mutation(sequence != null && sync.pendingAfter(sequence));
  }

  static void removeInTransaction(MutationRepository.Tx tx, Document old) {
    Document movie = tx.get("movies", old.getInteger("movieId"));
    if (movie != null) adjust(tx, movie, -1, -((Number) old.get("rating")).doubleValue());
    tx.delete("ratings", old.getString("_id"));
  }

  static Document keys(Document rating) {
    return new Document("id", rating.getString("_id"))
        .append("userId", rating.getString("userId"))
        .append("movieId", rating.getInteger("movieId"));
  }

  static Document adjustedStats(Document stats, long countDelta, double sumDelta) {
    long count = ((Number) stats.get("count")).longValue() + countDelta;
    double sum = ((Number) stats.get("sum")).doubleValue() + sumDelta;
    if (count < 0 || sum < 0 || (count == 0 && sum != 0))
      throw new IllegalStateException("Rating statistics inconsistent");
    return new Document("count", count)
        .append("sum", sum)
        .append("avg", count == 0 ? null : sum / count);
  }

  private static void adjust(
      MutationRepository.Tx tx, Document movie, long countDelta, double sumDelta) {
    movie.put(
        "ratingStats",
        adjustedStats(movie.get("ratingStats", Document.class), countDelta, sumDelta));
    tx.replace("movies", movie);
  }
}
