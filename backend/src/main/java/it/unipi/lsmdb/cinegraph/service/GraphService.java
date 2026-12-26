package it.unipi.lsmdb.cinegraph.service;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.*;
import it.unipi.lsmdb.cinegraph.repository.neo4j.GraphRepository;
import it.unipi.lsmdb.cinegraph.exception.NotFoundException;
import org.neo4j.driver.Record;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class GraphService {
    private final GraphRepository repo;
    public GraphService(GraphRepository repo) { this.repo=repo; }
    private List<RelatedMovie> movies(List<Record> rows) {
        return rows.stream().map(r->new RelatedMovie(r.get("id").asInt(),r.get("title").asString(),r.get("score").asLong())).toList();
    }
    public List<RelatedMovie> alsoLiked(int id,int limit) { return movies(repo.alsoLiked(id,Inputs.limit(limit))); }
    public List<RelatedMovie> recommendations(String userId,int limit) { return movies(repo.recommendations(userId,Inputs.limit(limit))); }
    public List<RelatedMovie> watchlist(String userId,int page,int size) { return movies(repo.watchlist(userId,Inputs.skip(page,size),size)); }
    public void watch(String userId,int movieId,boolean add) {
        if(!repo.watch(userId,movieId,add)) throw new NotFoundException("User or movie not yet available in graph");
    }
    public List<Casting> casting(String directorId,int minShared,int limit) {
        if(minShared<1) throw new IllegalArgumentException("minShared must be positive");
        return repo.casting(directorId,minShared,Inputs.limit(limit)).stream().map(r->new Casting(r.get("id").asString(),r.get("name").asString(),r.get("sharedCollaborators").asLong())).toList();
    }
}
