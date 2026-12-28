package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GlyphOutlineTest.Point;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.GlyphOutlineTest.*;
import static com.zergatul.font.ttf.ReferenceSupersamplingRasterizer.*;
import static org.junit.jupiter.api.Assertions.*;

class ReferenceSupersamplingRasterizerTest {

    // Placement

    @Test
    void placesMaskRelativeToTheCanvas() {
        // 2 to 4 pixels right of the origin and 1 to 4 pixels above the baseline
        GlyphOutline outline = outline(rectangle(200, 100, 400, 400));
        assertMask(rasterize(outline, 0.01, 0, 0, 8), 2, -4, "255 255", "255 255", "255 255");
        assertMask(rasterize(outline, 0.01, 10, 20, 8), 12, 16, "255 255", "255 255", "255 255");
        assertMask(rasterize(outline, 0.01, -10, -20, 8), -8, -24, "255 255", "255 255", "255 255");
    }

    @Test
    void firstRowIsTheTop() {
        // The lower left pixel is missing.
        assertMask(rasterize(outline(contour(on(0, 1), on(1, 1), on(1, 0), on(2, 0), on(2, 2), on(0, 2))), 1, 0, 0, 4),
                0, -2, "255 255", "0 255");
    }

    @Test
    void includesOverhangAndDescender() {
        assertMask(rasterize(outline(rectangle(-1, -2, 1, 1)), 1, 5, 7, 1), 4, 6, "255 255", "255 255", "255 255");
    }

    @Test
    void fractionalOriginMovesTheShape() {
        GlyphOutline outline = outline(rectangle(0, 0, 1, 1));
        // A quarter is to the right and half is below.
        assertMask(rasterize(outline, 1, 0.25, 0.5, 8), 0, -1, "96 32", "96 32");
        assertMask(rasterize(outline, 1, -0.25, -0.5, 8), -1, -2, "32 96", "32 96");
    }

    @Test
    void wholePixelsDoNotAffectCoverage() {
        GlyphOutline outline = outline(contour(on(-13, 7), off(90, 211), on(170, -31), off(33, -90)));
        PlacedMask expected = rasterize(outline, 0.07, 0.375, 0.625, 8);
        for (int offset : new int[] { -MAX_DISTANCE, -1000, -1, 1, 1000, MAX_DISTANCE - 1 }) {
            PlacedMask actual = rasterize(outline, 0.07, offset + 0.375, 0.625 - offset - 1, 8);
            assertEquals(expected.left() + offset, actual.left());
            assertEquals(expected.top() - offset - 1, actual.top());
            assertEquals(expected.mask().width(), actual.mask().width());
            assertArrayEquals(expected.mask().coverage(), actual.mask().coverage());
        }
    }

    @Test
    void maskIsRelativeToThePixelOfTheOrigin() {
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(8);
        assertMask(rasterizer.rasterize(outline(rectangle(-1, -2, 1, 1)), 1, 0, 0), -1, -1,
                "255 255", "255 255", "255 255");
        assertMask(rasterizer.rasterize(outline(rectangle(0, 0, 1, 1)), 1, 0.25, 0.5), 0, -1, "96 32", "96 32");
    }

    // Lines and coverage

    @Test
    void partiallyCoveredPixels() {
        assertMask(rasterize(outline(rectangle(0.5, 0.25, 2.25, 1)), 1, 0, 0, 4), 0, -1, "96 191 48");
    }

    @Test
    void roundsCoverageToNearest() {
        // One and three of four samples are 63.75 and 191.25. Half is 127.5.
        assertMask(rasterize(outline(rectangle(0, 0, 0.5, 0.5)), 1, 0, 0, 2), 0, -1, "64");
        assertMask(rasterize(outline(rectangle(0, 0, 0.5, 1)), 1, 0, 0, 2), 0, -1, "128");
        assertMask(rasterize(outline(contour(on(0, 0), on(1, 0), on(1, 0.5), on(0.5, 0.5), on(0.5, 1), on(0, 1))),
                1, 0, 0, 2), 0, -1, "191");
        // One of nine is 28.33.
        assertMask(rasterize(outline(rectangle(0, 0, 0.4, 0.4)), 1, 0, 0, 3), 0, -1, "28");
    }

    @Test
    void samplesAreCentered() {
        // With one sample, only the center of the pixel matters.
        assertMask(rasterize(outline(rectangle(0.4, 0.4, 0.6, 0.6)), 1, 0, 0, 1), 0, -1, "255");
        assertMask(rasterize(outline(rectangle(0, 0, 0.4, 1)), 1, 0, 0, 1), 0, -1, "0");
        assertMask(rasterize(outline(rectangle(0.3, 0.3, 0.7, 0.7)), 1, 0, 0, 2), 0, -1, "0");
    }

    @Test
    void triangleIsClosedImplicitly() {
        // The slanted edge passes through samples on the diagonal, which belong to the area on its right.
        GlyphOutline lowerRight = outline(contour(on(0, 0), on(2, 0), on(2, 2)));
        assertMask(rasterize(lowerRight, 1, 0, 0, 2), 0, -2, "0 191", "191 255");
        GlyphOutline upperLeft = outline(contour(on(0, 0), on(2, 2), on(0, 2)));
        assertMask(rasterize(upperLeft, 1, 0, 0, 2), 0, -2, "255 64", "64 0");
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 5, 8, 16, MAX_SAMPLES_PER_AXIS })
    void fullPixelsAreExactForAnySampleCount(int samples) {
        assertMask(rasterize(outline(rectangle(0, 0, 3, 2)), 1, 0, 0, samples), 0, -2, "255 255 255", "255 255 255");
    }

    // Curves

    @Test
    void curvesWithExactCrossings() {
        // y = x^2 from 0,0 to 4,16. Sample rows at y = n + 1/2 cross it at sqrt(n + 1/2).
        CoverageMask mask = rasterize(outline(contour(on(0, 0), off(2, 0), on(4, 16), on(0, 16))), 1, 0, 0, 1).mask();
        assertEquals(4, mask.width());
        assertEquals(16, mask.height());
        for (int row = 0; row < 16; row++) {
            double crossing = Math.sqrt(15.5 - row);
            for (int column = 0; column < 4; column++) {
                assertEquals(column + 0.5 < crossing ? 255 : 0, coverage(mask, column, row));
            }
        }
    }

    @Test
    void curveTurningBetweenRows() {
        // The curve peaks at 5,5 and is at the height 5 - 5s^2 at x = 5 - 5s and 5 + 5s.
        PlacedMask mask = rasterize(outline(contour(on(0, 0), off(5, 10), on(10, 0))), 1, 0, 0, 1);
        assertMask(mask, 0, -5,
                "0 0 0 255 255 255 255 0 0 0",
                "0 0 255 255 255 255 255 255 0 0",
                "0 255 255 255 255 255 255 255 255 0",
                "0 255 255 255 255 255 255 255 255 0",
                "255 255 255 255 255 255 255 255 255 255");
    }

    @Test
    void coverageApproachesTheExactArea() {
        // A rounded octagon, made of eight curves between implied points.
        List<Point> ring = new ArrayList<>();
        double radius = 1000;
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI / 4 * i;
            ring.add(off(radius * Math.cos(angle), radius * Math.sin(angle)));
        }
        // A curve cuts off a third of the triangle between a corner and the middles of the adjacent sides.
        double triangle = 0.5 * Math.pow(radius * Math.sin(Math.PI / 8), 2) * Math.sin(Math.PI * 3 / 4);
        double expected = 8 * (0.5 * radius * radius * Math.sin(Math.PI / 4) - triangle / 3);

        CoverageMask mask = rasterize(outline(ring), 0.05, 0.3, 0.7, 16).mask();
        double sum = 0;
        for (byte value : mask.coverage()) {
            sum += Byte.toUnsignedInt(value) / 255.0;
        }
        assertEquals(expected * 0.05 * 0.05, sum, 0.5);
    }

    @Test
    void matchesWindingOfFinelySampledPaths() {
        Random random = new Random(11);
        assertMatchesFinelySampledPaths(() -> {
            List<Point> contour = new ArrayList<>();
            for (int j = 0; j < 7; j++) {
                double x = random.nextDouble(-10, 10);
                double y = random.nextDouble(-10, 10);
                contour.add(random.nextInt(3) == 0 ? on(x, y) : off(x, y));
            }
            return outline(contour);
        });
    }

    private static void assertMatchesFinelySampledPaths(Supplier<Outline> outlines) {
        int inside = 0;
        int outside = 0;
        for (int i = 0; i < 60; i++) {
            Outline outline = outlines.get();
            CoverageMask mask = rasterize(outline, 1, 0, 0, 1).mask();
            List<double[]> lines = flatten(outline);
            for (int row = 0; row < mask.height(); row++) {
                for (int column = 0; column < mask.width(); column++) {
                    double x = mask.left() + column + 0.5;
                    double y = -(mask.top() + row + 0.5);
                    if (lines.stream().anyMatch(line -> Math.hypot(line[0] - x, line[1] - y) < 0.05)) {
                        continue; // Too close for the approximation to be reliable.
                    }
                    double angle = 0;
                    for (double[] line : lines) {
                        double ax = line[0] - x, ay = line[1] - y, bx = line[2] - x, by = line[3] - y;
                        angle += Math.atan2(ax * by - ay * bx, ax * bx + ay * by);
                    }
                    boolean expected = Math.round(angle / (2 * Math.PI)) != 0;
                    assertEquals(expected ? 255 : 0, coverage(mask, column, row), "outline " + i + " at " + x + "," + y);
                    if (expected) {
                        inside++;
                    } else {
                        outside++;
                    }
                }
            }
        }
        assertTrue(inside > 1000 && outside > 1000, inside + " inside, " + outside + " outside");
    }

    // Winding

    @Test
    void oppositeDirectionMakesHole() {
        assertMask(rasterize(outline(rectangle(0, 0, 3, 3), reversed(rectangle(1, 1, 2, 2))), 1, 0, 0, 4), 0, -3,
                "255 255 255", "255 0 255", "255 255 255");
    }

    @Test
    void sameDirectionStaysFilled() {
        assertMask(rasterize(outline(rectangle(0, 0, 3, 3), rectangle(1, 1, 2, 2)), 1, 0, 0, 4), 0, -3,
                "255 255 255", "255 255 255", "255 255 255");
    }

    @Test
    void overlapIsCountedOnce() {
        // Both cover half of the middle pixel, partly the same area.
        assertMask(rasterize(outline(rectangle(0, 0, 1.5, 1), rectangle(1.25, 0, 3, 1)), 1, 0, 0, 4), 0, -1,
                "255 255 255");
        assertMask(rasterize(outline(rectangle(0, 0, 1.5, 1), rectangle(0, 0, 1.5, 1)), 1, 0, 0, 4), 0, -1, "255 128");
    }

    @Test
    void oppositeDirectionsCancelWhereTheyOverlap() {
        assertMask(rasterize(outline(rectangle(0, 0, 2, 1), reversed(rectangle(1, 0, 3, 1))), 1, 0, 0, 4), 0, -1,
                "255 0 255");
    }

    @Test
    void identicalContoursInOppositeDirectionsCancelCompletely() {
        Random random = new Random(5);
        for (int i = 0; i < 200; i++) {
            List<Point> contour = randomContour(random);
            CoverageMask mask = rasterize(outline(contour, reversed(contour)), 0.37, 0.1, 0.2, 3).mask();
            assertArrayEquals(new byte[mask.width() * mask.height()], mask.coverage());
        }
    }

    @Test
    void coverageDoesNotDependOnDirectionOrStartOfContour() {
        Random random = new Random(3);
        for (int i = 0; i < 200; i++) {
            List<Point> contour = randomContour(random);
            byte[] expected = rasterize(outline(contour), 0.37, 0.1, 0.2, 3).mask().coverage();
            assertArrayEquals(expected, rasterize(outline(reversed(contour)), 0.37, 0.1, 0.2, 3).mask().coverage());
            List<Point> rotated = new ArrayList<>(contour.subList(2, contour.size()));
            rotated.addAll(contour.subList(0, 2));
            assertArrayEquals(expected, rasterize(outline(rotated), 0.37, 0.1, 0.2, 3).mask().coverage());
        }
    }

    // Edges exactly on samples. With one sample per pixel, samples are at 0.5, 1.5 and so on.

    @Test
    void includesLeftAndTopEdgesOnly() {
        assertMask(rasterize(outline(rectangle(0.5, 0.5, 2.5, 2.5)), 1, 0, 0, 1), 0, -3,
                "255 255 0", "255 255 0", "0 0 0");
    }

    @Test
    void adjacentShapesShareNoSamples() {
        List<Point> left = contour(on(0, 0), off(4, 2), on(2, 5), on(3.5, 8), on(0, 8));
        List<Point> right = contour(on(0, 0), off(4, 2), on(2, 5), on(3.5, 8), on(8, 8), on(8, 0));
        CoverageMask a = rasterize(outline(left), 1, 0, 0, 1).mask();
        CoverageMask b = rasterize(outline(right), 1, 0, 0, 1).mask();
        assertEquals(a.height(), b.height());
        for (int row = 0; row < 8; row++) {
            for (int column = 0; column < 8; column++) {
                int covered = (column < a.width() ? coverage(a, column, row) : 0) + coverage(b, column, row);
                assertEquals(255, covered, column + "," + row);
            }
        }
    }

    @Test
    void verticesOnSampleRowsCountOnce() {
        // The left and right corners are on the middle row, the others on the first and last.
        assertMask(rasterize(outline(contour(on(0, 1.5), on(1.5, 0.5), on(3, 1.5), on(1.5, 2.5))), 1, 0, 0, 1), 0, -3,
                "0 0 0", "255 255 255", "0 0 0");
        // Two triangles meet at a sample in the middle. Their slanted edges pass through all other samples in the
        // corners, which are outside of the left triangle and inside the right one.
        assertMask(rasterize(outline(contour(
                on(0, 0), on(1.5, 1.5), on(3, 0), on(3, 3), on(1.5, 1.5), on(0, 3))), 1, 0, 0, 1), 0, -3,
                "0 0 255", "255 255 255", "0 0 255");
    }

    @Test
    void curveMeetingLineAtTopVertexHasExactlyTheSameCrossing() {
        // Solving for the parameter at this endpoint gives slightly less than 1 in double precision.
        // The curve and closing line must still meet at the sample in the top left pixel.
        GlyphOutline outline = outline(contour(on(0.5, 0.5), off(5.5, -2.44), on(0.5, -2.5)));
        assertMask(rasterize(outline, 1, 0, 0, 1), 0, -1,
                "0 0 0", "255 255 0", "255 255 255", "0 0 0");
    }

    @Test
    void collinearCurveAndClosingLineCancelAtSamples() {
        // The control can also take the curve past the endpoint and back along the same line.
        for (int control : new int[] { -1, 1, 3 }) {
            GlyphOutline outline = outline(contour(on(0, 0), off(control, control), on(1, 1)));
            CoverageMask mask = rasterize(outline, 1, 0, 0, 1).mask();
            assertArrayEquals(new byte[mask.width() * mask.height()], mask.coverage());
        }
    }

    @Test
    void curvesTouchingSampleRowsLeaveNoStreaks() {
        // The curves turn exactly on the row of samples at y = 1.5, from below and from above.
        GlyphOutline below = outline(contour(on(0, 0), off(2, 3), on(4, 0)));
        assertMask(rasterize(below, 1, 0, 0, 1), 0, -2, "0 0 0 0", "255 255 255 255");
        GlyphOutline above = outline(contour(on(0, 3), off(2, 0), on(4, 3)));
        assertMask(rasterize(above, 1, 0, 0, 1), 0, -3, "255 255 255 255", "0 0 0 0");
        // They remain visible as part of a larger shape.
        GlyphOutline cut = outline(contour(on(0, 0), off(2, 3), on(4, 0), on(6, 0), on(6, 3), on(0, 3)));
        assertMask(rasterize(cut, 1, 0, 0, 1), 0, -3,
                "255 255 255 255 255 255", "255 255 255 255 255 255", "0 0 0 0 255 255");
    }

    // Degenerate shapes

    @Test
    void outlineWithoutContoursIsEmpty() {
        assertSame(CoverageMask.EMPTY, rasterize(outline(), 1, 5.5, 5.5, 8).mask());
    }

    @Test
    void outlineWithoutAreaIsEmpty() {
        for (List<Point> contour : List.of(
                contour(on(3.5, 4.5)),
                contour(off(3.5, 4.5)),
                contour(on(1.5, 0), on(1.5, 9)),
                contour(on(0, 1.5), off(4, 1.5), on(9, 1.5)))) {
            assertSame(CoverageMask.EMPTY, rasterize(outline(contour), 1, 0, 0, 1).mask());
        }
        assertSame(CoverageMask.EMPTY, rasterize(outline(rectangle(0, 0, 1, 1)), Double.MIN_VALUE, 0.5, 0.5, 1).mask());
    }

    @Test
    void contoursWithoutAreaDrawNothing() {
        // A slanted line there and back, through samples, a curve that returns the same way, and a point.
        for (List<Point> contour : List.of(
                contour(on(0, 0), on(3, 3)), contour(on(0, 0), off(6, 6)), contour(on(0, 0), on(0, 0), on(3, 3)))) {
            PlacedMask mask = rasterize(outline(contour, contour(on(1.5, 1.5))), 1, 0, 0, 1);
            assertMask(mask, 0, -3, "0 0 0", "0 0 0", "0 0 0");
        }
    }

    @Test
    void repeatedPointsChangeNothing() {
        assertMask(rasterize(outline(contour(
                on(0, 0), on(0, 0), off(0, 0), on(0, 0), on(2, 0), on(2, 2), on(2, 2), on(0, 2), on(0, 0))), 1, 0, 0, 8),
                0, -2, "255 255", "255 255");
    }

    @Test
    void rendersTransformedComponents() throws IOException {
        Data composite = new Data().header(-1).int16(XY).int16(1).int8(2, 1);
        Data square = new Data().header(1).int16(2).int16(0).int8(1, 1, 1)
                .int16(0).int16(2).int16(0)
                .int16(0).int16(0).int16(2);
        assertMask(rasterize(GlyfTableTest.table(composite, square).outline(0), 1, 0, 0, 2), 2, -3,
                "0 191", "191 255");
    }

    // Cubic curves

    @Test
    void cubicCurveWithExactCrossings() {
        // x = 48t^2(3 - 2t) and y = 24t(1 - t). The samples at y = 4.5 cross it at t = 1/4 and 3/4, where x is 7.5
        // and 40.5. The first one is inside, and the last one is not.
        CoverageMask mask = rasterize(path("M 0 0 C 0 8 48 8 48 0 Z"), 1, 0, 0, 1).mask();
        assertEquals(6, mask.height());
        for (int column = 0; column < 48; column++) {
            assertEquals(column >= 7 && column < 40 ? 255 : 0, coverage(mask, column, 1), "column " + column);
        }
    }

    @Test
    void cubicCurveCanCrossARowThreeTimes() {
        // x = 48t - 11.5 and y = 96(t - 1/4)(t - 1/2)(t - 3/4) + 10.5, which crosses the row at 0.5, 12.5 and 24.5.
        String curve = "C 4.5 23.5 20.5 -2.5 36.5 19.5";
        CoverageMask below = rasterize(path("M -11.5 1.5 " + curve + " L 36.5 -9.5 L -11.5 -9.5 Z"), 1, 0, 0, 1).mask();
        CoverageMask above = rasterize(path("M -11.5 1.5 " + curve + " L 36.5 29.5 L -11.5 29.5 Z"), 1, 0, 0, 1).mask();
        int row = -11 - below.top();
        assertEquals(-12, below.left());
        for (int column = 0; column < 48; column++) {
            boolean inside = column >= 12 && column < 24 || column >= 36;
            assertEquals(inside ? 255 : 0, coverage(below, column, row), "column " + column);
            assertEquals(inside ? 0 : 255, coverage(above, column, -11 - above.top()), "column " + column);
        }
    }

    @Test
    void cubicCurvesTouchingSampleRowsLeaveNoStreaks() {
        // They turn exactly on the row of samples at y = 1.5, as in the test of quadratic curves.
        assertMask(rasterize(path("M 0 0 C 0 2 4 2 4 0 Z"), 1, 0, 0, 1), 0, -2, "0 0 0 0", "255 255 255 255");
        assertMask(rasterize(path("M 0 3 C 0 1 4 1 4 3 Z"), 1, 0, 0, 1), 0, -3, "255 255 255 255", "0 0 0 0");
        assertMask(rasterize(path("M 0 0 C 0 2 4 2 4 0 L 6 0 L 6 3 L 0 3 Z"), 1, 0, 0, 1), 0, -3,
                "255 255 255 255 255 255", "255 255 255 255 255 255", "0 0 0 0 255 255");
    }

    @Test
    void cubicCurveStoppingOnASample() {
        // It is horizontal at 2.5, 2.5 without turning back. This sample is to its right. In the rows next to it, the
        // curve is at x = 4.76 and 0.24.
        String curve = "C 0 5 5 0 5 5";
        assertMask(rasterize(path("M 0 0 " + curve + " L 0 5 Z"), 1, 0, 0, 1), 0, -5,
                "255 255 255 255 255", "255 255 255 255 255", "255 255 0 0 0", "0 0 0 0 0", "0 0 0 0 0");
        assertMask(rasterize(path("M 0 0 " + curve + " L 5 0 Z"), 1, 0, 0, 1), 0, -5,
                "0 0 0 0 0", "0 0 0 0 0", "0 0 255 255 255", "255 255 255 255 255", "255 255 255 255 255");
    }

    @Test
    void cubicVerticesOnSampleRowsCountOnce() {
        // The outermost points on all four sides are on samples. Only the left one is inside.
        assertMask(rasterize(path("M 0.5 2.5 C 0.5 1.5 1.5 0.5 2.5 0.5 C 3.5 0.5 4.5 1.5 4.5 2.5 "
                        + "C 4.5 3.5 3.5 4.5 2.5 4.5 C 1.5 4.5 0.5 3.5 0.5 2.5 Z"), 1, 0, 0, 1), 0, -5,
                "0 0 0 0 0", "0 255 255 255 0", "255 255 255 255 0", "0 255 255 255 0", "0 0 0 0 0");
        // A curve and a line meet at the sample in the top left pixel.
        assertMask(rasterize(path("M 0.5 0.5 C 3.5 -1 3.5 -2 0.5 -2.5 Z"), 1, 0, 0, 1), 0, -1,
                "0 0 0", "255 255 0", "255 255 255", "0 0 0");
    }

    @Test
    void cubicCurvesMatchWindingOfFinelySampledPaths() {
        Random random = new Random(12);
        assertMatchesFinelySampledPaths(() -> {
            CharStringOutline.Builder builder = new CharStringOutline.Builder();
            for (int i = 0; i < 2; i++) {
                double[] c = random.doubles(14, -10, 10).toArray();
                builder.moveTo(c[0], c[1]);
                builder.cubicTo(c[2], c[3], c[4], c[5], c[6], c[7]);
                builder.cubicTo(c[8], c[9], c[10], c[11], c[12], c[13]);
            }
            return builder.build(0);
        });
    }

    @Test
    void cubicCoverageApproachesTheExactArea() {
        // An ellipse, a loop that ends where it starts, and a curve with two vertical turning points
        assertArea("M 1000 0 C 1000 331 776 600 500 600 C 224 600 0 331 0 0 C 0 -331 224 -600 500 -600 "
                + "C 776 -600 1000 -331 1000 0 Z");
        assertArea("M 0 0 C 1200 1500 -1200 1500 0 0 Z");
        assertArea("M 0 0 C 300 1500 600 -900 900 600 L 900 -900 L 0 -900 Z");
    }

    /** The outline must not overlap itself. */
    private static void assertArea(String text) {
        double expected = 0;
        for (double[] line : flatten(path(text))) {
            expected += (line[0] * line[3] - line[2] * line[1]) / 2;
        }
        double sum = 0;
        for (byte value : rasterize(path(text), 0.05, 0.3, 0.7, 16).mask().coverage()) {
            sum += Byte.toUnsignedInt(value) / 255.0;
        }
        assertEquals(Math.abs(expected) * 0.05 * 0.05, sum, 0.5);
    }

    @Test
    void cubicCoverageDoesNotDependOnDirectionOrStartOfContour() {
        Random random = new Random(13);
        for (int i = 0; i < 500; i++) {
            double[] curves = randomCurves(random);
            byte[] expected = rasterize(cubics(curves), 0.37, 0.1, 0.2, 3).mask().coverage();
            assertArrayEquals(expected, rasterize(cubics(reversed(curves)), 0.37, 0.1, 0.2, 3).mask().coverage());
            // Start with the second curve.
            double[] rotated = new double[curves.length];
            System.arraycopy(curves, 6, rotated, 0, curves.length - 6);
            System.arraycopy(curves, 0, rotated, curves.length - 6, 6);
            assertArrayEquals(expected, rasterize(cubics(rotated), 0.37, 0.1, 0.2, 3).mask().coverage());
        }
    }

    @Test
    void identicalCubicContoursInOppositeDirectionsCancelCompletely() {
        Random random = new Random(14);
        for (int i = 0; i < 500; i++) {
            double[] curves = randomCurves(random);
            for (double scale : new double[] { 1, 0.37 }) {
                assertNoCoverage(rasterize(cubics(curves, reversed(curves)), scale, 0.1, 0.2, 3));
                // A curve that ends where it starts
                double[] loop = { curves[0], curves[1], curves[2], curves[3], curves[4], curves[5] };
                assertNoCoverage(rasterize(cubics(loop, reversed(loop)), scale, 0.5, 0.5, 1));
            }
        }
    }

    @Test
    void closedCubicCurveEnclosesAnArea() {
        // At y = 2.5, 1.5 and 0.5, it extends from x = 2 to either side by 2.04, 2.12 and 0.91.
        for (String loop : List.of("M 2 0 C 10 4 -6 4 2 0 Z", "M 2 0 C -6 4 10 4 2 0 Z")) {
            assertMask(rasterize(path(loop), 1, 0, 0, 1), -1, -3,
                    "0 255 255 255 255 0", "0 255 255 255 255 0", "0 0 255 255 0 0");
        }
    }

    @Test
    void adjacentCubicShapesShareNoSamples() {
        // Small whole coordinates make samples exactly on the curves likely. The curves only go up, so that they
        // divide the area between the lines on both sides.
        Random random = new Random(15);
        for (int i = 0; i < 500; i++) {
            int[] x = random.ints(7, 0, 9).toArray();
            int[] y = random.ints(4, 0, 5).toArray();
            String curves = "M %d 0 C %d %d %d %d %d 4 C %d %d %d %d %d 8".formatted(
                    x[0], x[1], Math.min(y[0], y[1]), x[2], Math.max(y[0], y[1]), x[3],
                    x[4], 4 + Math.min(y[2], y[3]), x[5], 4 + Math.max(y[2], y[3]), x[6]);
            PlacedMask left = rasterize(path(curves + " L -1 8 L -1 0 Z"), 2, 0.5, 0.5, 1);
            PlacedMask right = rasterize(path(curves + " L 9 8 L 9 0 Z"), 2, 0.5, 0.5, 1);
            // Samples are at multiples of a half, from the top edge at 8 and the left edge at -1.
            for (int row = -16; row < 0; row++) {
                for (int column = -2; column < 18; column++) {
                    assertEquals(255, coverageAt(left, column, row) + coverageAt(right, column, row),
                            curves + " at " + column + "," + row);
                }
            }
        }
    }

    @Test
    void straightCubicCurveAndClosingLineCancelAtSamples() {
        for (double scale : new double[] { 1, 0.1, 0.5, 0.7 }) {
            for (int[] control : new int[][] { { 10, 20 }, { 20, 10 }, { 0, 0 }, { 30, 30 }, { -10, 40 }, { 40, -10 } }) {
                CharStringOutline.Builder builder = new CharStringOutline.Builder();
                builder.moveTo(0, 0);
                builder.cubicTo(control[0], control[0], control[1], control[1], 30, 30);
                assertNoCoverage(rasterize(builder.build(0), scale, 0, 0, 1));
            }
        }
        // This one returns to its start.
        assertNoCoverage(rasterize(path("M 0 0 C 3 6 3 6 0 0 Z"), 1, 0, 0, 1));
    }

    @Test
    void degenerateCubicCurves() {
        assertSame(CoverageMask.EMPTY, rasterize(path("M 3 4 C 3 4 3 4 3 4 Z"), 1, 0, 0, 1).mask());
        assertSame(CoverageMask.EMPTY, rasterize(path("M 0 1.5 C 9 1.5 -5 1.5 4 1.5 Z"), 1, 0, 0, 1).mask());
        assertSame(CoverageMask.EMPTY, rasterize(path("M 1.5 0 C 1.5 9 1.5 -5 1.5 4 Z"), 1, 0, 0, 1).mask());
        assertSame(CoverageMask.EMPTY, rasterize(new CharStringOutline.Builder().build(0), 1, 0, 0, 1).mask());
        // A square with lines as curves and points as curves
        assertMask(rasterize(path("M 0 0 C 0 0 0 0 0 0 C 0 0 2 0 2 0 C 2 1 2 1 2 2 L 2 2 C 2 2 2 2 2 2 C 1 2 1 2 0 2 "
                + "C 0 2 0 2 0 2 Z"), 1, 0, 0, 8), 0, -2, "255 255", "255 255");
    }

    @Test
    void sameShapeAsQuadraticAndCubicCurve() {
        Random random = new Random(16);
        for (int i = 0; i < 300; i++) {
            // Multiples of 3 keep the control points of the cubic curve exact.
            int[] q = random.ints(6, -10, 11).map(n -> 3 * n).toArray();
            Outline quadratic = path("M %d %d Q %d %d %d %d Z".formatted(q[0], q[1], q[2], q[3], q[4], q[5]));
            Outline cubic = path("M %d %d C %d %d %d %d %d %d Z".formatted(q[0], q[1],
                    (q[0] + 2 * q[2]) / 3, (q[1] + 2 * q[3]) / 3, (q[4] + 2 * q[2]) / 3, (q[5] + 2 * q[3]) / 3,
                    q[4], q[5]));
            // The position avoids samples on the curve.
            assertArrayEquals(rasterize(quadratic, 0.71, 0.123, 0.456, 4).mask().coverage(),
                    rasterize(cubic, 0.71, 0.123, 0.456, 4).mask().coverage());
        }
    }

    @Test
    void outlineCanCombineAllTypesOfSegments() {
        // The quadratic and cubic curve have the same shape in opposite directions, at the top and at the bottom.
        Outline outline = path("M 0 0 C 2 4 4 4 6 0 L 6 9 Q 3 15 0 9 Z");
        assertMask(rasterize(outline, 1, 0, 0, 1), 0, -12,
                "0 0 255 255 0 0", "0 255 255 255 255 0", "255 255 255 255 255 255", "255 255 255 255 255 255",
                "255 255 255 255 255 255", "255 255 255 255 255 255", "255 255 255 255 255 255",
                "255 255 255 255 255 255", "255 255 255 255 255 255", "255 255 0 0 255 255", "255 0 0 0 0 255",
                "0 0 0 0 0 0");
    }

    @Test
    void scaleIsInPixelsPerUnitOfTheOutline() {
        PlacedMask expected = rasterize(path("M 0 0 C 0 8 16 8 16 0 Z"), 1, 0.25, 0.5, 4);
        PlacedMask large = rasterize(path("M 0 0 C 0 2048 4096 2048 4096 0 Z"), 1 / 256.0, 0.25, 0.5, 4);
        PlacedMask small = rasterize(path("M 0 0 C 0 0.0078125 0.015625 0.0078125 0.015625 0 Z"), 1024, 0.25, 0.5, 4);
        for (PlacedMask actual : List.of(large, small)) {
            assertEquals(expected.top(), actual.top());
            assertArrayEquals(expected.mask().coverage(), actual.mask().coverage());
        }
        for (int exponent : new int[] { -1000, 1000 }) {
            CharStringOutline.Builder builder = new CharStringOutline.Builder();
            double unit = Math.scalb(1.0, exponent);
            builder.moveTo(0, 0);
            builder.cubicTo(0, 8 * unit, 16 * unit, 8 * unit, 16 * unit, 0);
            assertArrayEquals(expected.mask().coverage(),
                    rasterize(builder.build(0), 1 / unit, 0.25, 0.5, 4).mask().coverage());
        }
    }

    @Test
    void rejectsNonFiniteCubicControls() {
        for (double value : new double[] { Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN }) {
            CharStringOutline.Builder builder = new CharStringOutline.Builder();
            builder.moveTo(0, 0);
            builder.cubicTo(0, value, 1, 2, 3, 4);
            assertRejected(builder.build(0), 1, 0, 0, 8);
        }
    }

    @Test
    void limitsApplyToTheExtentOfCubicCurves() {
        // The control points are too far away, but the curve is not.
        assertEquals(MAX_SIZE, rasterize(path("M 0 0 C 0 10922 1 10922 1 0 Z"), 1, 0, 0, 1).mask().height());
        assertRejected(path("M 0 0 C 0 10924 1 10924 1 0 Z"), 1, 0, 0, 1);
        assertRejected(path("M 0 0 C 0 1e300 1 1e300 1 0 Z"), 1, 0, 0, 1);
    }

    // Invalid arguments and limits

    @ParameterizedTest
    @ValueSource(doubles = { 0, -0.0, -1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejectsInvalidScale(double scale) {
        assertRejected(outline(), scale, 0, 0, 8);
    }

    @ParameterizedTest
    @ValueSource(doubles = { -1, -Double.MIN_VALUE, 1, 1.5, Double.NaN, Double.POSITIVE_INFINITY })
    void rejectsInvalidFraction(double fraction) {
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(8);
        assertThrows(IllegalArgumentException.class, () -> rasterizer.rasterize(outline(), 1, fraction, 0));
        assertThrows(IllegalArgumentException.class, () -> rasterizer.rasterize(outline(), 1, 0, fraction));
    }

    @Test
    void acceptsAllFractionsBelowOne() {
        CoverageMask mask = new ReferenceSupersamplingRasterizer(1)
                .rasterize(outline(rectangle(0, 0, 1, 1)), 1, Math.nextDown(1.0), -0.0);
        assertMask(mask, 0, -1, "0 255");
    }

    @ParameterizedTest
    @ValueSource(doubles = { MAX_DISTANCE + 1.0, -MAX_DISTANCE - 1.0, Double.NaN, Double.POSITIVE_INFINITY })
    void rejectsInvalidOrigin(double position) {
        assertRejected(outline(), 1, position, 0, 8);
        assertRejected(outline(), 1, 0, position, 8);
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, MAX_SAMPLES_PER_AXIS + 1, Integer.MAX_VALUE })
    void rejectsInvalidSampleCount(int samples) {
        assertThrows(IllegalArgumentException.class, () -> new ReferenceSupersamplingRasterizer(samples));
    }

    @Test
    void limitsMaskSize() {
        assertEquals(MAX_SIZE, rasterize(outline(rectangle(0, 0, MAX_SIZE, 1)), 1, 0, 0, 1).mask().width());
        assertEquals(MAX_SIZE, rasterize(outline(rectangle(0, 0, 1, MAX_SIZE)), 1, 0, 0, 1).mask().height());
        // A fractional position can require one more pixel.
        assertRejected(outline(rectangle(0, 0, MAX_SIZE, 1)), 1, 0.5, 0, 1);
        assertRejected(outline(rectangle(0, 0, 1, MAX_SIZE)), 1, 0, 0.5, 1);
        assertRejected(outline(rectangle(-MAX_DISTANCE, -MAX_DISTANCE, MAX_DISTANCE, MAX_DISTANCE)), 1, 0, 0, 1);
    }

    @Test
    void limitsDistance() {
        PlacedMask mask = rasterize(
                outline(rectangle(MAX_DISTANCE - 1, -MAX_DISTANCE, MAX_DISTANCE, 1 - MAX_DISTANCE)),
                1, MAX_DISTANCE, MAX_DISTANCE, 8);
        assertMask(mask, Integer.MAX_VALUE, Integer.MAX_VALUE, "255");
        assertRejected(outline(rectangle(MAX_DISTANCE, 0, MAX_DISTANCE + 1.0, 1)), 1, 0, 0, 1);
        assertRejected(outline(rectangle(0, 0, 1, 1)), Double.MAX_VALUE, 0, 0, 1);
        assertRejected(outline(rectangle(0, 0, 10, 10)), Double.MAX_VALUE, 0, 0, 1);
    }

    private static void assertRejected(Outline outline, double scale, double x, double y, int samples) {
        assertThrows(IllegalArgumentException.class, () -> rasterize(outline, scale, x, y, samples));
    }

    /** Renders at an unrestricted position on the canvas. */
    private static PlacedMask rasterize(Outline outline, double scale, double x, double baselineY, int samples) {
        GlyphPosition position = GlyphPosition.unrestricted(x, baselineY);
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(samples);
        return rasterizer.rasterizeAt(outline, scale, position);
    }

    private static void assertMask(PlacedMask placed, int left, int top, String... expectedRows) {
        assertCoverage(placed.mask(), expectedRows);
        assertEquals(left, placed.left(), "left");
        assertEquals(top, placed.top(), "top");
    }

    private static void assertMask(CoverageMask mask, int left, int top, String... expectedRows) {
        assertCoverage(mask, expectedRows);
        assertEquals(left, mask.left(), "left");
        assertEquals(top, mask.top(), "top");
    }

    private static void assertCoverage(CoverageMask mask, String... expectedRows) {
        List<String> rows = new ArrayList<>();
        for (int row = 0; row < mask.height(); row++) {
            List<String> values = new ArrayList<>();
            for (int column = 0; column < mask.width(); column++) {
                values.add(Integer.toString(coverage(mask, column, row)));
            }
            rows.add(String.join(" ", values));
        }
        assertEquals(List.of(expectedRows), rows);
        assertEquals(mask.width() * mask.height(), mask.coverage().length);
    }

    private static int coverage(CoverageMask mask, int column, int row) {
        return Byte.toUnsignedInt(mask.coverage()[row * mask.width() + column]);
    }

    private static List<Point> rectangle(double xMin, double yMin, double xMax, double yMax) {
        return contour(on(xMin, yMin), on(xMax, yMin), on(xMax, yMax), on(xMin, yMax));
    }

    private static List<Point> reversed(List<Point> contour) {
        return contour.reversed();
    }

    private static int coverageAt(PlacedMask placed, int x, int y) {
        int column = x - placed.left();
        int row = y - placed.top();
        CoverageMask mask = placed.mask();
        return column >= 0 && row >= 0 && column < mask.width() && row < mask.height()
                ? coverage(mask, column, row) : 0;
    }

    private static void assertNoCoverage(PlacedMask placed) {
        CoverageMask mask = placed.mask();
        assertArrayEquals(new byte[mask.width() * mask.height()], mask.coverage());
    }

    /** Returns an outline of the kind that {@link CharStrings.Path} describes, with any types of segments. */
    private static Outline path(String text) {
        List<String> tokens = List.of(text.split(" "));
        return new Outline() {
            @Override
            public int contourCount() {
                return (int) tokens.stream().filter("M"::equals).count();
            }

            @Override
            public int pointCount() {
                return (int) tokens.stream().filter(token -> !token.matches("[A-Z]")).count() / 2;
            }

            @Override
            public void traceTo(PathSink sink) {
                Iterator<String> iterator = tokens.iterator();
                DoubleSupplier next = () -> Double.parseDouble(iterator.next());
                while (iterator.hasNext()) {
                    switch (iterator.next()) {
                        case "M" -> sink.moveTo(next.getAsDouble(), next.getAsDouble());
                        case "L" -> sink.lineTo(next.getAsDouble(), next.getAsDouble());
                        case "Q" -> sink.quadTo(next.getAsDouble(), next.getAsDouble(), next.getAsDouble(),
                                next.getAsDouble());
                        case "C" -> sink.cubicTo(next.getAsDouble(), next.getAsDouble(), next.getAsDouble(),
                                next.getAsDouble(), next.getAsDouble(), next.getAsDouble());
                        default -> sink.closePath();
                    }
                }
            }
        };
    }

    /**
     * Returns an outline with contours that consist of curves only. Each curve has the coordinates of its start and
     * both control points, and ends where the next one starts.
     */
    private static Outline cubics(double[]... contours) {
        CharStringOutline.Builder builder = new CharStringOutline.Builder();
        for (double[] c : contours) {
            builder.moveTo(c[0], c[1]);
            for (int i = 0; i < c.length; i += 6) {
                int end = (i + 6) % c.length;
                builder.cubicTo(c[i + 2], c[i + 3], c[i + 4], c[i + 5], c[end], c[end + 1]);
            }
        }
        return builder.build(0);
    }

    private static double[] randomCurves(Random random) {
        return random.ints(6 * random.nextInt(2, 4), -20, 20).asDoubleStream().toArray();
    }

    /** Returns the same contour of curves in the opposite direction, but with the same start. */
    private static double[] reversed(double[] curves) {
        double[] result = curves.clone();
        for (int i = 2; i < curves.length; i += 2) {
            result[i] = curves[curves.length - i];
            result[i + 1] = curves[curves.length - i + 1];
        }
        return result;
    }

    private static List<Point> randomContour(Random random) {
        List<Point> contour = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            // Whole coordinates in a small range make equal and aligned points likely.
            contour.add(new Point(random.nextInt(-20, 20), random.nextInt(-20, 20), random.nextBoolean()));
        }
        return contour;
    }

    /** Converts paths to lines short enough that no point of a path is more than 0.05 away from the start of one. */
    private static List<double[]> flatten(Outline outline) {
        List<double[]> lines = new ArrayList<>();
        outline.traceTo(new PathSink() {
            private double startX;
            private double startY;
            private double currentX;
            private double currentY;

            @Override
            public void moveTo(double x, double y) {
                startX = currentX = x;
                startY = currentY = y;
            }

            @Override
            public void lineTo(double x, double y) {
                quadTo((currentX + x) / 2, (currentY + y) / 2, x, y);
            }

            @Override
            public void quadTo(double controlX, double controlY, double x, double y) {
                cubicTo((currentX + 2 * controlX) / 3, (currentY + 2 * controlY) / 3,
                        (x + 2 * controlX) / 3, (y + 2 * controlY) / 3, x, y);
            }

            @Override
            public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                                double y) {
                double fromX = currentX;
                double fromY = currentY;
                int steps = 1000;
                for (int i = 1; i <= steps; i++) {
                    double t = (double) i / steps;
                    double s = 1 - t;
                    double nextX = s * s * s * fromX + 3 * s * s * t * control1X + 3 * s * t * t * control2X
                            + t * t * t * x;
                    double nextY = s * s * s * fromY + 3 * s * s * t * control1Y + 3 * s * t * t * control2Y
                            + t * t * t * y;
                    lines.add(new double[] { currentX, currentY, nextX, nextY });
                    currentX = nextX;
                    currentY = nextY;
                }
            }

            @Override
            public void closePath() {
                lineTo(startX, startY);
            }
        });
        return lines;
    }
}
