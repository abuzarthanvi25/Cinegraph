package it.unipi.lsmdb.cinegraph.dto;

import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.*;
import java.util.List;

public final class AdminDtos {
    private AdminDtos() {}
    public record Credit(String personId,String roleType) {}
    public record MovieInput(String title,Integer releaseYear,Integer runtimeMinutes,List<String> genres,
                            String imdbId,Double imdbRating,Long imdbVotes,List<Credit> movieRoles) {}
    public record PersonInput(String name,Integer birthYear,Integer deathYear) {}
    public record MovieResult(Movie movie,boolean graphPending) {}
    public record PersonResult(Person person,boolean graphPending) {}
    public record RoleInput(String role) {}
    public record Health(boolean mongo,boolean neo4j,String primary,List<String> members,Long pendingSync) {}
    public record Refresh(long sourceRows,long modifiedMovies) {}
}
