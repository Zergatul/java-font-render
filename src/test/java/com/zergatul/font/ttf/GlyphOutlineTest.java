package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GlyphOutlineTest {

    @Test
    void emptyOutlineHasNoPaths() {
        assertPath(outline());
    }

    @Test
    void closingSuppliesTheLastLine() {
        assertPath(outline(contour(on(0, 0), on(10, 0), on(10, 20))),
                "move 0.0,0.0", "line 10.0,0.0", "line 10.0,20.0", "close");
    }

    @Test
    void lastCurveIsExplicit() {
        assertPath(outline(contour(on(0, 0), on(10, 0), off(10, 20))),
                "move 0.0,0.0", "line 10.0,0.0", "quad 10.0,20.0 0.0,0.0", "close");
    }

    @Test
    void curveCanBeFollowedByLine() {
        assertPath(outline(contour(on(0, 0), off(10, 0), on(10, 20), on(0, 20))),
                "move 0.0,0.0", "quad 10.0,0.0 10.0,20.0", "line 0.0,20.0", "close");
    }

    @Test
    void addsPointsBetweenConsecutiveControls() {
        assertPath(outline(contour(on(0, 0), off(10, 0), off(20, 10), off(20, 30), on(0, 30))),
                "move 0.0,0.0", "quad 10.0,0.0 15.0,5.0", "quad 20.0,10.0 20.0,20.0", "quad 20.0,30.0 0.0,30.0",
                "close");
    }

    @Test
    void startsAtTheLastPointIfTheFirstIsOffCurve() {
        assertPath(outline(contour(off(10, 0), on(10, 20), on(0, 0))),
                "move 0.0,0.0", "quad 10.0,0.0 10.0,20.0", "close");
        assertPath(outline(contour(off(10, 0), on(10, 20), off(0, 20), on(0, 0))),
                "move 0.0,0.0", "quad 10.0,0.0 10.0,20.0", "quad 0.0,20.0 0.0,0.0", "close");
    }

    @Test
    void startsBetweenTheLastAndFirstPointsIfBothAreOffCurve() {
        assertPath(outline(contour(off(10, 0), on(10, 20), on(5, 25), off(0, 20))),
                "move 5.0,10.0", "quad 10.0,0.0 10.0,20.0", "line 5.0,25.0", "quad 0.0,20.0 5.0,10.0", "close");
    }

    @Test
    void contourCanHaveNoOnCurvePoints() {
        assertPath(outline(contour(off(0, 0), off(10, 0), off(10, 10), off(0, 10))),
                "move 0.0,5.0", "quad 0.0,0.0 5.0,0.0", "quad 10.0,0.0 10.0,5.0", "quad 10.0,10.0 5.0,10.0",
                "quad 0.0,10.0 0.0,5.0", "close");
    }

    @Test
    void doesNotRoundCoordinates() {
        assertPath(outline(contour(on(-0.5, 1.25), off(-3, -7), off(-4, 2.5), on(-1e-5, 40000.75))),
                "move -0.5,1.25", "quad -3.0,-7.0 -3.5,-2.25", "quad -4.0,2.5 -1.0E-5,40000.75", "close");
    }

    @Test
    void contoursKeepOrderAndDirection() {
        assertPath(outline(
                        contour(on(0, 0), on(9, 0), on(9, 9)),
                        contour(off(3, 1), off(1, 3)),
                        contour(on(0, 0), on(9, 9), on(9, 0))),
                "move 0.0,0.0", "line 9.0,0.0", "line 9.0,9.0", "close",
                "move 2.0,2.0", "quad 3.0,1.0 2.0,2.0", "quad 1.0,3.0 2.0,2.0", "close",
                "move 0.0,0.0", "line 9.0,9.0", "line 9.0,0.0", "close");
    }

    @Test
    void keepsSinglePoints() {
        assertPath(outline(contour(on(1, 2)), contour(off(3, 4)), contour(on(5, 6))),
                "move 1.0,2.0", "close",
                "move 3.0,4.0", "quad 3.0,4.0 3.0,4.0", "close",
                "move 5.0,6.0", "close");
    }

    @Test
    void keepsPairsOfPoints() {
        assertPath(outline(contour(on(0, 0), on(4, 2))), "move 0.0,0.0", "line 4.0,2.0", "close");
        assertPath(outline(contour(on(0, 0), off(4, 2))), "move 0.0,0.0", "quad 4.0,2.0 0.0,0.0", "close");
        assertPath(outline(contour(off(0, 0), on(4, 2))), "move 4.0,2.0", "quad 0.0,0.0 4.0,2.0", "close");
        assertPath(outline(contour(off(0, 0), off(4, 2))),
                "move 2.0,1.0", "quad 0.0,0.0 2.0,1.0", "quad 4.0,2.0 2.0,1.0", "close");
    }

    @Test
    void keepsRepeatedPoints() {
        // The last point repeats the first one, so closing adds nothing.
        assertPath(outline(contour(on(0, 0), on(5, 5), on(5, 5), off(9, 0), off(9, 0), on(0, 0))),
                "move 0.0,0.0", "line 5.0,5.0", "line 5.0,5.0", "quad 9.0,0.0 9.0,0.0", "quad 9.0,0.0 0.0,0.0",
                "close");
        assertPath(outline(contour(on(1, 1), on(1, 1), on(1, 1))),
                "move 1.0,1.0", "line 1.0,1.0", "line 1.0,1.0", "close");
    }

    @Test
    void shapeDoesNotDependOnTheFirstPoint() {
        for (int count = 2; count <= 7; count++) {
            for (int mask = 0; mask < 1 << count; mask++) {
                List<Point> points = new ArrayList<>();
                int segmentCount = 0;
                for (int i = 0; i < count; i++) {
                    boolean onCurve = (mask >> i & 1) != 0;
                    boolean nextOnCurve = (mask >> (i + 1) % count & 1) != 0;
                    points.add(new Point(1 << i, i * i, onCurve)); // Adjacent points never coincide.
                    if (!onCurve || nextOnCurve) {
                        segmentCount++; // Each control point has its curve, and each pair of on-curve points its line.
                    }
                }
                List<String> expected = segments(points);
                assertEquals(segmentCount, expected.size(), points::toString);

                Collections.rotate(points, 1);
                List<String> actual = segments(points);
                assertEquals(segmentCount, actual.size(), points::toString);
                List<String> twice = new ArrayList<>(expected);
                twice.addAll(expected);
                assertTrue(Collections.indexOfSubList(twice, actual) >= 0, points::toString);
            }
        }
    }

    @Test
    void sinksForAllCurvesGetTheSamePath() {
        Outline outline = outline(contour(off(10, 0), on(10, 20), on(5, 25), off(0, 20)), contour(on(1, 2)));
        assertEquals("M 5 10 Q 10 0 10 20 L 5 25 Q 0 20 5 10 Z M 1 2 Z", CharStrings.Path.of(outline).toString());
    }

    record Point(double x, double y, boolean onCurve) {}

    static Point on(double x, double y) {
        return new Point(x, y, true);
    }

    static Point off(double x, double y) {
        return new Point(x, y, false);
    }

    static List<Point> contour(Point... points) {
        return List.of(points);
    }

    @SafeVarargs
    static GlyphOutline outline(List<Point>... contours) {
        int[] contourEnds = new int[contours.length];
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < contours.length; i++) {
            points.addAll(contours[i]);
            contourEnds[i] = points.size() - 1;
        }
        boolean[] onCurve = new boolean[points.size()];
        for (int i = 0; i < onCurve.length; i++) {
            onCurve[i] = points.get(i).onCurve();
        }
        return new GlyphOutline(contourEnds, onCurve,
                points.stream().mapToDouble(Point::x).toArray(),
                points.stream().mapToDouble(Point::y).toArray(), false, 0);
    }

    private static void assertPath(GlyphOutline outline, String... expected) {
        List<String> calls = new ArrayList<>();
        outline.traceTo(new QuadraticPathSink() {
            @Override
            public void moveTo(double x, double y) {
                calls.add("move " + x + "," + y);
            }

            @Override
            public void lineTo(double x, double y) {
                calls.add("line " + x + "," + y);
            }

            @Override
            public void quadTo(double controlX, double controlY, double x, double y) {
                calls.add("quad " + controlX + "," + controlY + " " + x + "," + y);
            }

            @Override
            public void closePath() {
                calls.add("close");
            }
        });
        assertEquals(List.of(expected), calls);
    }

    /** Returns the segments of a contour with both ends, including the line supplied by closing the path. */
    private static List<String> segments(List<Point> contour) {
        List<String> segments = new ArrayList<>();
        outline(contour).traceTo(new QuadraticPathSink() {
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
                add("line", x, y);
            }

            @Override
            public void quadTo(double controlX, double controlY, double x, double y) {
                add("quad " + controlX + "," + controlY, x, y);
            }

            @Override
            public void closePath() {
                if (currentX != startX || currentY != startY) {
                    add("line", startX, startY);
                }
            }

            private void add(String type, double x, double y) {
                segments.add(type + " from " + currentX + "," + currentY + " to " + x + "," + y);
                currentX = x;
                currentY = y;
            }
        });
        return segments;
    }
}
