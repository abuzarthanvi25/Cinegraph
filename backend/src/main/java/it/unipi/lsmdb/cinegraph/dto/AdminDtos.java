package it.unipi.lsmdb.cinegraph.dto;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Movie;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.Person;

import java.util.List;

// Request and response DTOs for administrator endpoints under /api/admin/*.
// Reuses CatalogueDtos.Movie and CatalogueDtos.Person so admin responses match public read shapes.
public final class AdminDtos {

    private AdminDtos() {
    }

    // Cast or crew entry submitted when creating or editing a movie.
    public record Credit(String personId, String roleType) {
    }

    // Request body for POST /api/admin/movies and PUT /api/admin/movies/{id}.
    public record MovieInput(
            String title,
            Integer releaseYear,
            Integer runtimeMinutes,
            List<String> genres,
            String imdbId,
            Double imdbRating,
            Long imdbVotes,
            List<Credit> movieRoles) {
    }

    // Request body for PUT /api/admin/people/{id}.
    public record PersonInput(String name, Integer birthYear, Integer deathYear) {
    }

    // Response for movie create/edit; graphPending is true when Neo4j replay is still queued.
    public record MovieResult(Movie movie, boolean graphPending) {
    }

    // Response for person edit; graphPending is true when Neo4j replay is still queued.
    public record PersonResult(Person person, boolean graphPending) {
    }

    // Request body for PUT /api/admin/users/{id}/role (USER or ANALYST).
    public record RoleInput(String role) {
    }

    // Response for GET /api/admin/health; numeric counters are null if MongoDB is unreachable.
    public record Health(
            boolean mongo,
            boolean neo4j,
            String primary,
            List<String> members,
            Long pendingSync,
            Long parkedSync,
            Long pendingCascades) {
    }

    // Response for POST /api/admin/ingestions summarizing the server-configured IMDb ratings refresh.
    public record Refresh(long sourceRows, long modifiedMovies) {
    }
}
