package it.unipi.lsmdb.cinegraph.exception;

import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.WriteError;
import org.bson.BsonDocument;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTests {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsKnownExceptionsToExpectedStatusCodes() {
        var notFound = handler.handleNotFound(new NotFoundException("Movie not found"));
        assertEquals(404, notFound.getStatusCode().value());
        assertEquals("Movie not found", notFound.getBody().error());

        var badInput = handler.handleBadInput(new IllegalArgumentException("Invalid year range"));
        assertEquals(400, badInput.getStatusCode().value());
        assertEquals("Invalid year range", badInput.getBody().error());

        var status = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));
        assertEquals(401, status.getStatusCode().value());
        assertEquals("Invalid credentials", status.getBody().error());

        var duplicateSpring = handler.handleDuplicateKey(new DuplicateKeyException("dup"));
        assertEquals(409, duplicateSpring.getStatusCode().value());

        var duplicateMongo = handler.handleDuplicateKey(new MongoWriteException(
                new WriteError(11000, "E11000", new BsonDocument()), new ServerAddress()));
        assertEquals(409, duplicateMongo.getStatusCode().value());

        var otherMongoWrite = handler.handleDuplicateKey(new MongoWriteException(
                new WriteError(50, "MaxTimeMSExpired", new BsonDocument()), new ServerAddress()));
        assertEquals(500, otherMongoWrite.getStatusCode().value());

        var mongoDown = handler.handleDatabaseUnavailable(new MongoTimeoutException("timeout"));
        assertEquals(503, mongoDown.getStatusCode().value());

        var neoDown = handler.handleDatabaseUnavailable(new ServiceUnavailableException("down"));
        assertEquals(503, neoDown.getStatusCode().value());
    }
}
