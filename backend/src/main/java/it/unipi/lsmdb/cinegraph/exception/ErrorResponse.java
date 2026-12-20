package it.unipi.lsmdb.cinegraph.exception;

// The JSON body of every error response: { "status": 404, "error": "Movie not found" }.
// A record is a short immutable class: Java generates the constructor, getters, equals and toString.
public record ErrorResponse(int status, String error) {
}
