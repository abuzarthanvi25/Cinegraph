package it.unipi.lsmdb.cinegraph.repository;

import com.mongodb.MongoException;
import com.mongodb.client.AggregateIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Verifies both offline pipeline contracts (single collection, no joins, stage ordering)
// and live read-only MongoDB aggregation results against the four-movie cinegraph_stage_fixture.
class AnalyticsPipelineTests {

    private static final String DEFAULT_FIXTURE_URI =
            "mongodb://mongo1:27017,mongo2:27018,mongo3:27019/cinegraph_stage_fixture"
                    + "?replicaSet=rs0&serverSelectionTimeoutMS=2000";

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Test
    void allPipelinesAreSingleCollectionWithoutJoinsAndPreserveStageContracts() {
        MongoTemplate template = mock(MongoTemplate.class);
        MongoCollection<Document> ratings = mock(MongoCollection.class);
        MongoCollection<Document> movies = mock(MongoCollection.class);
        AggregateIterable<Document> iterable = mock(AggregateIterable.class);
        List<List<Document>> pipelines = new ArrayList<>();

        when(template.getCollection("ratings")).thenReturn(ratings);
        when(template.getCollection("movies")).thenReturn(movies);
        when(ratings.withReadPreference(com.mongodb.ReadPreference.nearest())).thenReturn(ratings);
        when(movies.withReadPreference(com.mongodb.ReadPreference.nearest())).thenReturn(movies);
        when(ratings.aggregate(anyList())).thenAnswer(inv -> {
            pipelines.add(inv.getArgument(0));
            return iterable;
        });
        when(movies.aggregate(anyList())).thenAnswer(inv -> {
            pipelines.add(inv.getArgument(0));
            return iterable;
        });
        when(iterable.allowDiskUse(true)).thenReturn(iterable);
        when(iterable.maxTime(60L, TimeUnit.SECONDS)).thenReturn(iterable);
        when(iterable.into(any())).thenAnswer(inv -> inv.getArgument(0));

        AnalyticsRepository repository = new AnalyticsRepository(template);
        repository.trend(List.of("Drama"), 2020, 2023);
        repository.trend(List.of("Drama", "Comedy"), 2020, 2023);
        repository.trend(List.of(), 2020, 2023);
        repository.supply(2000, 2020, 1);
        repository.underDiscovered("Drama", 1, 1000, 20);
        repository.talent("ACTOR", "Drama", 2000, 1, 20);

        assertEquals(6, pipelines.size());
        for (List<Document> pipeline : pipelines) {
            assertTrue(pipeline.getFirst().containsKey("$match"), "Pipeline must start with $match");
            String text = pipeline.toString();
            assertFalse(text.contains("$lookup"), "Hard rule 2 forbids $lookup");
            assertFalse(text.contains("$graphLookup"), "Hard rule 2 forbids $graphLookup");
        }

        // Query A single-genre path skips $unwind completely.
        List<Document> singleGenreA = pipelines.get(0);
        assertFalse(singleGenreA.stream().anyMatch(stage -> stage.containsKey("$unwind")));
        assertTrue(singleGenreA.stream().anyMatch(stage -> stage.containsKey("$setWindowFields")));

        // Query A multi-genre path filters genres before $unwind.
        List<Document> multiGenreA = pipelines.get(1);
        assertTrue(multiGenreA.get(1).toString().contains("$filter"));
        assertTrue(multiGenreA.get(2).containsKey("$unwind"));

        // Query B guards weighted average against division by zero (zero-rating titles -> avgRating = null).
        List<Document> queryB = pipelines.get(3);
        assertTrue(queryB.toString().contains("$cond"));

        // Query C computes $setWindowFields genre baseline BEFORE filtering imdbVotes,
        // and separates genreAverage and lift into two sequential $set stages.
        List<Document> queryC = pipelines.get(4);
        int windowIdx = indexOfStage(queryC, "$setWindowFields");
        int votesMatchIdx = indexOfMatchingStage(queryC, s -> s.containsKey("$match") && s.toString().contains("imdbVotes"));
        int genreAvgIdx = indexOfMatchingStage(queryC, s -> s.containsKey("$set") && s.get("$set", Document.class).containsKey("genreAverage"));
        int liftIdx = indexOfMatchingStage(queryC, s -> s.containsKey("$set") && s.get("$set", Document.class).containsKey("lift"));
        assertTrue(windowIdx > 0 && windowIdx < votesMatchIdx);
        assertTrue(genreAvgIdx > votesMatchIdx && liftIdx == genreAvgIdx + 1);

        verify(template, times(3)).getCollection("ratings");
        verify(template, times(3)).getCollection("movies");
    }

    @Test
    void queryAReturnsExactCalendarYearGrowthAndMatchesAcrossSingleMultiAndAllGenrePaths() {
        withReadOnlyFixture(repository -> {
            // Single genre (Drama) across 2020-2023: 2020 (2, 4.5), 2021 (2, 4.0, 0%), gap in 2022, 2023 (1, 5.0, null).
            List<Document> single = repository.trend(List.of("Drama"), 2020, 2023);
            assertEquals(3, single.size());
            assertTrendRow(single.get(0), "Drama", 2020, 2L, 4.5, null);
            assertTrendRow(single.get(1), "Drama", 2021, 2L, 4.0, 0.0);
            assertTrendRow(single.get(2), "Drama", 2023, 1L, 5.0, null);

            // Starting at 2021 must still read 2020 as baseline to compute 2021 growth = 0.0, then omit 2020.
            List<Document> from2021 = repository.trend(List.of("Drama"), 2021, 2023);
            assertEquals(2, from2021.size());
            assertTrendRow(from2021.get(0), "Drama", 2021, 2L, 4.0, 0.0);
            assertTrendRow(from2021.get(1), "Drama", 2023, 1L, 5.0, null);

            // Multi-genre and all-genre paths must agree identically on Drama + Comedy.
            List<Document> multi = repository.trend(List.of("Drama", "Comedy"), 2020, 2023);
            List<Document> all = repository.trend(List.of(), 2020, 2023);
            assertEquals(4, multi.size());
            assertEquals(multi, all);
            assertTrendRow(all.get(0), "Comedy", 2023, 2L, 4.0, null);
            assertTrendRow(all.get(1), "Drama", 2020, 2L, 4.5, null);
            assertTrendRow(all.get(2), "Drama", 2021, 2L, 4.0, 0.0);
            assertTrendRow(all.get(3), "Drama", 2023, 1L, 5.0, null);
        });
    }

    @Test
    void queryBReturnsWeightedGenreSupplyAndEnforcesMinTitles() {
        withReadOnlyFixture(repository -> {
            List<Document> rows = repository.supply(2000, 2003, 1);
            assertEquals(2, rows.size());

            // Drama: 3 titles, 5 ratings, sum 22 -> ratingsPerTitle = 5/3, weighted avg = 4.4.
            Document drama = rows.get(0);
            assertEquals("Drama", drama.getString("genre"));
            assertEquals(3L, ((Number) drama.get("titles")).longValue());
            assertEquals(5L, ((Number) drama.get("ratings")).longValue());
            assertEquals(5.0 / 3.0, ((Number) drama.get("ratingsPerTitle")).doubleValue(), 1e-9);
            assertEquals(4.4, ((Number) drama.get("avgRating")).doubleValue(), 1e-9);

            // Comedy: 2 titles, 2 ratings, sum 8 -> ratingsPerTitle = 1.0, weighted avg = 4.0.
            Document comedy = rows.get(1);
            assertEquals("Comedy", comedy.getString("genre"));
            assertEquals(2L, ((Number) comedy.get("titles")).longValue());
            assertEquals(2L, ((Number) comedy.get("ratings")).longValue());
            assertEquals(1.0, ((Number) comedy.get("ratingsPerTitle")).doubleValue(), 1e-9);
            assertEquals(4.0, ((Number) comedy.get("avgRating")).doubleValue(), 1e-9);

            // minTitles = 3 keeps only Drama.
            List<Document> filtered = repository.supply(2000, 2003, 3);
            assertEquals(1, filtered.size());
            assertEquals("Drama", filtered.getFirst().getString("genre"));
        });
    }

    @Test
    void queryCComputesWeightedGenreBaselineBeforeImdbVoteFiltering() {
        withReadOnlyFixture(repository -> {
            // Eligible Drama films: #1 (avg 4.5, 2 ratings, 100 votes), #2 (4.0, 2, 200), #3 (5.0, 1, 300).
            // Weighted genre baseline = (9 + 8 + 5) / 5 = 4.4.
            List<Document> upTo300 = repository.underDiscovered("Drama", 1, 300, 20);
            assertEquals(2, upTo300.size());
            assertEquals(3, ((Number) upTo300.get(0).get("id")).intValue());
            assertEquals(4.4, ((Number) upTo300.get(0).get("genreAverage")).doubleValue(), 1e-9);
            assertEquals(0.6, ((Number) upTo300.get(0).get("lift")).doubleValue(), 1e-9);

            assertEquals(1, ((Number) upTo300.get(1).get("id")).intValue());
            assertEquals(4.4, ((Number) upTo300.get(1).get("genreAverage")).doubleValue(), 1e-9);
            assertEquals(0.1, ((Number) upTo300.get(1).get("lift")).doubleValue(), 1e-9);

            // Tightening maxVotes to 100 removes films #2 and #3 from output,
            // but genreAverage must remain 4.4 (computed BEFORE imdbVotes filtering).
            List<Document> upTo100 = repository.underDiscovered("Drama", 1, 100, 20);
            assertEquals(1, upTo100.size());
            assertEquals(1, ((Number) upTo100.getFirst().get("id")).intValue());
            assertEquals(4.4, ((Number) upTo100.getFirst().get("genreAverage")).doubleValue(), 1e-9);
            assertEquals(0.1, ((Number) upTo100.getFirst().get("lift")).doubleValue(), 1e-9);
        });
    }

    @Test
    void queryDFiltersByRoleAndComputesWeightedTalentAverages() {
        withReadOnlyFixture(repository -> {
            // Actors with >= 2 films: Person 2 (4 films, 6 ratings, sum 25) and Person 3 (2 films, 3 ratings, sum 12).
            List<Document> actors = repository.talent("ACTOR", null, 2000, 2, 20);
            assertEquals(2, actors.size());
            assertEquals("nm0000002", actors.get(0).getString("id"));
            assertEquals("Person 2", actors.get(0).getString("name"));
            assertEquals(4L, ((Number) actors.get(0).get("films")).longValue());
            assertEquals(6L, ((Number) actors.get(0).get("ratings")).longValue());
            assertEquals(25.0 / 6.0, ((Number) actors.get(0).get("avgRating")).doubleValue(), 1e-9);

            assertEquals("nm0000003", actors.get(1).getString("id"));
            assertEquals(2L, ((Number) actors.get(1).get("films")).longValue());
            assertEquals(3L, ((Number) actors.get(1).get("ratings")).longValue());
            assertEquals(4.0, ((Number) actors.get(1).get("avgRating")).doubleValue(), 1e-9);

            // Directors in Drama with >= 2 films: only Person 1 (2 films, 4 ratings, sum 17 -> 4.25).
            List<Document> directors = repository.talent("DIRECTOR", "Drama", 2000, 2, 20);
            assertEquals(1, directors.size());
            assertEquals("nm0000001", directors.getFirst().getString("id"));
            assertEquals("Person 1", directors.getFirst().getString("name"));
            assertEquals(2L, ((Number) directors.getFirst().get("films")).longValue());
            assertEquals(4L, ((Number) directors.getFirst().get("ratings")).longValue());
            assertEquals(4.25, ((Number) directors.getFirst().get("avgRating")).doubleValue(), 1e-9);
        });
    }

    // Runs read-only aggregation assertions against cinegraph_stage_fixture when reachable locally;
    // skips cleanly in offline environments without Docker. Never writes to the fixture database.
    private static void withReadOnlyFixture(Consumer<AnalyticsRepository> test) {
        String uri = System.getenv().getOrDefault("FIXTURE_MONGO_URI", DEFAULT_FIXTURE_URI);
        try (MongoClient client = MongoClients.create(uri)) {
            MongoTemplate template = new MongoTemplate(client, "cinegraph_stage_fixture");
            boolean fixtureReady;
            try {
                long movies = template.getCollection("movies").countDocuments();
                long ratings = template.getCollection("ratings").countDocuments();
                long people = template.getCollection("people").countDocuments();
                fixtureReady = movies == 4 && ratings == 6 && people == 5;
            } catch (MongoException unavailable) {
                assumeTrue(false, "Local cinegraph_stage_fixture MongoDB is unavailable: " + unavailable.getMessage());
                return;
            }
            assumeTrue(fixtureReady, "cinegraph_stage_fixture (4 movies, 6 ratings, 5 people) is not loaded");
            test.accept(new AnalyticsRepository(template));
        }
    }

    private static void assertTrendRow(
            Document row, String genre, int year, long ratings, double avgRating, Double growthPct) {
        assertEquals(genre, row.getString("genre"));
        assertEquals(year, ((Number) row.get("year")).intValue());
        assertEquals(ratings, ((Number) row.get("ratings")).longValue());
        assertEquals(avgRating, ((Number) row.get("avgRating")).doubleValue(), 1e-9);
        if (growthPct == null) {
            assertNull(row.get("growthPct"));
        } else {
            assertEquals(growthPct, ((Number) row.get("growthPct")).doubleValue(), 1e-9);
        }
    }

    private static int indexOfStage(List<Document> pipeline, String operator) {
        return indexOfMatchingStage(pipeline, stage -> stage.containsKey(operator));
    }

    private static int indexOfMatchingStage(List<Document> pipeline, Predicate<Document> matcher) {
        for (int i = 0; i < pipeline.size(); i++) {
            if (matcher.test(pipeline.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
