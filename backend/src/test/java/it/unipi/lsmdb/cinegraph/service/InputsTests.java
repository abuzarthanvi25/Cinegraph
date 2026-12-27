package it.unipi.lsmdb.cinegraph.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InputsTests {

    @Test
    void validatesPaginationSkipAndLimit() {
        assertEquals(0, Inputs.skip(0, 20));
        assertEquals(40, Inputs.skip(2, 20));
        assertEquals(100, Inputs.limit(100));

        assertThrows(IllegalArgumentException.class, () -> Inputs.skip(-1, 20));
        assertThrows(IllegalArgumentException.class, () -> Inputs.skip(0, 0));
        assertThrows(IllegalArgumentException.class, () -> Inputs.skip(0, 101));
        assertThrows(IllegalArgumentException.class, () -> Inputs.skip(Integer.MAX_VALUE, 2));
        assertThrows(IllegalArgumentException.class, () -> Inputs.limit(0));
        assertThrows(IllegalArgumentException.class, () -> Inputs.limit(101));
    }

    @Test
    void validatesYearRange() {
        assertDoesNotThrow(() -> Inputs.range(2000, 2026));
        assertDoesNotThrow(() -> Inputs.range(1800, 2100));

        assertThrows(IllegalArgumentException.class, () -> Inputs.range(1799, 2000));
        assertThrows(IllegalArgumentException.class, () -> Inputs.range(2000, 2101));
        assertThrows(IllegalArgumentException.class, () -> Inputs.range(2025, 2020));
    }

    @Test
    void validatesHalfStarRatings() {
        assertEquals(0.5, Inputs.rating(0.5));
        assertEquals(3.0, Inputs.rating(3.0));
        assertEquals(4.5, Inputs.rating(4.5));
        assertEquals(5.0, Inputs.rating(5.0));

        assertThrows(IllegalArgumentException.class, () -> Inputs.rating(0.0));
        assertThrows(IllegalArgumentException.class, () -> Inputs.rating(4.3));
        assertThrows(IllegalArgumentException.class, () -> Inputs.rating(5.5));
        assertThrows(IllegalArgumentException.class, () -> Inputs.rating(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Inputs.rating(Double.POSITIVE_INFINITY));
    }
}
