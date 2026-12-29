package it.unipi.lsmdb.cinegraph.dto;

// Response DTOs for the four analyst MongoDB aggregations (Queries A-D).
// Each record defines the exact JSON shape returned by /api/insights/*.
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    // Query A (GET /api/insights/demand-trend): ratings and YoY growth per genre and calendar year.
    // growthPct is nullable when the exact previous calendar year has no recorded ratings.
    public record Trend(
            String genre,
            int year,
            long ratings,
            double avgRating,
            Double growthPct) {
    }

    // Query B (GET /api/insights/supply-gap): title supply vs. rating activity per genre.
    // avgRating is a weighted average and is nullable when matching titles have zero ratings.
    public record Supply(
            String genre,
            long titles,
            long ratings,
            double ratingsPerTitle,
            Double avgRating) {
    }

    // Query C (GET /api/insights/under-discovered): high-lift titles with low IMDb vote counts.
    public record Discovery(
            int id,
            String title,
            double avgRating,
            long ratings,
            long imdbVotes,
            double genreAverage,
            double lift) {
    }

    // Query D (GET /api/insights/talent): actor or director performance across credited films.
    // avgRating is a weighted average and is nullable when the person's films have zero ratings.
    public record Talent(
            String id,
            String name,
            long films,
            long ratings,
            Double avgRating) {
    }
}
