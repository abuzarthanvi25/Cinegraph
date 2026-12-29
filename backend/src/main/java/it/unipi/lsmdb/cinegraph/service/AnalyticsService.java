package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Discovery;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Supply;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Talent;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.Trend;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import org.bson.Document;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

// Business logic for analyst insights (Queries A-D): validates query parameters
// and maps MongoDB aggregation Documents into AnalyticsDtos records.
@Service // Marks this class as a Spring-managed service bean
public class AnalyticsService {

    private static final int MAX_GENRES = 30;
    private static final int MAX_YEAR = 2100;
    private static final List<String> ALLOWED_ROLES = List.of("ACTOR", "DIRECTOR");

    private final AnalyticsRepository repository;

    public AnalyticsService(AnalyticsRepository repository) {
        this.repository = repository;
    }

    // Query A: genre demand trend over calendar years. Empty or null genres means all genres.
    public List<Trend> trend(List<String> genres, int from, int to) {
        Inputs.range(from, to);
        List<String> cleanedGenres = cleanGenres(genres);
        if (cleanedGenres.size() > MAX_GENRES) {
            throw new IllegalArgumentException("Too many genres (max " + MAX_GENRES + ")");
        }
        return repository.trend(cleanedGenres, from, to).stream()
                .map(AnalyticsService::toTrend)
                .toList();
    }

    // Query B: title supply vs. rating activity per genre for a release-year range.
    public List<Supply> supply(int from, int to, int minTitles) {
        Inputs.range(from, to);
        if (minTitles < 1) {
            throw new IllegalArgumentException("minTitles must be positive");
        }
        return repository.supply(from, to, minTitles).stream()
                .map(AnalyticsService::toSupply)
                .toList();
    }

    // Query C: titles rated above their weighted genre average with low IMDb vote counts.
    public List<Discovery> discovery(String genre, int minRatings, long maxVotes, int limit) {
        if (genre == null || genre.isBlank()) {
            throw new IllegalArgumentException("genre is required");
        }
        if (minRatings < 1) {
            throw new IllegalArgumentException("minRatings must be positive");
        }
        if (maxVotes < 0) {
            throw new IllegalArgumentException("maxVotes must be non-negative");
        }
        int safeLimit = Inputs.limit(limit);
        return repository.underDiscovered(genre.trim(), minRatings, maxVotes, safeLimit).stream()
                .map(AnalyticsService::toDiscovery)
                .toList();
    }

    // Query D: actor or director ranking by ratings drawn and weighted average.
    public List<Talent> talent(String role, String genre, int from, int minFilms, int limit) {
        Inputs.range(from, MAX_YEAR);
        if (role == null || !ALLOWED_ROLES.contains(role)) {
            throw new IllegalArgumentException("role must be one of " + ALLOWED_ROLES);
        }
        if (minFilms < 1) {
            throw new IllegalArgumentException("minFilms must be positive");
        }
        int safeLimit = Inputs.limit(limit);
        String cleanGenre = (genre == null || genre.isBlank()) ? null : genre.trim();
        return repository.talent(role, cleanGenre, from, minFilms, safeLimit).stream()
                .map(AnalyticsService::toTalent)
                .toList();
    }

    private static List<String> cleanGenres(List<String> genres) {
        if (genres == null || genres.isEmpty()) {
            return List.of();
        }
        return genres.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(g -> !g.isEmpty())
                .distinct()
                .toList();
    }

    private static Trend toTrend(Document doc) {
        return new Trend(
                doc.getString("genre"),
                requireInt(doc, "year"),
                requireLong(doc, "ratings"),
                requireDouble(doc, "avgRating"),
                asDouble(doc.get("growthPct")));
    }

    private static Supply toSupply(Document doc) {
        return new Supply(
                doc.getString("genre"),
                requireLong(doc, "titles"),
                requireLong(doc, "ratings"),
                requireDouble(doc, "ratingsPerTitle"),
                asDouble(doc.get("avgRating")));
    }

    private static Discovery toDiscovery(Document doc) {
        return new Discovery(
                requireInt(doc, "id"),
                doc.getString("title"),
                requireDouble(doc, "avgRating"),
                requireLong(doc, "ratings"),
                requireLong(doc, "imdbVotes"),
                requireDouble(doc, "genreAverage"),
                requireDouble(doc, "lift"));
    }

    private static Talent toTalent(Document doc) {
        return new Talent(
                doc.getString("id"),
                doc.getString("name"),
                requireLong(doc, "films"),
                requireLong(doc, "ratings"),
                asDouble(doc.get("avgRating")));
    }

    // MongoDB aggregations may return Integer, Long, or Double depending on stage expressions.
    private static int requireInt(Document doc, String field) {
        Number value = requireNumber(doc, field);
        return value.intValue();
    }

    private static long requireLong(Document doc, String field) {
        Number value = requireNumber(doc, field);
        return value.longValue();
    }

    private static double requireDouble(Document doc, String field) {
        Number value = requireNumber(doc, field);
        return value.doubleValue();
    }

    private static Double asDouble(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static Number requireNumber(Document doc, String field) {
        Object value = doc.get(field);
        if (!(value instanceof Number number)) {
            throw new IllegalStateException("Expected numeric field '" + field + "' in aggregation result");
        }
        return number;
    }
}
