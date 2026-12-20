package it.unipi.lsmdb.cinegraph.exception;

// Throw from a service when a requested resource does not exist.
// GlobalExceptionHandler turns it into a 404 response.
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
