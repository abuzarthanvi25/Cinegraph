package it.unipi.lsmdb.cinegraph.service;

// Shared input validation helpers used across services.
// Invalid arguments throw IllegalArgumentException, which GlobalExceptionHandler turns into HTTP 400.
public final class Inputs {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MIN_YEAR = 1800;
    private static final int MAX_YEAR = 2100;
    private static final double MIN_RATING = 0.5;
    private static final double MAX_RATING = 5.0;

    private Inputs() {
    }

    // Validates pagination parameters and computes the number of rows to skip.
    public static int skip(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid pagination (size must be 1-100)");
        }
        return page * size;
    }

    // Validates a result-set limit (1 to 100).
    public static int limit(int size) {
        skip(0, size);
        return size;
    }

    // Validates an inclusive release/rating year window.
    public static void range(int from, int to) {
        if (from < MIN_YEAR || to > MAX_YEAR || from > to) {
            throw new IllegalArgumentException("Invalid year range");
        }
    }

    // Validates a MovieLens-style rating: 0.5 to 5.0 in half-star increments.
    public static double rating(double value) {
        if (!Double.isFinite(value)
                || value < MIN_RATING
                || value > MAX_RATING
                || value * 2 != Math.rint(value * 2)) {
            throw new IllegalArgumentException("Rating must be 0.5-5 in half-star steps");
        }
        return value;
    }
}
