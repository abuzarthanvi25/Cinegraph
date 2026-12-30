package it.unipi.lsmdb.cinegraph.dto;

public final class GraphDtos {

    private GraphDtos() {
    }

    // A movie returned by a graph query. score is the number of viewers behind it (0 for the watchlist).
    public record RelatedMovie(int id, String title, Integer year, long score) {
    }

    // A casting suggestion: an actor linked to the director's regular cast.
    public record Casting(String id, String name, long sharedCollaborators) {
    }

    public record WatchStatus(boolean watchlisted) {
    }
}
