package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CurveExtrema.Turn;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.DoubleStream;

import static com.zergatul.font.ttf.CurveExtrema.cubic;
import static org.junit.jupiter.api.Assertions.*;

class CurveExtremaTest {

    private static final MathContext PRECISE = new MathContext(80);

    // Number and position

    @Test
    void curvesWithoutTurningPoints() {
        assertTurns(cubic(0, 1, 2, 3));
        assertTurns(cubic(0, 0, 3, 3));
        assertTurns(cubic(0, 3, 0, 3)); // It stops in the middle, but continues in the same direction.
        assertTurns(cubic(0, 5, 5, 9));
        assertTurns(cubic(9, 1, 0, -4));
        assertTurns(cubic(0, 5, 4, 100)); // The control points turn back, but the curve does not.
    }

    @Test
    void constantCoordinatesDoNotTurn() {
        assertTurns(cubic(7, 7, 7, 7));
        assertTurns(cubic(-0.1, -0.1, -0.1, -0.1));
    }

    @Test
    void turnsOnce() {
        assertTurns(cubic(0, 4, 4, 0), 0.5, 3);
        assertTurns(cubic(0, -4, -4, 0), 0.5, -3);
        // The derivative is 9(1-t)(1-3t) and 9t(2-3t).
        assertTurns(cubic(0, 3, 0, 0), 1 / 3.0, 4 / 3.0);
        assertTurns(cubic(0, 0, 3, 0), 2 / 3.0, 4 / 3.0);
        // The derivative is 6 - 27t + 18t^2.
        double t = (27 - Math.sqrt(27 * 27 - 24 * 18)) / 36;
        assertTurns(cubic(0, 2, -0.5, -1.5), t, 6 * t - 13.5 * t * t + 6 * t * t * t);
    }

    @Test
    void turnsTwice() {
        // The derivative is 9(1 - 6t + 6t^2).
        double t = (3 - Math.sqrt(3)) / 6;
        double value = 9 * t - 27 * t * t + 18 * t * t * t;
        assertTurns(cubic(0, 3, -3, 0), t, value, 1 - t, -value);
        assertTurns(cubic(0, -3, 3, 0), t, -value, 1 - t, value);
        // Both are between the ends. The derivative is 12(1 - 5t + 5t^2).
        t = (1 - Math.sqrt(0.2)) / 2;
        value = -1 + 12 * t - 30 * t * t + 20 * t * t * t;
        assertTurns(cubic(-1, 3, -3, 1), t, value, 1 - t, -value);
    }

    @Test
    void controlPointsOnTheEnds() {
        assertTurns(cubic(0, 0, 5, 9));
        assertTurns(cubic(0, 4, 9, 9));
        assertTurns(cubic(0, 0, 0, 9));
        assertTurns(cubic(0, 9, 9, 9));
        // Without a direction at the start, the curve follows its second control point.
        assertTurns(cubic(0, 0, -1, 2), 0.4, -0.16);
        assertTurns(cubic(2, -1, 0, 0), 0.6, -0.16);
        assertTurns(cubic(0, 0, -1, 0), 2 / 3.0, -4 / 9.0);
    }

    @Test
    void curvesOfLowerDegree() {
        // quadratic curves from 0 over 3 to 0, and from 0 over 3 to -6
        assertTurns(cubic(0, 2, 2, 0), 0.5, 1.5);
        assertTurns(cubic(0, 2, 0, -6), 0.25, 0.75);
        // lines
        assertTurns(cubic(0, 10, 20, 30));
        assertTurns(cubic(0.1, 0.2, 0.3, 0.4));
    }

    // Precision

    @Test
    void curvesThatBarelyPassAnEnd() {
        double small = 1e-9;
        double large = 30000;
        // The distance from the start is tiny. Nothing would be left of it when measured from the far end.
        assertAccurate(0, -small, large / 2, large);
        assertAccurate(0, -small, -small, large);
        assertAccurate(0, -small, large, large);
        assertAccurate(0, 0, -small, large);
        double end = 1000.1;
        for (double control : new double[] { Math.nextUp(end), end + 1e-10, end + 1e-6 }) {
            for (Turn turn : cubic(-large, 0, control, end)) {
                assertTrue(turn.value() >= end && turn.value() <= control);
            }
        }
    }

    @Test
    void bothTurnsCanBeNearTheSameEnd() {
        // Subtracting the distance to the first turn from 10000 would lose the entire dip below zero.
        List<Turn> turns = cubic(10000, -0.015625, 0, -1e-14);
        List<BigDecimal[]> expected = exactTurns(10000, -0.015625, 0, -1e-14);
        assertEquals(2, turns.size());
        for (int i = 0; i < 2; i++) {
            assertEquals(expected.get(i)[1].doubleValue(), turns.get(i).value(), 1e-27);
            assertEquals(turns.get(i).value(), cubic(-1e-14, 0, -0.015625, 10000).get(1 - i).value());
        }
    }

    @Test
    void closeTurningPointsStayInOrder() {
        Random random = new Random(33);
        int found = 0;
        for (int i = 0; i < 100_000; i++) {
            // Both points coincide if b^2 = ac.
            double a = Math.scalb(random.nextDouble(1, 2), random.nextInt(-20, 20));
            double c = Math.scalb(random.nextDouble(1, 2), random.nextInt(-20, 20));
            double b = -Math.sqrt(a * c) * (1 + Math.scalb(random.nextDouble(-1, 1), -random.nextInt(20, 53)));
            double from = random.nextDouble(-10, 10);
            List<Turn> turns = cubic(from, from + a, from + a + b, from + a + b + c);
            if (!turns.isEmpty()) {
                assertEquals(2, turns.size());
                assertTrue(turns.getFirst().t() <= turns.getLast().t(), turns::toString);
                assertTrue(turns.getFirst().value() > turns.getLast().value(), turns::toString);
                found++;
            }
        }
        assertTrue(found > 1000 && found < 99_000, found + " have turning points");
    }

    @Test
    void extremeMagnitudes() {
        double max = Double.MAX_VALUE;
        List<Turn> turns = cubic(-max, max, max, -max);
        assertEquals(1, turns.size());
        assertEquals(0.5, turns.getFirst().t());
        assertEquals(max / 2, turns.getFirst().value(), Math.ulp(max / 2));
        for (int exponent : new int[] { -1060, -800, -300, 300, 800, 1015 }) {
            double scale = Math.scalb(1.0, exponent);
            // These results are exact even for denormalized numbers.
            assertEquals(List.of(new Turn(0.5, 12 * scale)), cubic(0, 16 * scale, 16 * scale, 0));
            assertEquals(List.of(new Turn(0.5, -12 * scale)), cubic(0, -16 * scale, -16 * scale, 0));
        }
        assertEquals(1, cubic(0, 1e-300, 1e-300, -1).size());
        assertEquals(1, cubic(0, Double.MIN_VALUE, 0, -1e300).size());
    }

    @Test
    void matchesExactCalculation() {
        Random random = new Random(3);
        int[] counts = new int[3];
        for (int i = 0; i < 20_000; i++) {
            double[] p = new double[4];
            int kind = random.nextInt(4);
            for (int j = 0; j < 4; j++) {
                p[j] = switch (kind) {
                    case 0 -> random.nextInt(-3, 4); // many special cases
                    case 1 -> random.nextInt(-1000, 1001);
                    case 2 -> random.nextInt(-3000 << 16, 3000 << 16) / 65536.0;
                    default -> random.nextGaussian() * Math.pow(10, random.nextInt(-12, 5));
                };
            }
            counts[assertAccurate(p[0], p[1], p[2], p[3])]++;
        }
        for (int count : counts) {
            assertTrue(count > 1000);
        }
    }

    /** Checks the turning points in both directions, and returns their number. */
    private static int assertAccurate(double p0, double p1, double p2, double p3) {
        List<Turn> turns = cubic(p0, p1, p2, p3);
        String message = p0 + " " + p1 + " " + p2 + " " + p3 + ": " + turns;
        List<Turn> reversed = cubic(p3, p2, p1, p0).reversed();
        assertEquals(turns.stream().map(Turn::value).toList(), reversed.stream().map(Turn::value).toList(), message);

        double size = Math.max(Math.max(Math.abs(p0), Math.abs(p1)), Math.max(Math.abs(p2), Math.abs(p3)));
        List<BigDecimal[]> expected = exactTurns(p0, p1, p2, p3);
        if (turns.isEmpty() && expected.size() == 2) {
            // too close to each other to make a difference
            assertEquals(0, expected.get(0)[1].subtract(expected.get(1)[1]).doubleValue(), size * 1e-15, message);
            return 0;
        }
        assertEquals(expected.size(), turns.size(), message);
        for (int i = 0; i < turns.size(); i++) {
            Turn turn = turns.get(i);
            assertEquals(1 - turn.t(), reversed.get(i).t(), 1e-15, message);
            assertEquals(0, expected.get(i)[1].subtract(new BigDecimal(turn.value())).doubleValue(), size * 1e-15,
                    message);
            assertEquals(expected.get(i)[0].doubleValue(), turn.t(), 1e-7, message);
        }
        if (turns.size() == 1) {
            double value = turns.getFirst().value();
            double max = Math.max(p0, p3);
            double min = Math.min(p0, p3);
            assertTrue(value >= max || value <= min, message);
            if ((value >= max ? max : min) == 0) {
                // The value is the distance from the closer end, which has to be accurate no matter how short it is.
                double exact = expected.getFirst()[1].doubleValue();
                assertEquals(exact, value, Math.abs(exact) * 1e-14, message);
            }
        }
        return turns.size();
    }

    /** Returns the position and coordinate of all turning points, using the derivative in powers of t. */
    private static List<BigDecimal[]> exactTurns(double p0, double p1, double p2, double p3) {
        BigDecimal from = new BigDecimal(p0);
        BigDecimal a = new BigDecimal(p1).subtract(from);
        BigDecimal b = new BigDecimal(p2).subtract(new BigDecimal(p1));
        BigDecimal c = new BigDecimal(p3).subtract(new BigDecimal(p2));
        BigDecimal two = BigDecimal.TWO;
        // a + 2(b - a)t + (a - 2b + c)t^2
        BigDecimal half = b.subtract(a);
        BigDecimal square = a.subtract(b.multiply(two)).add(c);
        List<BigDecimal> roots = new ArrayList<>();
        if (square.signum() == 0) {
            if (half.signum() != 0) {
                roots.add(a.negate().divide(half.multiply(two), PRECISE));
            }
        } else {
            BigDecimal discriminant = b.multiply(b).subtract(a.multiply(c));
            if (discriminant.signum() > 0) {
                BigDecimal root = discriminant.sqrt(PRECISE);
                roots.add(half.negate().subtract(root).divide(square, PRECISE));
                roots.add(half.negate().add(root).divide(square, PRECISE));
            }
        }
        // Zero and one are roots if a or c are zero, in which case they can be slightly off.
        BigDecimal margin = new BigDecimal("1e-50");
        return roots.stream().sorted()
                .filter(t -> t.compareTo(margin) > 0 && t.compareTo(BigDecimal.ONE.subtract(margin)) < 0)
                .map(t -> new BigDecimal[] { t, from.add(t.multiply(
                        a.multiply(new BigDecimal(3)).add(t.multiply(
                                half.multiply(new BigDecimal(3)).add(t.multiply(square)))))) })
                .toList();
    }

    /** Checks pairs of a position and a coordinate. */
    private static void assertTurns(List<Turn> turns, double... expected) {
        double[] actual = turns.stream().flatMapToDouble(turn -> DoubleStream.of(turn.t(), turn.value())).toArray();
        assertArrayEquals(expected, actual, 1e-15, turns::toString);
    }
}
