package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Tests where cubic curves cross rows of samples. Here, both have the same coordinates and y points down. */
class EdgeSinkTest {

    private static final MathContext PRECISE = new MathContext(60);

    private record Crossing(double x, int winding) {}

    // Exact positions

    @Test
    void crossesOnceOnTheWayDown() {
        // x = 48t^2(3 - 2t) and y = 24t
        double[] curve = { 0, 0, 0, 8, 48, 16, 48, 24 };
        assertCrossings(curve, 0, 0, 1);
        assertCrossings(curve, 6, 7.5, 1);
        assertCrossings(curve, 12, 24, 1);
        assertCrossings(curve, 18, 40.5, 1);
        assertCrossings(curve, 24); // The lower end belongs to the next segment.
        assertCrossings(curve, -1);
    }

    @Test
    void threeCrossingsAtSimpleFractionsAreExact() {
        // x = 48t - 12 and y = 96(t - 1/4)(t - 1/2)(t - 3/4) + 20
        double[] curve = { -12, 11, 4, 33, 20, 7, 36, 29 };
        assertCrossings(curve, 20, 0, 1, 12, -1, 24, 1);
        assertCrossings(reversed(curve), 20, 0, -1, 12, 1, 24, -1);
        // The curve only turns back within a distance of 0.58 from the middle row.
        assertEquals(1, crossings(curve, 19).size());
        assertEquals(1, crossings(curve, 21).size());
        assertEquals(1, crossings(curve, 11).size());
        assertEquals(1, crossings(curve, 28).size());
    }

    @Test
    void turningPointsOnRows() {
        // The curves turn at 24, 9, which is the upper or lower end of both parts.
        assertCrossings(new double[] { 0, 0, 0, 12, 48, 12, 48, 0 }, 9);
        assertCrossings(new double[] { 0, 0, 0, 12, 48, 12, 48, 0 }, 0, 0, 1, 48, -1);
        assertCrossings(new double[] { 0, 18, 0, 6, 48, 6, 48, 18 }, 9, 24, -1, 24, 1);
        assertCrossings(new double[] { 0, 18, 0, 6, 48, 6, 48, 18 }, 18);
    }

    @Test
    void turningPointWithARoundedPositionIsShared() {
        // The curve turns at y = 0 and t = 1/3. Both parts have to cross the row at the same place.
        List<Crossing> crossings = crossings(new double[] { 0, 12, 1000, -15, 70, 12, 30.7, 12 }, 0);
        assertEquals(2, crossings.size());
        assertEquals(crossings.getFirst().x, crossings.getLast().x);
        assertEquals(0, crossings.stream().mapToInt(Crossing::winding).sum());
    }

    @Test
    void curveEndsExactlyAtItsLastPoint() {
        // It comes back up to a row of samples. Calculating this point from the position rounds it.
        double[] curve = { 0.1, 0, 5, 20, 3, 20, 0.7, 5 };
        assertNotEquals(0.7, Edge.interpolate(0.1, 5, 3, 0.7, 1));
        assertCrossingsInclude(curve, 5, 0.7);
        assertCrossingsInclude(reversed(curve), 5, 0.7);
    }

    @Test
    void horizontalInflectionOnRow() {
        // The curve stops at the row in the middle without turning back. Close to it, every position seems to be on
        // the row, over a distance of about 10^-5 of the length.
        assertCrossings(new double[] { 0, 0, 1000, 64, 2000, 0, 3000, 64 }, 32, 1500, 1);
        assertCrossings(new double[] { 0, 0, 3000, 64, 0, 0, 3000, 64 }, 32, 1500, 1);
        assertCrossings(new double[] { 0, 64, 1000, 0, 2000, 64, 3000, 0 }, 32, 1500, -1);
    }

    @Test
    void lowerDegrees() {
        // y = 12t^2 and y = 12t^3, both with x = 48t
        assertCrossings(new double[] { 0, 0, 16, 0, 32, 4, 48, 12 }, 3, 24, 1);
        assertCrossings(new double[] { 0, 0, 16, 0, 32, 0, 48, 64 }, 1, 12, 1);
        assertCrossings(new double[] { 0, 0, 16, 0, 32, 0, 48, 64 }, 27, 36, 1);
        // vertical, but not evenly
        assertCrossings(new double[] { 7, 0, 7, 30, 7, 1, 7, 64 }, 17, 7, 1);
        // horizontal
        for (int row = 4; row <= 6; row++) {
            assertCrossings(new double[] { 0, 5, 9, 5, -3, 5, 6, 5 }, row);
        }
    }

    @Test
    void closedCurveHasBothDirections() {
        double[] loop = { 0, 0, 48, 12, -48, 12, 0, 0 };
        for (int row = 0; row <= 9; row++) {
            List<Crossing> crossings = crossings(loop, row);
            assertEquals(row == 9 ? 0 : 2, crossings.size());
            assertEquals(0, crossings.stream().mapToInt(Crossing::winding).sum());
            if (row < 9) {
                assertEquals(-crossings.getFirst().x, crossings.getLast().x, 1e-13);
            }
            assertEquals(negated(crossings), crossings(reversed(loop), row));
        }
        assertCrossings(loop, 0, 0, -1, 0, 1);
    }

    // Straight curves

    @Test
    void straightCurveIsTheSameAsItsLine() {
        // The control points are in any order, and also beyond the ends. Rounding moves them off the line.
        for (double scale : new double[] { 1, 0.1, 0.37, 1 / 3.0, 1e-300, 1e300 }) {
            for (int[] controls : new int[][] { { 1, 2 }, { 2, 1 }, { 0, 0 }, { 3, 3 }, { -4, 9 }, { 9, -4 }, { 5, 5 } }) {
                double unit = Math.scalb(8.0, -Math.getExponent(scale)); // keeps the points exact
                EdgeSink sink = new EdgeSink(scale, 0.3, 100.7, 3, 1000);
                sink.moveTo(0, 0);
                sink.cubicTo(controls[0] * 7 * unit, controls[0] * 3 * unit, controls[1] * 7 * unit,
                        controls[1] * 3 * unit, 21 * unit, 9 * unit);
                sink.closePath();
                assertEquals(2, sink.edges().size());
                Edge curve = sink.edges().getFirst();
                Edge line = sink.edges().getLast();
                assertInstanceOf(Edge.Line.class, curve);
                assertEquals(-line.winding(), curve.winding());
                for (int row = line.firstRow(); row < line.endRow(); row++) {
                    assertEquals(line.crossing(row), curve.crossing(row));
                }
            }
        }
    }

    @Test
    void curvesThatReturnTheSameWayCrossNothing() {
        assertTrue(edges(5, 5, 20, 90, 20, 90, 5, 5).isEmpty());
        assertTrue(edges(5, 5, 5, 5, 20, 90, 5, 5).isEmpty());
        assertTrue(edges(5, 5, -10, -80, 20, 90, 5, 5).isEmpty());
        assertTrue(edges(5, 5, 5, 5, 5, 5, 5, 5).isEmpty());
    }

    @Test
    void almostStraightCurvesStayCurves() {
        // All of these have three points on one line.
        for (double[] curve : new double[][] {
                { 0, 0, 0, 0, 1, 9, 9, 9 }, { 0, 0, 3, 3, 6, 6, 9, 10 }, { 0, 0, 3, 3, 3, 3, 0, 9 },
                { 0, 0, 5, 9, 0, 0, 9, 9 }, { 0, 0, 9, 9, 1, 5, 9, 9 } }) {
            assertTrue(edges(curve).stream().allMatch(Edge.Cubic.class::isInstance));
            assertTrue(edges(reversed(curve)).stream().allMatch(Edge.Cubic.class::isInstance));
            assertFalse(edges(curve).isEmpty());
        }
    }

    // Precision

    @Test
    void matchesExactCalculation() {
        Random random = new Random(34);
        int[] counts = new int[4];
        for (int i = 0; i < 4000; i++) {
            int kind = random.nextInt(4);
            double[] curve = new double[8];
            for (int j = 0; j < 8; j++) {
                // All of these stay exact on the grid.
                curve[j] = switch (kind) {
                    case 0 -> random.nextInt(-3, 4);
                    case 1 -> random.nextInt(-100, 101) + 0.25;
                    case 2 -> random.nextInt(-3000 << 8, 3000 << 8) / 256.0;
                    default -> Math.scalb((double) random.nextInt(-1 << 20, 1 << 20), -random.nextInt(8, 32));
                };
            }
            int row = random.nextInt(-3, 4);
            counts[assertAccurate(curve, row)]++;
        }
        for (int count : counts) {
            assertTrue(count > 50, Arrays.toString(counts));
        }
    }

    @Test
    void crossingsNextToTurningPoints() {
        // The curve turns at 24, 9 + distance. Both crossings move away from there with its square root.
        for (int exponent = -1; exponent >= -40; exponent--) {
            double distance = Math.scalb(3.0, exponent);
            double y = 12 + distance / 0.75;
            assertEquals(2, assertAccurate(new double[] { 0, 0, 0, y, 48, y, 48, 0 }, 9));
            assertEquals(2, assertAccurate(new double[] { 0, 18, 0, 18 - y, 48, 18 - y, 48, 18 }, 9));
        }
    }

    @Test
    void nearlyHorizontalInflections() {
        // From a single crossing with a small slope to three crossings close to each other
        int[] counts = new int[4];
        for (int exponent = -1; exponent >= -24; exponent--) {
            for (double sign : new double[] { -1, 1 }) {
                double bend = 64 + sign * Math.scalb(1.0, exponent);
                double[] curve = { 0, 0, 1000, bend, 2000, 64 - bend, 3000, 64 };
                assertCrossingsInclude(curve, 32, 1500);
                counts[assertAccurate(curve, 32)]++;
                counts[assertAccurate(new double[] { 0, 0.125, 1000, bend, 2000, 64 - bend, 3000, 64 }, 32)]++;
            }
        }
        assertTrue(counts[1] > 0 && counts[3] > 0);
    }

    @Test
    void horizontalInflectionsAtAnyFraction() {
        // y = (qt - p)^3 / 256 is horizontal at t = p / q, exactly on the row, and x = 3000t.
        for (int q = 3; q < 80; q++) {
            for (int p = 1; p < q; p++) {
                double start = -p * p * p / 256.0;
                double first = 3 * p * p * q / 256.0;
                double second = -3 * p * q * q / 256.0;
                double end = (q - p) * (q - p) * (q - p) / 256.0;
                double[] curve = { 0, start, 1000, start + first / 3, 2000, start + (2 * first + second) / 3,
                        3000, end };
                List<Crossing> crossings = crossings(curve, 0);
                assertEquals(1, crossings.size());
                assertEquals(3000.0 * p / q, crossings.getFirst().x, p + "/" + q);
            }
        }
        // Nonlinear x = 1000t^3 and y = (10t - 7)^3 + 400.
        assertCrossings(new double[] { 0, 57, 0, 547, 0, 337, 1000, 427 }, 400, 343, 1);
    }

    @Test
    void precisionDoesNotDependOnTheRow() {
        // The same curve at the top and at the bottom of the largest grid
        double[] curve = { 1.25, 0.5, 90.75, 40.5, -30.5, -20.25, 70, 21 };
        int offset = ReferenceSupersamplingRasterizer.MAX_SIZE * ReferenceSupersamplingRasterizer.MAX_SAMPLES_PER_AXIS
                - 32;
        double[] moved = curve.clone();
        for (int i = 1; i < 8; i += 2) {
            moved[i] += offset;
        }
        for (int row = 0; row < 22; row++) {
            List<Crossing> expected = crossings(curve, row);
            List<Crossing> actual = crossings(moved, row + offset);
            assertEquals(expected.size(), actual.size());
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).x, actual.get(i).x, 1e-8);
                assertEquals(expected.get(i).winding, actual.get(i).winding);
            }
        }
    }

    @Test
    void oppositeDirectionsHaveIdenticalCrossings() {
        Random random = new Random(35);
        for (int i = 0; i < 5000; i++) {
            double[] curve = random.ints(8, -9, 10).mapToDouble(n -> n * 0.7).toArray();
            if (i % 3 == 0) {
                curve[6] = curve[0];
                curve[7] = curve[1];
            } else if (i % 3 == 1) {
                curve[7] = curve[1];
            }
            for (int row = -6; row <= 6; row++) {
                assertEquals(negated(crossings(curve, row)), crossings(reversed(curve), row));
            }
        }
    }

    @Test
    void consecutiveCurvesCrossEachRowConsistently() {
        // From left to right, the winding of a closed path always returns to zero.
        Random random = new Random(36);
        for (int i = 0; i < 2000; i++) {
            EdgeSink sink = new EdgeSink(1, 0.5, 20.5, 1, 41);
            double[] points = random.ints(20, -8, 9).asDoubleStream().toArray();
            sink.moveTo(points[0], points[1]);
            for (int j = 2; j < 20; j += 6) {
                sink.cubicTo(points[j], points[j + 1], points[j + 2], points[j + 3], points[j + 4], points[j + 5]);
            }
            sink.closePath();
            for (int row = 0; row < 41; row++) {
                int current = row;
                assertEquals(0, sink.edges().stream()
                        .filter(edge -> edge.firstRow() <= current && current < edge.endRow())
                        .mapToInt(Edge::winding).sum());
            }
        }
    }

    // Termination

    @Test
    void extremeCurvesTakeAFiniteNumberOfSteps() {
        double[] values = { 0, -0.0, 1, -1, 0x1p-1074, -0x1p-1074, 0x1p-600, 1e-17, 0.5, Math.nextUp(1.0),
                Math.nextDown(1.0), 1e9, -1e9, 0x1p30, 0.1, 1e-9 };
        Random random = new Random(37);
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (int i = 0; i < 200_000; i++) {
                double[] curve = random.ints(8, 0, values.length).mapToDouble(n -> values[n]).toArray();
                double min = Math.min(Math.min(curve[0], curve[2]), Math.min(curve[4], curve[6]));
                double max = Math.max(Math.max(curve[0], curve[2]), Math.max(curve[4], curve[6]));
                for (Edge edge : edges(curve)) {
                    for (int row = edge.firstRow(); row < Math.min(edge.endRow(), edge.firstRow() + 3); row++) {
                        double x = edge.crossing(row);
                        double tolerance = 1e-15 * (1 + max - min);
                        assertTrue(x >= min - tolerance && x <= max + tolerance, () -> edge + " crosses at " + x);
                    }
                }
            }
        });
    }

    /** Checks the crossings with a row in both directions, and returns their number. */
    private static int assertAccurate(double[] curve, int row) {
        List<Crossing> actual = crossings(curve, row);
        assertEquals(negated(actual), crossings(reversed(curve), row));
        List<double[]> expected = exactCrossings(curve, row);
        String message = Arrays.toString(curve) + " at " + row + ": " + actual;
        if (edges(curve, row).stream().noneMatch(Edge.Cubic.class::isInstance)) {
            // Crossings that cancel each other are left out if the curve is straight.
            assertEquals(expected.stream().mapToDouble(crossing -> crossing[1]).sum(),
                    actual.stream().mapToInt(Crossing::winding).sum(), message);
            return actual.size();
        }
        assertEquals(expected.size(), actual.size(), message);

        double size = 0;
        for (double coordinate : curve) {
            size = Math.max(size, Math.abs(coordinate));
        }
        for (int i = 0; i < expected.size(); i++) {
            double[] crossing = expected.get(i);
            assertEquals(crossing[1], actual.get(i).winding, message);
            // Coordinates have rounding errors, which are larger along the row if the curve is almost horizontal.
            double tolerance = 4e-15 * size * (1 + Math.abs(crossing[2]));
            assertEquals(crossing[0], actual.get(i).x, tolerance, message);
        }
        return expected.size();
    }

    /** Returns the position, winding and horizontal change per row for each crossing from left to right. */
    private static List<double[]> exactCrossings(double[] c, int row) {
        List<BigDecimal> ends = new ArrayList<>(List.of(BigDecimal.ZERO));
        CurveExtremaTest.exactTurns(c[1], c[3], c[5], c[7]).forEach(turn -> ends.add(turn[0]));
        ends.add(BigDecimal.ONE);
        List<double[]> result = new ArrayList<>();
        for (int i = 1; i < ends.size(); i++) {
            BigDecimal above = ends.get(i - 1);
            BigDecimal below = ends.get(i);
            int winding = 1;
            if (exact(c, 1, above).compareTo(exact(c, 1, below)) > 0) {
                above = ends.get(i);
                below = ends.get(i - 1);
                winding = -1;
            }
            BigDecimal position = BigDecimal.valueOf(row);
            // Turning points are irrational, so they can be slightly off the row.
            BigDecimal margin = new BigDecimal("1e-45");
            if (position.compareTo(exact(c, 1, above).subtract(margin)) < 0
                    || position.compareTo(exact(c, 1, below).subtract(margin)) >= 0) {
                continue;
            }
            for (int step = 0; step < 150; step++) {
                BigDecimal middle = above.add(below).divide(BigDecimal.TWO, PRECISE);
                if (exact(c, 1, middle).compareTo(position) <= 0) {
                    above = middle;
                } else {
                    below = middle;
                }
            }
            double t = above.doubleValue();
            double slope = slope(c, 0, t) / slope(c, 1, t); // not a number at ends with repeated points
            result.add(new double[] { exact(c, 0, above).doubleValue(), winding, Double.isNaN(slope) ? 0 : slope });
        }
        result.sort(Comparator.comparingDouble((double[] crossing) -> crossing[0])
                .thenComparingDouble(crossing -> crossing[1]));
        return result;
    }

    private static BigDecimal exact(double[] c, int axis, BigDecimal t) {
        List<BigDecimal> points = new ArrayList<>();
        for (int i = axis; i < 8; i += 2) {
            points.add(new BigDecimal(c[i]));
        }
        while (points.size() > 1) {
            for (int i = 1; i < points.size(); i++) {
                BigDecimal from = points.get(i - 1);
                points.set(i - 1, from.add(points.get(i).subtract(from).multiply(t, PRECISE), PRECISE));
            }
            points.removeLast();
        }
        return points.getFirst();
    }

    private static double slope(double[] c, int axis, double t) {
        double s = 1 - t;
        return 3 * (s * s * (c[axis + 2] - c[axis]) + 2 * s * t * (c[axis + 4] - c[axis + 2])
                + t * t * (c[axis + 6] - c[axis + 4]));
    }

    /** Checks pairs of a position and a winding number without any tolerance. */
    private static void assertCrossings(double[] curve, int row, double... expected) {
        List<Crossing> list = new ArrayList<>();
        for (int i = 0; i < expected.length; i += 2) {
            list.add(new Crossing(expected[i], (int) expected[i + 1]));
        }
        assertEquals(list, crossings(curve, row));
    }

    private static void assertCrossingsInclude(double[] curve, int row, double expected) {
        assertTrue(crossings(curve, row).stream().anyMatch(crossing -> crossing.x == expected));
    }

    /** Returns the crossings from left to right. */
    private static List<Crossing> crossings(double[] curve, int row) {
        // Move the row to the middle, because rows above the first one are cut off.
        int firstRow = Math.min(0, row);
        List<Crossing> result = new ArrayList<>();
        for (Edge edge : edges(curve, firstRow)) {
            if (edge.firstRow() <= row - firstRow && row - firstRow < edge.endRow()) {
                result.add(new Crossing(edge.crossing(row - firstRow) + 0.0, edge.winding()));
            }
        }
        result.sort(Comparator.comparingDouble(Crossing::x).thenComparingInt(Crossing::winding));
        return result;
    }

    private static List<Crossing> negated(List<Crossing> crossings) {
        return crossings.stream().map(crossing -> new Crossing(crossing.x, -crossing.winding))
                .sorted(Comparator.comparingDouble(Crossing::x).thenComparingInt(Crossing::winding)).toList();
    }

    private static List<Edge> edges(double... curve) {
        return edges(curve, 0);
    }

    private static List<Edge> edges(double[] c, int firstRow) {
        // The first sample is at half a pixel. The rasterizer never uses this many rows.
        EdgeSink sink = new EdgeSink(1, 0.5, 0.5 - firstRow, 1, 1 << 30);
        sink.moveTo(c[0], -c[1]);
        sink.cubicTo(c[2], -c[3], c[4], -c[5], c[6], -c[7]);
        return sink.edges();
    }

    private static double[] reversed(double[] c) {
        return new double[] { c[6], c[7], c[4], c[5], c[2], c[3], c[0], c[1] };
    }
}
