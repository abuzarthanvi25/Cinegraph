package it.unipi.lsmdb.cinegraph.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

// Catches exceptions thrown by any controller and turns them into { status, error } JSON.
@Slf4j                   // Lombok: adds a "log" field for logging
@RestControllerAdvice    // applies the @ExceptionHandler methods below to every controller
public class GlobalExceptionHandler {

    // A service said the resource does not exist -> 404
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

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> badInput(IllegalArgumentException ex) {
        return build(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler({org.neo4j.driver.exceptions.ServiceUnavailableException.class,
                        com.mongodb.MongoTimeoutException.class})
    public ResponseEntity<ErrorResponse> unavailable(Exception ex) {
        return build(HttpStatus.SERVICE_UNAVAILABLE, "Database temporarily unavailable");
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> status(org.springframework.web.server.ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(new ErrorResponse(ex.getStatusCode().value(),ex.getReason()));
    }

    @ExceptionHandler({org.springframework.dao.DuplicateKeyException.class,com.mongodb.MongoWriteException.class})
    public ResponseEntity<ErrorResponse> duplicate(Exception ex) {
        if(ex instanceof com.mongodb.MongoWriteException write && write.getError().getCode()!=11000)
            return handleUnexpected(ex);
        return build(HttpStatus.CONFLICT,"Unique value already exists");
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
                       org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
                       org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<ErrorResponse> malformed(Exception ex) {
        return build(HttpStatus.BAD_REQUEST,"Malformed request");
    }

    // Anything unexpected -> 500. Log the details, but don't leak them to the client.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(status.value(), message));
    }
}
