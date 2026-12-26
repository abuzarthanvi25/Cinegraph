package it.unipi.lsmdb.cinegraph.service;
import it.unipi.lsmdb.cinegraph.dto.AnalyticsDtos.*;
import it.unipi.lsmdb.cinegraph.repository.mongo.AnalyticsRepository;
import org.springframework.stereotype.Service;
import org.bson.Document;
import java.util.List;

@Service
public class AnalyticsService {
    private final AnalyticsRepository repo;
    public AnalyticsService(AnalyticsRepository repo) { this.repo=repo; }
    private static long n(Document d,String k) { return ((Number)d.get(k)).longValue(); }
    private static Double v(Document d,String k) { return d.get(k)==null?null:((Number)d.get(k)).doubleValue(); }
    public List<Trend> trend(List<String> genres,int from,int to) {
        Inputs.range(from,to);
        if (genres.size()>30) throw new IllegalArgumentException("Too many genres");
        return repo.trend(genres,from,to).stream().map(d->new Trend(d.getString("genre"),d.getInteger("year"),n(d,"ratings"),v(d,"avgRating"),v(d,"growthPct"))).toList();
    }
    public List<Supply> supply(int from,int to,int minTitles) {
        Inputs.range(from,to);
        if(minTitles<1) throw new IllegalArgumentException("minTitles must be positive");
        return repo.supply(from,to,minTitles).stream().map(d->new Supply(d.getString("genre"),n(d,"titles"),n(d,"ratings"),v(d,"ratingsPerTitle"),v(d,"avgRating"))).toList();
    }
    public List<Discovery> discovery(String genre,int minRatings,long maxVotes,int limit) {
        if(genre.isBlank()||minRatings<1||maxVotes<0) throw new IllegalArgumentException("Invalid discovery filters");
        return repo.underDiscovered(genre,minRatings,maxVotes,Inputs.limit(limit)).stream().map(d->new Discovery(d.getInteger("id"),d.getString("title"),v(d,"avgRating"),n(d,"ratings"),n(d,"imdbVotes"),v(d,"genreAverage"),v(d,"lift"))).toList();
    }
    public List<Talent> talent(String role,String genre,int from,int minFilms,int limit) {
        Inputs.range(from,2100);
        if(!List.of("ACTOR","DIRECTOR").contains(role)||minFilms<1) throw new IllegalArgumentException("Invalid talent filters");
        return repo.talent(role,genre,from,minFilms,Inputs.limit(limit)).stream().map(d->new Talent(d.getString("id"),d.getString("name"),n(d,"films"),n(d,"ratings"),v(d,"avgRating"))).toList();
    }
}
