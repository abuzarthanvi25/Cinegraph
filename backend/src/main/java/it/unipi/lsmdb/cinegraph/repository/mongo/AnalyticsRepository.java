package it.unipi.lsmdb.cinegraph.repository.mongo;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Repository
public class AnalyticsRepository {
    private final MongoTemplate mongo;
    public AnalyticsRepository(MongoTemplate mongo) { this.mongo = mongo; }
    private static Document d(String json) { return Document.parse(json); }
    private static Document match(Document filter) { return new Document("$match",filter); }
    private static Date year(int year) { return Date.from(LocalDate.of(year,1,1).atStartOfDay().toInstant(ZoneOffset.UTC)); }
    private List<Document> run(String collection,List<Document> pipeline) {
        return mongo.getCollection(collection).aggregate(pipeline).allowDiskUse(true).maxTime(60,TimeUnit.SECONDS).into(new ArrayList<>());
    }
    // A: exact previous calendar year, not previous available observation.
    public List<Document> trend(List<String> genres,int from,int to) {
        Document date = new Document("$gte",year(from-1)).append("$lt",year(to+1));
        Document filter = new Document("ratedAt",date);
        if (!genres.isEmpty()) filter.append("genres",new Document("$in",genres));
        List<Document> p = new ArrayList<>(List.of(match(filter),d("{'$unwind':'$genres'}")));
        if (!genres.isEmpty()) p.add(match(new Document("genres",new Document("$in",genres))));
        p.addAll(List.of(
            d("{'$group':{'_id':{'genre':'$genres','year':{'$year':'$ratedAt'}},'ratings':{'$sum':1},'avgRating':{'$avg':'$rating'}}}"),
            d("{'$project':{'_id':0,'genre':'$_id.genre','year':'$_id.year','ratings':1,'avgRating':1}}"),
            d("{'$setWindowFields':{'partitionBy':'$genre','sortBy':{'year':1},'output':{'previousRatings':{'$sum':'$ratings','window':{'range':[-1,-1]}}}}}"),
            d("{'$set':{'growthPct':{'$cond':[{'$gt':['$previousRatings',0]},{'$multiply':[100,{'$divide':[{'$subtract':['$ratings','$previousRatings']},'$previousRatings']}]},null]}}}"),
            match(new Document("year",new Document("$gte",from))),
            d("{'$sort':{'genre':1,'year':1}}")));
        return run("ratings",p);
    }
    // B: rating activity per available title, including zero-rating titles.
    public List<Document> supply(int from,int to,int minTitles) {
        return run("movies",List.of(match(new Document("releaseYear",new Document("$gte",from).append("$lte",to))),
            d("{'$unwind':'$genres'}"),
            d("{'$group':{'_id':'$genres','titles':{'$sum':1},'ratings':{'$sum':'$ratingStats.count'},'total':{'$sum':'$ratingStats.sum'}}}"),
            match(new Document("titles",new Document("$gte",minTitles))),
            d("{'$project':{'_id':0,'genre':'$_id','titles':1,'ratings':1,'ratingsPerTitle':{'$divide':['$ratings','$titles']},'avgRating':{'$cond':[{'$gt':['$ratings',0]},{'$divide':['$total','$ratings']},null]}}}"),
            d("{'$sort':{'ratingsPerTitle':-1,'genre':1}}")));
    }
    // C: weighted baseline across eligible films before filtering by IMDb votes.
    public List<Document> underDiscovered(String genre,int minRatings,long maxVotes,int limit) {
        return run("movies",List.of(match(new Document("genres",genre).append("ratingStats.count",new Document("$gte",minRatings))),
            d("{'$setWindowFields':{'output':{'genreSum':{'$sum':'$ratingStats.sum','window':{'documents':['unbounded','unbounded']}},'genreCount':{'$sum':'$ratingStats.count','window':{'documents':['unbounded','unbounded']}}}}}"),
            match(new Document("imdbVotes",new Document("$type","number").append("$lte",maxVotes))),
            d("{'$set':{'genreAverage':{'$divide':['$genreSum','$genreCount']}}}"),
            d("{'$set':{'lift':{'$subtract':['$ratingStats.avg','$genreAverage']}}}"),match(new Document("lift",new Document("$gt",0))),
            d("{'$sort':{'lift':-1,'_id':1}}"),new Document("$limit",limit),
            d("{'$project':{'_id':0,'id':'$_id','title':1,'avgRating':'$ratingStats.avg','ratings':'$ratingStats.count','imdbVotes':1,'genreAverage':1,'lift':1}}")));
    }
    // D: one retained principal credit per (person,movie,role).
    public List<Document> talent(String role,String genre,int yearFrom,int minFilms,int limit) {
        Document filter = new Document("releaseYear",new Document("$gte",yearFrom)).append("movieRoles.roleType",role);
        if (genre != null && !genre.isBlank()) filter.append("genres",genre);
        return run("movies",List.of(match(filter),d("{'$unwind':'$movieRoles'}"),match(new Document("movieRoles.roleType",role)),
            d("{'$group':{'_id':'$movieRoles.personId','name':{'$first':'$movieRoles.name'},'films':{'$sum':1},'ratings':{'$sum':'$ratingStats.count'},'total':{'$sum':'$ratingStats.sum'}}}"),
            match(new Document("films",new Document("$gte",minFilms))),
            d("{'$project':{'_id':0,'id':'$_id','name':1,'films':1,'ratings':1,'avgRating':{'$cond':[{'$gt':['$ratings',0]},{'$divide':['$total','$ratings']},null]}}}"),
            d("{'$sort':{'ratings':-1,'id':1}}"),new Document("$limit",limit)));
    }
}
