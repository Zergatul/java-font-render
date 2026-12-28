package com.zergatul.font.ttf;

import java.math.BigDecimal;

/**
 * Transformation from the units of a charstring to text space, where 1 is the size of an em. The new coordinates are
 * {@code a * x + c * y + tx} and {@code b * x + d * y + ty}.
 */
record CffMatrix(double a, double b, double c, double d, double tx, double ty) {

    static final CffMatrix DEFAULT = new CffMatrix(0.001, 0, 0, 0.001, 0, 0);

    /** Returns the transformation that applies this one first and then the other one. */
    CffMatrix then(CffMatrix other) {
        return new CffMatrix(
                a * other.a + b * other.c, a * other.b + b * other.d,
                c * other.a + d * other.c, c * other.b + d * other.d,
                tx * other.a + ty * other.c + other.tx, tx * other.b + ty * other.d + other.ty);
    }

    /** Returns the transformation that multiplies the new coordinates by a factor afterwards. */
    CffMatrix scale(double factor) {
        return new CffMatrix(a * factor, b * factor, c * factor, d * factor, tx * factor, ty * factor);
    }

    double x(double x, double y) {
        return a * x + c * y + tx;
    }

    double y(double x, double y) {
        return b * x + d * y + ty;
    }

    /** Tells whether shapes keep an area, unlike with a matrix that maps everything to a line or a point. */
    boolean isInvertible() {
        if (a * d != b * c) {
            return true;
        }
        // Equal rounded products can hide a difference, including when both overflow or underflow.
        // Compare the exact products of the stored doubles only in this case.
        return new BigDecimal(a).multiply(new BigDecimal(d))
                .compareTo(new BigDecimal(b).multiply(new BigDecimal(c))) != 0;
    }

    boolean isFinite() {
        return Double.isFinite(a) && Double.isFinite(b) && Double.isFinite(c) && Double.isFinite(d)
                && Double.isFinite(tx) && Double.isFinite(ty);
    }
}
