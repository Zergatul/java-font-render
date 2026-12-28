package com.zergatul.font.ttf;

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

    boolean isFinite() {
        return Double.isFinite(a) && Double.isFinite(b) && Double.isFinite(c) && Double.isFinite(d)
                && Double.isFinite(tx) && Double.isFinite(ty);
    }
}
