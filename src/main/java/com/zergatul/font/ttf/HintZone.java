package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Points that TrueType programs measure and move: those of a glyph, or the temporary ones of the twilight zone. All
 * coordinates are signed 26.6 numbers of pixels, except for the unscaled ones.
 *
 * <p>{@link HintInterpreter} only modifies zones that it has copied itself. Afterwards, they belong to a
 * {@link HintInterpreter.Result} or {@link HintState}, and nothing may change them anymore.
 */
final class HintZone {

    /** Point numbers have 16 bits. */
    static final int MAX_POINTS = 0xFFFF;

    /** Number of points after those of the outline that stand for the metrics of a glyph. */
    static final int PHANTOM_POINTS = 4;

    private static final int[] NO_CONTOURS = {};

    /** Flags of {@link #touched}. A program that moves a point along an axis touches it there, even by 0. */
    static final int TOUCHED_X = 1;
    static final int TOUCHED_Y = 2;

    // Positions that distances in the outline are measured with, and the scale to convert them to pixels as a 16.16
    // number. Measuring them before scaling avoids rounding twice. The twilight zone does not use them.
    final int[] unscaledX;
    final int[] unscaledY;
    final int scale;

    // Scaled positions before the program. Only those in the twilight zone can change.
    final int[] originalX;
    final int[] originalY;

    final int[] currentX;
    final int[] currentY;
    final byte[] touched;

    /**
     * Whether each point is on the curve. Otherwise, it is a control point of a quadratic curve. Programs can change
     * this for the glyph, but not read it. It means nothing for phantom points, which start with false, and for the
     * twilight zone.
     */
    final boolean[] onCurve;

    private final int[] contourEnds; // last point of each contour, in increasing order

    private HintZone(int[] unscaledX, int[] unscaledY, int scale, int[] originalX, int[] originalY, int[] currentX,
                     int[] currentY, byte[] touched, boolean[] onCurve, int[] contourEnds) {
        this.unscaledX = unscaledX;
        this.unscaledY = unscaledY;
        this.scale = scale;
        this.originalX = originalX;
        this.originalY = originalY;
        this.currentX = currentX;
        this.currentY = currentY;
        this.touched = touched;
        this.onCurve = onCurve;
        this.contourEnds = contourEnds;
    }

    /** Returns a zone for temporary points, which are all at the origin. */
    static HintZone twilight(int count) {
        return new HintZone(new int[0], new int[0], Fixed.ONE, new int[count], new int[count], new int[count],
                new int[count], new byte[count], new boolean[count], NO_CONTOURS);
    }

    /**
     * Returns the points of a glyph for its program. As in FreeType, the current positions of the phantom points are
     * already rounded to whole pixels, horizontally for the first two and vertically for the others. Their original
     * positions are not, and none of the points is touched.
     *
     * <p>The instructions of a composite glyph refer to components that are already scaled and hinted. For them, the
     * scale is {@link Fixed#ONE}, and all coordinates are 26.6 numbers of pixels. The contours are those of all
     * components, whose points are numbered consecutively.
     *
     * @param scale       26.6 units per font unit as a 16.16 fixed-point number, see {@link HintState#scale}
     * @param contourEnds number of the last point of each contour. Every contour has at least one point.
     * @param onCurve     whether each point of the contours is on the curve, without the phantom points. For a
     *                    composite glyph, these are the {@linkplain #onCurve results} of the components.
     * @param coordinates x and y of each point in turn, not rounded. The last {@value #PHANTOM_POINTS} are the phantom
     *                    points, which do not belong to any contour: the origin, the advance width, and their vertical
     *                    counterparts at the top and bottom.
     * @throws IllegalArgumentException if the contours do not consist of exactly the other points, if there is not
     *                                  exactly one flag for each of these, or if there are more than
     *                                  {@value #MAX_POINTS} points including the phantom points
     */
    static HintZone glyph(int scale, int[] contourEnds, boolean[] onCurve, int... coordinates) {
        HintZone zone = glyph(scale, contourEnds, coordinates);
        int count = zone.outlineCount();
        if (onCurve.length != count) {
            throw new IllegalArgumentException("There are " + onCurve.length + " flags for " + count + " points");
        }
        System.arraycopy(onCurve, 0, zone.onCurve, 0, count);
        return zone;
    }

    /** Returns the points of a glyph like the other method, but with all points of its contours on the curve. */
    static HintZone glyph(int scale, int[] contourEnds, int... coordinates) {
        HintZone zone = create(scale, contourEnds.clone(), coordinates);
        int count = zone.count() - PHANTOM_POINTS;
        int start = 0;
        for (int end : zone.contourEnds) {
            if (end < start || end >= count) {
                throw new IllegalArgumentException("A contour that starts at point " + start + " cannot end at point "
                        + end + ", the outline has " + Math.max(count, 0) + " points");
            }
            start = end + 1;
        }
        if (start != count) {
            throw new IllegalArgumentException("The contours have " + start + " points, but the glyph has "
                    + zone.count() + " including " + PHANTOM_POINTS + " phantom points");
        }
        Arrays.fill(zone.onCurve, count, zone.count(), false);
        for (int i = 0; i < 2; i++) {
            zone.currentX[count + i] = roundPhantom(zone.currentX[count + i]);
            zone.currentY[count + 2 + i] = roundPhantom(zone.currentY[count + 2 + i]);
        }
        return zone;
    }

    /** Unlike the rounding of programs, ties always go up. */
    private static int roundPhantom(int coordinate) {
        return F26Dot6.floor(coordinate + F26Dot6.ONE / 2);
    }

    /**
     * Returns points without contours that no program has moved or touched yet. All are on the curve, and they are also
     * their own unscaled positions. Use {@link #glyph} for a glyph of a font.
     *
     * @param coordinates x and y of each point in turn, as 26.6 numbers
     */
    static HintZone of(int... coordinates) {
        return scaled(Fixed.ONE, coordinates);
    }

    /**
     * Returns points without contours in font units after scaling them, which no program has moved or touched yet. All
     * are on the curve. Use {@link #glyph} for a glyph of a font.
     *
     * @param scale       26.6 units per font unit as a 16.16 fixed-point number, see {@link HintState#scale}
     * @param coordinates x and y of each point in turn
     */
    static HintZone scaled(int scale, int... coordinates) {
        return create(scale, NO_CONTOURS, coordinates);
    }

    private static HintZone create(int scale, int[] contourEnds, int[] coordinates) {
        int count = coordinates.length / 2;
        if (coordinates.length % 2 != 0) {
            throw new IllegalArgumentException("The last point has no y coordinate");
        }
        if (count > MAX_POINTS) {
            throw new IllegalArgumentException("A zone can have " + MAX_POINTS + " points, but there are " + count);
        }
        int[] unscaledX = new int[count];
        int[] unscaledY = new int[count];
        int[] x = new int[count];
        int[] y = new int[count];
        for (int i = 0; i < count; i++) {
            unscaledX[i] = coordinates[2 * i];
            unscaledY[i] = coordinates[2 * i + 1];
            x[i] = F26Dot6.scale(unscaledX[i], scale);
            y[i] = F26Dot6.scale(unscaledY[i], scale);
        }
        boolean[] onCurve = new boolean[count];
        Arrays.fill(onCurve, true);
        return new HintZone(unscaledX, unscaledY, scale, x, y, x.clone(), y.clone(), new byte[count], onCurve,
                contourEnds);
    }

    int count() {
        return currentX.length;
    }

    int contourCount() {
        return contourEnds.length;
    }

    /** Returns the first point of a contour. If this is the number of contours, it is the first phantom point. */
    int contourStart(int contour) {
        return contour == 0 ? 0 : contourEnds[contour - 1] + 1;
    }

    /** Returns the last point of a contour. */
    int contourEnd(int contour) {
        return contourEnds[contour];
    }

    /** Returns the number of points that belong to contours. They precede all others, such as phantom points. */
    int outlineCount() {
        return contourStart(contourCount());
    }

    /** Returns a copy that a program can modify. It shares the unscaled positions and contours, which never change. */
    HintZone copy() {
        return copy(count());
    }

    /** Returns a copy with another number of points, where additional ones are at the origin. */
    HintZone copy(int count) {
        return new HintZone(unscaledX, unscaledY, scale, Arrays.copyOf(originalX, count),
                Arrays.copyOf(originalY, count), Arrays.copyOf(currentX, count), Arrays.copyOf(currentY, count),
                Arrays.copyOf(touched, count), Arrays.copyOf(onCurve, count), contourEnds);
    }

    /** Makes the current position of a point also its original one. */
    void resetOriginal(int point) {
        originalX[point] = currentX[point];
        originalY[point] = currentY[point];
    }

    /** Moves a point to a new position, which is also its original one, without touching it. */
    void place(int point, int x, int y) {
        currentX[point] = x;
        currentY[point] = y;
        resetOriginal(point);
    }

    /** Returns x and y of the current position of each point in turn, for inspection. */
    int[] current() {
        return interleave(currentX, currentY);
    }

    /** Returns x and y of the original position of each point in turn, for inspection. */
    int[] original() {
        return interleave(originalX, originalY);
    }

    private static int[] interleave(int[] x, int[] y) {
        int[] coordinates = new int[2 * x.length];
        for (int i = 0; i < x.length; i++) {
            coordinates[2 * i] = x[i];
            coordinates[2 * i + 1] = y[i];
        }
        return coordinates;
    }
}
