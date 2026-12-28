package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class CffMatrixTest {

    @Test
    void transformsPoints() {
        CffMatrix matrix = new CffMatrix(2, 3, 5, 7, 11, 13);
        assertEquals(2 * 100 + 5 * 10 + 11, matrix.x(100, 10));
        assertEquals(3 * 100 + 7 * 10 + 13, matrix.y(100, 10));
    }

    @Test
    void combinesTransformationsInOrder() {
        CffMatrix first = new CffMatrix(2, 3, 5, 7, 11, 13);
        CffMatrix second = new CffMatrix(-1, 4, 6, -2, 8, 9);
        CffMatrix both = first.then(second);
        assertEquals(second.x(first.x(17, 19), first.y(17, 19)), both.x(17, 19));
        assertEquals(second.y(first.x(17, 19), first.y(17, 19)), both.y(17, 19));
    }

    @Test
    void scalesEverythingIncludingTheTranslation() {
        CffMatrix matrix = new CffMatrix(2, 3, 5, 7, 11, 13);
        assertEquals(new CffMatrix(20, 30, 50, 70, 110, 130), matrix.scale(10));
        assertEquals(new CffMatrix(1, 0, 0, 1, 0, 0), CffMatrix.DEFAULT.scale(1000)); // exactly
    }

    @ParameterizedTest
    @CsvSource({
            "0.001, 0, 0, 0.001, true",
            "-0.001, 0, 0, 0.001, true", // mirrored
            "0, 0.001, -0.001, 0, true", // rotated
            "0.001, 0, 0.0003, 0.001, true",
            "1e-300, 0, 0, 1e-300, true", // the determinant would underflow
            "1e300, 0, 0, 1e300, true", // or overflow
            "1e-300, 0, 0, 1e300, true", // normalizing by the largest entry would lose the smallest
            "1, 3, 15, 45, false", // normalizing by 45 would make the products differ by rounding
            "0, 0, 0, 0, false",
            "0.001, 0, 0, 0, false",
            "0, 0, 0, 0.001, false",
            "0.001, 0.002, 0.002, 0.004, false",
            "1e300, 1e300, 1e300, 1e300, false",
            "1e-300, 1e-300, 1e-300, 1e-300, false",
    })
    void detectsMatricesWithoutAnInverse(double a, double b, double c, double d, boolean expected) {
        assertEquals(expected, new CffMatrix(a, b, c, d, 5, 6).isInvertible());
    }
}
