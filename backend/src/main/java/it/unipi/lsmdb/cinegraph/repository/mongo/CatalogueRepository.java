package it.unipi.lsmdb.cinegraph.repository.mongo;

import com.mongodb.client.MongoCollection;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;
import java.util.ArrayList;
import java.util.List;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Sorts.*;
import static com.mongodb.client.model.Projections.*;
import org.bson.conversions.Bson;

@Repository
public class CatalogueRepository {
    private final MongoTemplate mongo;
    public CatalogueRepository(MongoTemplate mongo) { this.mongo = mongo; }
    private MongoCollection<Document> collection(String name) { return mongo.getCollection(name); }

    public List<Document> movies(String q, String genre, Integer from, Integer to, long minRatings,
                                 String personId, String sort, int skip, int size) {
        List<Bson> filters = new ArrayList<>();
        if (q != null && !q.isBlank()) filters.add(text(q));
        if (genre != null && !genre.isBlank()) filters.add(eq("genres", genre));
        if (from != null) filters.add(gte("releaseYear", from));
        if (to != null) filters.add(lte("releaseYear", to));
        if (minRatings > 0) filters.add(gte("ratingStats.count", minRatings));
        if (personId != null && !personId.isBlank()) filters.add(eq("movieRoles.personId", personId));
        Bson order = switch (sort) {
            case "title" -> orderBy(ascending("title"), ascending("_id"));
            case "year" -> orderBy(descending("releaseYear"), ascending("_id"));
            case "rating" -> orderBy(descending("ratingStats.avg"), ascending("_id"));
            default -> orderBy(descending("ratingStats.count"), ascending("_id"));
        };
        return collection("movies").find(filters.isEmpty() ? new Document() : and(filters))
                .projection(exclude("movieRoles")).sort(order).skip(skip).limit(size).into(new ArrayList<>());
    }

    public Document movie(int id) { return collection("movies").find(eq("_id", id)).first(); }
    public Document person(String id) { return collection("people").find(eq("_id", id)).first(); }
    public List<Document> people(String q, int skip, int size) {
        return collection("people").find(q == null || q.isBlank() ? new Document() : text(q))
                .sort(orderBy(ascending("name"), ascending("_id"))).skip(skip).limit(size).into(new ArrayList<>());
    }
}
