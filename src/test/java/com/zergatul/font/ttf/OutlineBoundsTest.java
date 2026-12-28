package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Optional;
import java.util.Random;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.GlyphOutlineTest.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineBoundsTest {

    @Test
    void outlineWithoutContoursHasNoBounds() {
        assertEquals(Optional.empty(), outline().bounds());
    }

    @Test
    void includesEndsOfLines() {
        assertBounds(outline(contour(on(10, -20), on(-30.5, 5), on(7, 40.25))), -30.5, -20, 10, 40.25);
    }

    @Test
    void combinesContours() {
        assertBounds(outline(
                contour(on(1, 1), on(2, 1), on(2, 2)),
                contour(on(-5, 3), off(-6, 3), on(-5, 4)),
                contour(on(0, 9))), -5.5, 1, 2, 9);
    }

    @Test
    void boundsNeedNotIncludeTheOrigin() {
        assertBounds(outline(contour(on(10, 20), on(30, 25))), 10, 20, 30, 25);
        assertBounds(outline(contour(on(-10, -20), on(-30, -25))), -30, -25, -10, -20);
    }

    @Test
    void includesSinglePoints() {
        assertBounds(outline(contour(on(3, -4))), 3, -4, 3, -4);
        assertBounds(outline(contour(off(3, -4))), 3, -4, 3, -4);
        assertBounds(outline(contour(on(0, 0), on(1, 1)), contour(on(-7, 8))), -7, 0, 1, 8);
    }

    @Test
    void includesContoursWithoutArea() {
        assertBounds(outline(contour(on(5, 5), on(5, 5), on(5, 5))), 5, 5, 5, 5);
        assertBounds(outline(contour(on(1, 2), on(1, 8))), 1, 2, 1, 8);
        // This curve returns the same way halfway to its control point.
        assertBounds(outline(contour(on(0, 0), off(10, -6))), 0, -3, 5, 0);
    }

    @Test
    void controlPointBetweenEndsAddsNothing() {
        assertBounds(outline(contour(on(0, 0), off(10, 0), on(10, 10))), 0, 0, 10, 10);
        assertBounds(outline(contour(on(0, 0), off(5, 5), on(10, 10))), 0, 0, 10, 10);
    }

    @Test
    void includesTurningPointOfEitherAxis() {
        assertBounds(outline(contour(on(0, 0), off(5, 10), on(10, 0))), 0, 0, 10, 5);
        assertBounds(outline(contour(on(0, 0), off(5, -10), on(10, 0))), 0, -5, 10, 0);
        assertBounds(outline(contour(on(0, 0), off(10, 5), on(0, 10))), 0, 0, 5, 10);
        assertBounds(outline(contour(on(0, 0), off(-10, 5), on(0, 10))), -5, 0, 0, 10);
    }

    @Test
    void axesTurnIndependently() {
        // x turns at t = 1/4, y at t = 2/3.
        assertBounds(outline(contour(on(0, 0), off(-8, 16), on(16, 8))), -2, 0, 16, 32 / 3.0);
        assertBounds(outline(contour(on(16, 8), off(-8, 16), on(0, 0))), -2, 0, 16, 32 / 3.0);
    }

    @Test
    void curvesEndAtImpliedPoints() {
        // The middle of every side is on the curve, but the corners are not.
        assertBounds(outline(contour(off(-1, -3), off(8, -3), off(8, 4), off(-1, 4))), -1, -3, 8, 4);
        // The implied points are 0,5 10,10 and 20,5.
        assertBounds(outline(contour(on(5, 0), off(0, 0), off(0, 10), off(20, 10), off(20, 0))), 0, 0, 20, 10);
        assertBounds(outline(contour(off(0, 0), off(4, 2))), 1, 0.5, 3, 1.5);
    }

    @Test
    void closingCurveCounts() {
        assertBounds(outline(contour(on(0, 0), on(10, 0), off(5, 8))), 0, 0, 10, 4);
        assertBounds(outline(contour(off(5, 8), on(10, 0), on(0, 0))), 0, 0, 10, 4);
    }

    @Test
    void curveInsideEarlierBoundsAddsNothing() {
        assertBounds(outline(
                contour(on(-100, -100), on(100, 100)),
                contour(on(0, 0), off(50, 150), on(60, 0))), -100, -100, 100, 100);
    }

    @Test
    void keepsPrecisionOfNearlyLinearCurves() {
        double beyondOne = Math.nextUp(1.0);
        assertExactBounds(outline(contour(on(0, 0), off(0.5, beyondOne), on(1, 1))), 0, 0, 1, 1);
        assertExactBounds(outline(contour(on(0.1, 0), off(0.2, 0.1), on(0.3, 0.2))), 0.1, 0, 0.3, 0.2);
        // The rounded turning point must not end up inside the ends of the curve.
        double nearEnd = 1000.1;
        assertExactBounds(outline(contour(on(-30000.3, 0), off(Math.nextUp(nearEnd), 0), on(nearEnd, 0))),
                -30000.3, 0, nearEnd, 0);
    }

    @Test
    void keepsPrecisionOfAsymmetricCurves() {
        double a = 1e-9;
        double b = 30000;
        double expected = -a * a / (2 * a + b);
        OutlineBounds bounds = outline(contour(on(0, b), off(-a, -a), on(b, 0))).bounds().orElseThrow();
        assertEquals(expected, bounds.xMin(), Math.abs(expected) * 1e-14);
        assertEquals(expected, bounds.yMin(), Math.abs(expected) * 1e-14);
        assertEquals(b, bounds.xMax());
        assertEquals(b, bounds.yMax());
    }

    @Test
    void tinyCurvesDoNotCollapse() {
        // Nested components can scale coordinates down this far.
        double tiny = 0x1p-800;
        assertExactBounds(outline(contour(on(0, 0), off(tiny, -tiny), on(0, 0))), 0, -tiny / 2, tiny / 2, 0);
    }

    @Test
    void matchesSampledCurves() {
        Random random = new Random(7);
        for (int i = 0; i < 500; i++) {
            double[] c = random.doubles(6, -1000, 1000).toArray();
            GlyphOutline outline = outline(contour(on(c[0], c[1]), off(c[2], c[3]), on(c[4], c[5])));
            OutlineBounds bounds = outline.bounds().orElseThrow();

            double xMin = c[0], yMin = c[1], xMax = c[0], yMax = c[1];
            for (int step = 1; step <= 1000; step++) {
                double t = step / 1000.0;
                double x = (1 - t) * (1 - t) * c[0] + 2 * t * (1 - t) * c[2] + t * t * c[4];
                double y = (1 - t) * (1 - t) * c[1] + 2 * t * (1 - t) * c[3] + t * t * c[5];
                xMin = Math.min(xMin, x);
                yMin = Math.min(yMin, y);
                xMax = Math.max(xMax, x);
                yMax = Math.max(yMax, y);
            }
            // Samples are at most 0.0005 away from a turning point, which shifts them by no more than 0.001.
            assertBetween(xMin - 0.0011, bounds.xMin(), xMin + 1e-9);
            assertBetween(yMin - 0.0011, bounds.yMin(), yMin + 1e-9);
            assertBetween(xMax - 1e-9, bounds.xMax(), xMax + 0.0011);
            assertBetween(yMax - 1e-9, bounds.yMax(), yMax + 0.0011);

            assertEquals(outline.bounds(),
                    outline(contour(on(c[4], c[5]), off(c[2], c[3]), on(c[0], c[1]))).bounds());
        }
    }

    @Test
    void calculatedAfterComponentsAreTransformed() throws IOException {
        // Turned by 45 degrees, scaled and moved, the curve is 10,20 -90,220 110,120.
        // Its header declares unrelated bounds, as does the header of the composite glyph.
        Data composite = new Data().header(-1)
                .int16(XY | TWO_BY_TWO | MORE).int16(1).int8(10, 20)
                .int16(0x2000).int16(0x2000).int16(-0x2000).int16(0x2000)
                .int16(XY).int16(2).int8(0, -1);
        Data curve = new Data().header(1).int16(2).int16(0).int8(1, 0, 1)
                .int16(0).int16(100).int16(100)
                .int16(0).int16(300).int16(-300);
        Data point = new Data().header(1).int16(0).int16(0).int8(1).int16(50).int16(1);
        GlyfTable glyf = GlyfTableTest.table(composite, curve, point);
        assertBounds(glyf.outline(0), 10 - 100 / 3.0, 0, 110, 120 + 100 / 3.0);
        assertBounds(glyf.outline(1), 0, 0, 200, 150);
    }

    // Cubic curves

    @Test
    void cubicOutlineWithoutContoursHasNoBounds() {
        assertEquals(Optional.empty(), new CharStringOutline.Builder().build(500).bounds());
    }

    @Test
    void cubicOutlineIncludesPointsAndLines() {
        CharStringOutline.Builder builder = new CharStringOutline.Builder();
        builder.moveTo(-7, 8);
        assertBounds(builder.build(0), -7, 8, -7, 8);
        builder.moveTo(10, 20);
        builder.lineTo(10, 30.5);
        assertBounds(builder.build(0), -7, 8, 10, 30.5);
        builder.moveTo(5, 5);
        builder.cubicTo(5, 5, 5, 5, 5, 5);
        assertBounds(builder.build(0), -7, 5, 10, 30.5);
    }

    @Test
    void cubicControlPointsInsideTheEndsAddNothing() {
        assertExactBounds(cubic(0, 0, 10, 0, 10, 0, 10, 10), 0, 0, 10, 10);
        assertExactBounds(cubic(0, 0, 9, 1, 1, 9, 10, 10), 0, 0, 10, 10);
        assertExactBounds(cubic(0.1, 0.1, 0.2, 0.2, 0.3, 0.3, 0.4, 0.4), 0.1, 0.1, 0.4, 0.4);
    }

    @Test
    void cubicControlPointsCanBeOutsideWithoutATurn() {
        // A turning point needs a control point beyond an end, but not the other way around.
        assertExactBounds(cubic(0, 0, 0, 5, 5, 9, 9, 9), 0, 0, 9, 9);
        assertBounds(cubic(0, 0, 12, 0, 12, 8, 16, 8), 0, 0, 16, 8);
        assertBounds(cubic(0, 0, 0, 100, 0, 100, 0, 0), 0, 0, 0, 75);
    }

    @Test
    void includesCubicTurningPointsOfEitherAxis() {
        assertBounds(cubic(0, 0, 0, 100, 100, 100, 100, 0), 0, 0, 100, 75);
        assertBounds(cubic(0, 0, 0, -100, 100, -100, 100, 0), 0, -75, 100, 0);
        assertBounds(cubic(0, 0, 100, 0, 100, 100, 0, 100), 0, 0, 75, 100);
        assertBounds(cubic(0, 0, -100, 0, -100, 100, 0, 100), -75, 0, 0, 100);
        // A loop reaches 28.87 units to either side, with the control points at 100.
        double side = 50 / Math.sqrt(3);
        assertBounds(cubic(0, 0, 100, 100, -100, 100, 0, 0), -side, 0, side, 75);
    }

    @Test
    void includesBothTurningPointsOfOneAxis() {
        double y = Math.sqrt(3) / 2; // for controls 3 and -3
        assertBounds(cubic(0, 0, 1, 3, 2, -3, 3, 0), 0, -y, 3, y);
        assertBounds(cubic(0, 0, 1, -3, 2, 3, 3, 0), 0, -y, 3, y);
    }

    @Test
    void cubicCurvesStartAtTheCurrentPoint() {
        CharStringOutline.Builder builder = new CharStringOutline.Builder();
        builder.moveTo(500, 500);
        builder.lineTo(0, 0);
        builder.cubicTo(0, -100, 100, -100, 100, 0);
        builder.cubicTo(100, -200, 200, -200, 200, 0);
        builder.moveTo(-10, 0);
        builder.cubicTo(-10, 1000, -20, 1000, -20, 0);
        assertBounds(builder.build(0), -20, -150, 500, 750);
    }

    @Test
    void cubicBoundsAreInTheUnitsOfTheCharstring() throws FontFormatException {
        CffBuilder builder = new CffBuilder(CharStrings.encode(
                "10 20 rmoveto 0 100 100 0 0 -100 rrcurveto endchar")).font(new CffBuilder.Font());
        CffTable table = CffTable.read(new FontReader(builder.build()), new MaxpTable(1));
        assertBounds(table.outline(0), 10, 20, 110, 95);
    }

    @Test
    void matchesSampledCubicCurves() {
        Random random = new Random(7);
        for (int i = 0; i < 500; i++) {
            double[] c = random.doubles(8, -1000, 1000).toArray();
            OutlineBounds bounds = cubic(c).bounds().orElseThrow();
            double xMin = c[0], yMin = c[1], xMax = c[0], yMax = c[1];
            for (int step = 1; step <= 1000; step++) {
                double t = step / 1000.0;
                double s = 1 - t;
                double x = s * s * s * c[0] + 3 * s * s * t * c[2] + 3 * s * t * t * c[4] + t * t * t * c[6];
                double y = s * s * s * c[1] + 3 * s * s * t * c[3] + 3 * s * t * t * c[5] + t * t * t * c[7];
                xMin = Math.min(xMin, x);
                yMin = Math.min(yMin, y);
                xMax = Math.max(xMax, x);
                yMax = Math.max(yMax, y);
            }
            // The second derivative is at most 24,000. Samples are up to 0.0005 away from a turning point.
            assertBetween(xMin - 0.0031, bounds.xMin(), xMin + 1e-9);
            assertBetween(yMin - 0.0031, bounds.yMin(), yMin + 1e-9);
            assertBetween(xMax - 1e-9, bounds.xMax(), xMax + 0.0031);
            assertBetween(yMax - 1e-9, bounds.yMax(), yMax + 0.0031);
            assertEquals(bounds, cubic(c[6], c[7], c[4], c[5], c[2], c[3], c[0], c[1]).bounds().orElseThrow());
        }
    }

    // All types of outlines

    @Test
    void sameShapeHasTheSameBoundsAsQuadraticAndCubicCurve() {
        Random random = new Random(8);
        for (int i = 0; i < 1000; i++) {
            double[] q = random.ints(6, -300, 301).mapToDouble(n -> 3 * n).toArray();
            Outline quadratic = outline(contour(on(q[0], q[1]), off(q[2], q[3]), on(q[4], q[5])));
            Outline cubic = cubic(q[0], q[1], (q[0] + 2 * q[2]) / 3, (q[1] + 2 * q[3]) / 3,
                    (q[4] + 2 * q[2]) / 3, (q[5] + 2 * q[3]) / 3, q[4], q[5]);
            OutlineBounds expected = quadratic.bounds().orElseThrow();
            assertBounds(cubic, expected.xMin(), expected.yMin(), expected.xMax(), expected.yMax());
        }
    }

    @Test
    void pathsCanCombineAllTypesOfSegments() {
        BoundsSink sink = new BoundsSink();
        sink.moveTo(0, 0);
        sink.quadTo(5, -10, 10, 0);
        sink.cubicTo(110, 0, 110, 100, 10, 100);
        sink.lineTo(-3, 100);
        sink.closePath();
        assertEquals(new OutlineBounds(-3, -5, 85, 100), sink.bounds().orElseThrow());
    }

    /** Returns an outline with a single curve, given the coordinates of its four points. */
    private static CharStringOutline cubic(double... c) {
        CharStringOutline.Builder builder = new CharStringOutline.Builder();
        builder.moveTo(c[0], c[1]);
        builder.cubicTo(c[2], c[3], c[4], c[5], c[6], c[7]);
        return builder.build(0);
    }

    private static void assertBounds(Outline outline, double xMin, double yMin, double xMax, double yMax) {
        assertBounds(outline, xMin, yMin, xMax, yMax, 1e-12);
    }

    private static void assertExactBounds(Outline outline, double xMin, double yMin, double xMax, double yMax) {
        assertBounds(outline, xMin, yMin, xMax, yMax, 0);
    }

    private static void assertBounds(
            Outline outline, double xMin, double yMin, double xMax, double yMax, double tolerance) {
        OutlineBounds bounds = outline.bounds().orElseThrow();
        assertArrayEquals(new double[] { xMin, yMin, xMax, yMax },
                new double[] { bounds.xMin(), bounds.yMin(), bounds.xMax(), bounds.yMax() }, tolerance);
    }

    private static void assertBetween(double min, double actual, double max) {
        assertTrue(min <= actual && actual <= max, () -> actual + " is not between " + min + " and " + max);
    }
}
