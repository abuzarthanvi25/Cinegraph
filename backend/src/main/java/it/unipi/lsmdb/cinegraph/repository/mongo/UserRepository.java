package it.unipi.lsmdb.cinegraph.repository.mongo;

import com.mongodb.ReadPreference;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Repository;

import static com.mongodb.client.model.Filters.eq;

// Data-access component for the MongoDB "users" collection.
// Always reads from the primary so login and write-time auth checks see the latest role and account status.
@Repository
public class UserRepository {

    private final MongoTemplate mongo;

    public UserRepository(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    public Document findById(String id) {
        return mongo.getCollection("users")
                .withReadPreference(ReadPreference.primary())
                .find(eq("_id", id))
                .first();
    }

    public Document findByUsername(String username) {
        return mongo.getCollection("users")
                .withReadPreference(ReadPreference.primary())
                .find(eq("username", username))
                .first();
    }
}
