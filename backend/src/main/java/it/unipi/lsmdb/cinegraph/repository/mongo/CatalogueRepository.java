package it.unipi.lsmdb.cinegraph.repository.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import it.unipi.lsmdb.cinegraph.dto.CatalogueDtos.MovieFilter;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.gte;
import static com.mongodb.client.model.Filters.lte;
import static com.mongodb.client.model.Filters.text;
import static com.mongodb.client.model.Projections.exclude;
import static com.mongodb.client.model.Sorts.ascending;
import static com.mongodb.client.model.Sorts.descending;
import static com.mongodb.client.model.Sorts.orderBy;

// Reads the movies and people collections. Each method queries a single collection.
@Repository
public class CatalogueRepository {

    private final MongoTemplate mongo;

    public CatalogueRepository(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    public List<Document> findMovies(MovieFilter filter, int skip, int limit) {
        List<Bson> conditions = new ArrayList<>();
        if (hasText(filter.query())) {
            conditions.add(text(filter.query()));
        }
        if (hasText(filter.genre())) {
            conditions.add(eq("genres", filter.genre()));
        }
        if (filter.yearFrom() != null) {
            conditions.add(gte("releaseYear", filter.yearFrom()));
        }
        if (filter.yearTo() != null) {
            conditions.add(lte("releaseYear", filter.yearTo()));
        }
        if (filter.minRatings() > 0) {
            conditions.add(gte("ratingStats.count", filter.minRatings()));
        }
        if (hasText(filter.personId())) {
            conditions.add(eq("movieRoles.personId", filter.personId()));
        }
        Bson where = conditions.isEmpty() ? new Document() : and(conditions);

        // The list view does not need the cast, so leave it out of the result.
        return movies().find(where)
                .projection(exclude("movieRoles"))
                .sort(movieOrder(filter.sort()))
                .skip(skip)
                .limit(limit)
                .into(new ArrayList<>());
    }

    public Document findMovie(int id) {
        return movies().find(eq("_id", id)).first();
    }

    public List<Document> findPeople(String query, int skip, int limit) {
        if (!hasText(query)) {
            return people().find()
                    .sort(orderBy(ascending("name"), ascending("_id")))
                    .skip(skip)
                    .limit(limit)
                    .into(new ArrayList<>());
        }
        // With a search term, best text matches first (e.g. "tom hanks"), then by name.
        return people().find(text(query))
                .projection(Projections.metaTextScore("score"))
                .sort(orderBy(Sorts.metaTextScore("score"), ascending("name"), ascending("_id")))
                .skip(skip)
                .limit(limit)
                .into(new ArrayList<>());
    }

    public Document findPerson(String id) {
        return people().find(eq("_id", id)).first();
    }

    // _id is added as a tie-breaker so paging stays stable.
    private static Bson movieOrder(String sort) {
        return switch (sort) {
            case "title" -> orderBy(ascending("title"), ascending("_id"));
            case "year" -> orderBy(descending("releaseYear"), ascending("_id"));
            case "rating" -> orderBy(descending("ratingStats.avg"), ascending("_id"));
            default -> orderBy(descending("ratingStats.count"), ascending("_id"));
        };
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private MongoCollection<Document> movies() {
        return mongo.getCollection("movies").withReadPreference(com.mongodb.ReadPreference.nearest());
    }

    private MongoCollection<Document> people() {
        return mongo.getCollection("people").withReadPreference(com.mongodb.ReadPreference.nearest());
    }
}
