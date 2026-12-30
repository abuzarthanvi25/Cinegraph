package it.unipi.lsmdb.cinegraph.repository.mongo;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

// Executes the four single-collection MongoDB OLAP aggregations (Queries A-D).
// Respects hard project rules: no $lookup, no $graphLookup, and no cross-database reads.
@Repository // Marks this class as a Spring data-access component
public class AnalyticsRepository {

    private static final long AGGREGATION_TIMEOUT_SECONDS = 60L;

    private final MongoTemplate mongo;

    public AnalyticsRepository(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    // Query A (ratings): demand per genre over time with exact previous-calendar-year growth.
    // Reads from (from - 1) so the first requested year has a prior-year baseline.
    public List<Document> trend(List<String> genres, int from, int to) {
        return aggregate("ratings", buildTrendPipeline(genres, from, to));
    }

    // Query B (movies): supply gap by genre across a release-year window (includes zero-rating titles).
    public List<Document> supply(int from, int to, int minTitles) {
        return aggregate("movies", buildSupplyPipeline(from, to, minTitles));
    }

    // Query C (movies): titles rated above their weighted genre average with low IMDb vote counts.
    public List<Document> underDiscovered(String genre, int minRatings, long maxVotes, int limit) {
        return aggregate("movies", buildUnderDiscoveredPipeline(genre, minRatings, maxVotes, limit));
    }

    // Query D (movies): rank actors or directors by ratings drawn and weighted average.
    public List<Document> talent(String role, String genre, int yearFrom, int minFilms, int limit) {
        return aggregate("movies", buildTalentPipeline(role, genre, yearFrom, minFilms, limit));
    }

    // Builds the Query A pipeline with three paths to avoid wasted genre unwinding (X-03):
    // 1. Single genre: matches directly on the genre and skips $unwind entirely.
    // 2. Multiple genres: prunes the genres array with $filter before $unwind.
    // 3. Empty genres: preserves all-genre behavior across the requested date window.
    List<Document> buildTrendPipeline(List<String> genres, int from, int to) {
        List<String> requestedGenres = genres == null ? List.of() : genres;
        Document dateRange = new Document("$gte", startOfYearUtc(from - 1))
                .append("$lt", startOfYearUtc(to + 1));

        List<Document> pipeline = new ArrayList<>();
        if (requestedGenres.size() == 1) {
            appendSingleGenreTrendPrefix(pipeline, requestedGenres.getFirst(), dateRange);
        } else if (requestedGenres.size() > 1) {
            appendMultiGenreTrendPrefix(pipeline, requestedGenres, dateRange);
        } else {
            appendAllGenresTrendPrefix(pipeline, dateRange);
        }

        // Compare each (genre, year) against exact calendar year (year - 1), not the previous row,
        // so gaps such as 2023 -> 2026 return growthPct = null.
        Document previousYearWindow = new Document("range", List.of(-1, -1));
        Document windowOutput = new Document("previousRatings",
                new Document("$sum", "$ratings").append("window", previousYearWindow));
        pipeline.add(stage("$setWindowFields", new Document("partitionBy", "$genre")
                .append("sortBy", new Document("year", 1))
                .append("output", windowOutput)));

        Document growthFormula = new Document("$multiply", List.of(
                100,
                new Document("$divide", List.of(
                        new Document("$subtract", List.of("$ratings", "$previousRatings")),
                        "$previousRatings"))));
        Document growthPct = cond(
                new Document("$gt", List.of("$previousRatings", 0)),
                growthFormula,
                null);
        pipeline.add(stage("$set", new Document("growthPct", growthPct)));

        // Drop the (from - 1) baseline year now that year-over-year growth has been computed.
        pipeline.add(stage("$match", new Document("year", new Document("$gte", from))));
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("genre", 1)
                .append("year", 1)
                .append("ratings", 1)
                .append("avgRating", 1)
                .append("growthPct", 1)));
        pipeline.add(stage("$sort", new Document("genre", 1).append("year", 1)));
        return pipeline;
    }

    private static void appendSingleGenreTrendPrefix(List<Document> pipeline, String genre, Document dateRange) {
        pipeline.add(stage("$match", new Document("genres", genre).append("ratedAt", dateRange)));
        // Drop unused fields (title, userId, movieId, genres[]) before grouping; no $unwind needed.
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("rating", 1)
                .append("ratedAt", 1)));
        pipeline.add(stage("$group", new Document("_id", new Document("year", new Document("$year", "$ratedAt")))
                .append("ratings", new Document("$sum", 1))
                .append("avgRating", new Document("$avg", "$rating"))));
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("genre", new Document("$literal", genre))
                .append("year", "$_id.year")
                .append("ratings", 1)
                .append("avgRating", 1)));
    }

    private static void appendMultiGenreTrendPrefix(List<Document> pipeline, List<String> genres, Document dateRange) {
        pipeline.add(stage("$match", new Document("genres", new Document("$in", genres))
                .append("ratedAt", dateRange)));
        // Keep only the requested genres before $unwind so non-matching genre rows are never created.
        Document filteredGenres = new Document("$filter", new Document("input", "$genres")
                .append("as", "g")
                .append("cond", new Document("$in", List.of("$$g", genres))));
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("genres", filteredGenres)
                .append("rating", 1)
                .append("ratedAt", 1)));
        appendUnwindAndGroupByGenreYear(pipeline);
    }

    private static void appendAllGenresTrendPrefix(List<Document> pipeline, Document dateRange) {
        pipeline.add(stage("$match", new Document("ratedAt", dateRange)));
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("genres", 1)
                .append("rating", 1)
                .append("ratedAt", 1)));
        appendUnwindAndGroupByGenreYear(pipeline);
    }

    private static void appendUnwindAndGroupByGenreYear(List<Document> pipeline) {
        pipeline.add(stage("$unwind", "$genres"));
        Document groupKey = new Document("genre", "$genres")
                .append("year", new Document("$year", "$ratedAt"));
        pipeline.add(stage("$group", new Document("_id", groupKey)
                .append("ratings", new Document("$sum", 1))
                .append("avgRating", new Document("$avg", "$rating"))));
        pipeline.add(stage("$project", new Document("_id", 0)
                .append("genre", "$_id.genre")
                .append("year", "$_id.year")
                .append("ratings", 1)
                .append("avgRating", 1)));
    }

    List<Document> buildSupplyPipeline(int from, int to, int minTitles) {
        Document yearFilter = new Document("releaseYear", new Document("$gte", from).append("$lte", to));
        Document weightedAvg = cond(
                new Document("$gt", List.of("$ratings", 0)),
                new Document("$divide", List.of("$total", "$ratings")),
                null);

        return List.of(
                stage("$match", yearFilter),
                // Drop embedded movieRoles and metadata before unwinding genres.
                stage("$project", new Document("_id", 0)
                        .append("genres", 1)
                        .append("ratingStats", 1)),
                stage("$unwind", "$genres"),
                stage("$group", new Document("_id", "$genres")
                        .append("titles", new Document("$sum", 1))
                        .append("ratings", new Document("$sum", "$ratingStats.count"))
                        .append("total", new Document("$sum", "$ratingStats.sum"))),
                stage("$match", new Document("titles", new Document("$gte", minTitles))),
                stage("$project", new Document("_id", 0)
                        .append("genre", "$_id")
                        .append("titles", 1)
                        .append("ratings", 1)
                        .append("ratingsPerTitle", new Document("$divide", List.of("$ratings", "$titles")))
                        .append("avgRating", weightedAvg)),
                stage("$sort", new Document("ratingsPerTitle", -1).append("genre", 1))
        );
    }

    List<Document> buildUnderDiscoveredPipeline(String genre, int minRatings, long maxVotes, int limit) {
        Document eligibleFilter = new Document("genres", genre)
                .append("ratingStats.count", new Document("$gte", minRatings));

        // Compute the weighted genre average across ALL eligible titles before filtering by imdbVotes.
        Document unboundedWindow = new Document("documents", List.of("unbounded", "unbounded"));
        Document baselineOutput = new Document("genreSum",
                new Document("$sum", "$ratingStats.sum").append("window", unboundedWindow))
                .append("genreCount",
                        new Document("$sum", "$ratingStats.count").append("window", unboundedWindow));

        Document lowAwarenessFilter = new Document("imdbVotes",
                new Document("$type", "number").append("$lte", maxVotes));

        return List.of(
                stage("$match", eligibleFilter),
                stage("$project", new Document("_id", 1)
                        .append("title", 1)
                        .append("imdbVotes", 1)
                        .append("ratingStats", 1)),
                stage("$setWindowFields", new Document("output", baselineOutput)),
                stage("$match", lowAwarenessFilter),
                stage("$set", new Document("genreAverage",
                        new Document("$divide", List.of("$genreSum", "$genreCount")))),
                stage("$set", new Document("lift",
                        new Document("$subtract", List.of("$ratingStats.avg", "$genreAverage")))),
                stage("$match", new Document("lift", new Document("$gt", 0))),
                stage("$sort", new Document("lift", -1).append("_id", 1)),
                stage("$limit", limit),
                stage("$project", new Document("_id", 0)
                        .append("id", "$_id")
                        .append("title", 1)
                        .append("avgRating", "$ratingStats.avg")
                        .append("ratings", "$ratingStats.count")
                        .append("imdbVotes", 1)
                        .append("genreAverage", 1)
                        .append("lift", 1))
        );
    }

    List<Document> buildTalentPipeline(String role, String genre, int yearFrom, int minFilms, int limit) {
        Document filter = new Document("releaseYear", new Document("$gte", yearFrom))
                .append("movieRoles.roleType", role);
        if (genre != null && !genre.isBlank()) {
            filter.append("genres", genre);
        }

        // Filter embedded roles to the requested roleType before unwinding to avoid extra rows.
        Document matchingRoles = new Document("$filter", new Document("input", "$movieRoles")
                .append("as", "r")
                .append("cond", new Document("$eq", List.of("$$r.roleType", role))));
        Document weightedAvg = cond(
                new Document("$gt", List.of("$ratings", 0)),
                new Document("$divide", List.of("$total", "$ratings")),
                null);

        return List.of(
                stage("$match", filter),
                stage("$project", new Document("_id", 0)
                        .append("ratingStats", 1)
                        .append("movieRoles", matchingRoles)),
                stage("$unwind", "$movieRoles"),
                stage("$group", new Document("_id", "$movieRoles.personId")
                        .append("name", new Document("$first", "$movieRoles.name"))
                        .append("films", new Document("$sum", 1))
                        .append("ratings", new Document("$sum", "$ratingStats.count"))
                        .append("total", new Document("$sum", "$ratingStats.sum"))),
                stage("$match", new Document("films", new Document("$gte", minFilms))),
                stage("$project", new Document("_id", 0)
                        .append("id", "$_id")
                        .append("name", 1)
                        .append("films", 1)
                        .append("ratings", 1)
                        .append("avgRating", weightedAvg)),
                stage("$sort", new Document("ratings", -1).append("id", 1)),
                stage("$limit", limit)
        );
    }

    // Executes an aggregation pipeline with allowDiskUse enabled and a 60-second safety cap.
    private List<Document> aggregate(String collection, List<Document> pipeline) {
        return mongo.getCollection(collection)
                .withReadPreference(com.mongodb.ReadPreference.nearest())
                .aggregate(pipeline)
                .allowDiskUse(true)
                .maxTime(AGGREGATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .into(new ArrayList<>());
    }

    private static Document stage(String operator, Object body) {
        return new Document(operator, body);
    }

    // Uses MongoDB's document-form $cond (if/then/else) so null branches never hit Java's List.of null restriction.
    private static Document cond(Document condition, Object thenValue, Object elseValue) {
        return new Document("$cond", new Document("if", condition)
                .append("then", thenValue)
                .append("else", elseValue));
    }

    private static Date startOfYearUtc(int year) {
        return Date.from(LocalDate.of(year, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC));
    }
}
