package it.unipi.lsmdb.cinegraph.service;

public final class Inputs {
    private Inputs() {}
    public static int skip(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long)page * size > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid pagination (size must be 1–100)");
        return page * size;
    }
    public static int limit(int size) { skip(0, size); return size; }
    public static void range(int from, int to) {
        if (from < 1800 || to > 2100 || from > to) throw new IllegalArgumentException("Invalid year range");
    }
    public static double rating(double value) {
        if (!Double.isFinite(value) || value < .5 || value > 5 || value * 2 != Math.rint(value * 2))
            throw new IllegalArgumentException("Rating must be 0.5–5 in half-star steps");
        return value;
    }
}
