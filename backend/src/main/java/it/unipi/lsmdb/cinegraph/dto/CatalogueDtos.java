package it.unipi.lsmdb.cinegraph.dto;

import java.util.List;

public final class CatalogueDtos {

    private CatalogueDtos() {
    }

    // Query parameters of GET /api/movies.
    public record MovieFilter(
            String query,
            String genre,
            Integer yearFrom,
            Integer yearTo,
            long minRatings,
            String personId,
            String sort) {
    }

    public record Stats(long count, double sum, Double avg) {
    }

    public record Role(String personId, String name, String roleType) {
    }

    public record KnownFor(int movieId, String title) {
    }

    public record Movie(
            int id,
            String title,
            Integer releaseYear,
            Integer runtimeMinutes,
            List<String> genres,
            String imdbId,
            Double imdbRating,
            Long imdbVotes,
            Stats ratingStats,
            List<Role> movieRoles) {
    }

    public record Person(String id, String name, Integer birthYear, Integer deathYear, List<KnownFor> knownFor) {
    }
}
