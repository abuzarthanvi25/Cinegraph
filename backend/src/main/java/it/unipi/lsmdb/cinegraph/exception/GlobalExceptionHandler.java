package it.unipi.lsmdb.cinegraph.exception;

import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteException;
import lombok.extern.slf4j.Slf4j;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

// Catches exceptions thrown by any controller and turns them into { status, error } JSON.
@Slf4j                   // Lombok: adds a "log" field for logging
@RestControllerAdvice    // Applies the @ExceptionHandler methods below to every controller
public class GlobalExceptionHandler {

    private static final int MONGO_DUPLICATE_KEY_CODE = 11000;

    // A service reported that the requested resource does not exist -> 404
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NotFoundException ex) {
        return build(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    // No endpoint or static file matches the URL -> 404 (instead of falling into the 500 handler)
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException ex) {
        return build(HttpStatus.NOT_FOUND, "Resource not found");
    }

    // A @Valid request body failed validation -> 400, listing the invalid fields
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .reduce((a, b) -> a + "; " + b)
                .orElse("Invalid request");
        return build(HttpStatus.BAD_REQUEST, message);
    }

    // Service-level input checks (Inputs.java, domain rules) -> 400
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleBadInput(IllegalArgumentException ex) {
        return build(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    // Broken JSON body, wrong path/query parameter type, or missing required query parameter -> 400
    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<ErrorResponse> handleMalformedRequest(Exception ex) {
        return build(HttpStatus.BAD_REQUEST, "Malformed request");
    }

    // Explicit HTTP status thrown by a service (e.g. 401 on bad login) -> preserve status and message
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatus(ResponseStatusException ex) {
        int code = ex.getStatusCode().value();
        String reason = ex.getReason() != null ? ex.getReason() : HttpStatus.valueOf(code).getReasonPhrase();
        return ResponseEntity.status(ex.getStatusCode()).body(new ErrorResponse(code, reason));
    }

    // MongoDB unique index violation (e.g. duplicate username or imdbId) -> 409 Conflict
    @ExceptionHandler({DuplicateKeyException.class, MongoWriteException.class})
    public ResponseEntity<ErrorResponse> handleDuplicateKey(Exception ex) {
        if (ex instanceof MongoWriteException write && write.getError().getCode() != MONGO_DUPLICATE_KEY_CODE) {
            return handleUnexpected(ex);
        }
        return build(HttpStatus.CONFLICT, "Unique value already exists");
    }

    // MongoDB timeout or Neo4j unreachable -> 503 Service Unavailable
    @ExceptionHandler({ServiceUnavailableException.class, MongoTimeoutException.class})
    public ResponseEntity<ErrorResponse> handleDatabaseUnavailable(Exception ex) {
        return build(HttpStatus.SERVICE_UNAVAILABLE, "Database temporarily unavailable");
    }

    // Anything unexpected -> 500. Log the details, but do not leak them to the client.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(status.value(), message));
    }
}
