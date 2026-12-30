package it.unipi.lsmdb.cinegraph.service;

import it.unipi.lsmdb.cinegraph.dto.GraphDtos.Casting;
import it.unipi.lsmdb.cinegraph.dto.GraphDtos.RelatedMovie;
import it.unipi.lsmdb.cinegraph.dto.GraphDtos.WatchStatus;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphRepository;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

// Graph features (Graph queries 1-3, watchlist). Reads and writes Neo4j only.
@Service
public class GraphService {

    private final GraphRepository repository;

    public GraphService(GraphRepository repository) {
        this.repository = repository;
    }

    public List<RelatedMovie> alsoLiked(int movieId, int limit) {
        return toMovies(repository.alsoLiked(movieId, Inputs.limit(limit)));
    }

    public List<RelatedMovie> recommendations(String userId, int limit) {
        return toMovies(repository.recommendations(userId, Inputs.limit(limit)));
    }

    public List<Casting> casting(String directorId, int minShared, int limit) {
        if (minShared < 1) {
            throw new IllegalArgumentException("minShared must be at least 1");
        }
        return repository.casting(directorId, minShared, Inputs.limit(limit)).stream()
                .map(row -> new Casting(
                        (String) row.get("id"),
                        (String) row.get("name"),
                        ((Number) row.get("sharedCollaborators")).longValue()))
                .toList();
    }

    public List<RelatedMovie> watchlist(String userId, int page, int size) {
        return toMovies(repository.watchlist(userId, Inputs.skip(page, size), size));
    }

    public WatchStatus watchStatus(String userId, int movieId) {
        return new WatchStatus(repository.isWatchlisted(userId, movieId));
    }

    // Watchlists live only in Neo4j, so there is no outbox: if Neo4j is down the request fails.
    // A new account reaches the graph through the outbox; until then the user node is missing.
    public void watch(String userId, int movieId, boolean add) {
        if (!repository.watch(userId, movieId, add)) {
            throw new NotFoundException("User or movie not in the graph yet");
        }
    }

    private static List<RelatedMovie> toMovies(List<Map<String, Object>> rows) {
        return rows.stream().map(GraphService::toMovie).toList();
    }

    static RelatedMovie toMovie(Map<String, Object> row) {
        Number year = (Number) row.get("year");
        return new RelatedMovie(
                ((Number) row.get("id")).intValue(),
                (String) row.get("title"),
                year == null ? null : year.intValue(),
                ((Number) row.get("score")).longValue());
    }
}
