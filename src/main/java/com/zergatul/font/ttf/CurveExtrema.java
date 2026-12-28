package com.zergatul.font.ttf;

import java.util.List;

/**
 * Finds where a coordinate of a curve turns back. Each axis is independent of the other one, so all methods take the
 * values of a single axis, which have to be finite.
 *
 * <p>Measuring a turning point from a nearby end keeps it accurate even if the curve barely passes that end.
 * The same curve in the opposite direction turns at exactly the same coordinates.
 */
final class CurveExtrema {

    /**
     * Point at which a coordinate changes from increasing to decreasing or the other way around.
     *
     * @param t     position on the curve, from 0 at its start to 1 at its end. It is between them, but can be rounded
     *              to either one.
     * @param value coordinate at this position
     */
    record Turn(double t, double value) {}

    private CurveExtrema() {}

    /**
     * Returns the coordinate at which a quadratic curve turns back, given that its control point is beyond both of its
     * ends.
     *
     * <p>With {@code a} and {@code b} the signed offsets from the control point to the near and far ends, the curve
     * is {@code control + a(1-t)^2 + bt^2}, where t starts at the near end. It turns at {@code t = a / (a + b)}.
     * Since {@code a} and {@code b} have the same sign and are not zero, neither is their sum.
     */
    static double quadratic(double near, double far, double control) {
        double a = near - control;
        double b = far - control;
        return near - a * (a / (a + b)); // a * a could underflow
    }

    /**
     * Returns the turning points of a cubic curve in the order of the curve, of which there are up to two. Between them
     * and the ends, the coordinate only increases or only decreases, except for differences caused by rounding. Points
     * at which it stops without turning back are not included.
     *
     * <p>A single turning point is never between the coordinates of the ends. If there are two, they are at different
     * coordinates, with the first one as the maximum if the curve starts by increasing.
     */
    static List<Turn> cubic(double from, double control1, double control2, double to) {
        // Leave room for differences and distances even when the input spans the entire double range.
        double magnitude = Math.max(Math.max(Math.abs(from), Math.abs(to)),
                Math.max(Math.abs(control1), Math.abs(control2)));
        if (!Double.isFinite(magnitude)) {
            throw new IllegalArgumentException("Cubic coordinates must be finite");
        }
        if (magnitude > Double.MAX_VALUE / 2) {
            return cubic(from / 4, control1 / 4, control2 / 4, to / 4).stream()
                    .map(turn -> new Turn(turn.t, Math.clamp(turn.value * 4, -magnitude, magnitude))).toList();
        }
        // The derivative is 3(a(1-t)^2 + 2bt(1-t) + ct^2), so a and c give the direction at the ends. If one is zero,
        // the direction next to that end is the one of b.
        double a = control1 - from;
        double b = control2 - control1;
        double c = to - control2;
        double startDirection = Math.signum(a != 0 ? a : b);
        double endDirection = Math.signum(c != 0 ? c : b);
        if (startDirection == 0 || endDirection == 0) {
            return List.of();
        }

        // Powers of two are exact, and prevent products from overflowing or underflowing.
        int exponent = Math.getExponent(Math.max(Math.abs(a), Math.max(Math.abs(b), Math.abs(c))));
        a = Math.scalb(a, -exponent);
        b = Math.scalb(b, -exponent);
        c = Math.scalb(c, -exponent);
        double discriminant = b * b - a * c;
        double root = Math.sqrt(Math.max(discriminant, 0));
        if (startDirection != endDirection) {
            // The curve turns once, beyond both ends. Measure from the closer one. If they are level, choose one in a
            // way that does not depend on the direction of the curve.
            double difference = (to - from) * startDirection;
            boolean fromEnd = difference == 0 ? b * startDirection < 0 : difference > 0;
            return List.of(fromEnd
                    ? turn(to, from, startDirection, -c, -b, -a, root, exponent, true)
                    : turn(from, to, startDirection, a, b, c, root, exponent, false));
        }
        if (b * startDirection >= 0 || root == 0) {
            return List.of();
        }
        Turn first = turn(from, to, startDirection, a, b, c, root, exponent, false);
        Turn last = turn(to, from, -startDirection, -c, -b, -a, root, exponent, true);
        // Points that are extremely close to each other can be level or swapped after rounding.
        return (first.value - last.value) * startDirection > 0 ? List.of(first, last) : List.of();
    }

    /**
     * Calculates the turning point that comes first when starting from one end of a curve.
     *
     * <p>With {@code u = t / (1 - t)}, the derivative is zero if {@code a + 2bu + cu^2 = 0}. The caller makes sure that
     * there is such a point. This leaves two cases for a curve that starts by increasing. Either {@code b} is negative,
     * or it is not and {@code c} is.
     *
     * @param end       coordinate of this end
     * @param other     coordinate of the opposite end
     * @param direction 1 if the coordinate increases from this end to the point, or -1 if it decreases
     * @param a         coefficients of the derivative as seen from this end, multiplied by a power of two
     * @param root      square root of {@code b^2 - ac}
     * @param exponent  exponent of the inverse of that power
     * @param reversed  whether this is the end of the curve instead of its start
     */
    private static Turn turn(double end, double other, double direction, double a, double b, double c, double root,
                             int exponent, boolean reversed) {
        a *= direction;
        b *= direction;
        c *= direction;
        // The point divides the curve in the ratio of these two.
        double before = b < 0 ? a : b + root;
        double after = b < 0 ? root - b : -c;
        double sum = before + after;
        double t = before / sum;
        double s = after / sum;
        // Both turns can be near the opposite end. Measure from there using s directly, since 1 - t
        // can lose most of its digits and adding a long displacement to end can lose the entire turn.
        if (c > 0 && before > after) {
            double distance = -s * ((2 - s) * c + s * b);
            return new Turn(reversed ? s : t, other + direction * Math.scalb(distance, exponent));
        }
        // The distance is t(2-t)a + t^2b. With a negative b, inserting t gives a form without a difference.
        double distance = b < 0 ? a * t * (1 + root / sum) : t * ((2 - t) * a + t * b);
        return new Turn(reversed ? s : t, end + direction * Math.scalb(distance, exponent));
    }
}
