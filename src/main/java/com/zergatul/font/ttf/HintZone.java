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

    private HintZone(int[] unscaledX, int[] unscaledY, int scale, int[] originalX, int[] originalY, int[] currentX,
                     int[] currentY, byte[] touched) {
        this.unscaledX = unscaledX;
        this.unscaledY = unscaledY;
        this.scale = scale;
        this.originalX = originalX;
        this.originalY = originalY;
        this.currentX = currentX;
        this.currentY = currentY;
        this.touched = touched;
    }

    /** Returns a zone for temporary points, which are all at the origin. */
    static HintZone twilight(int count) {
        return new HintZone(new int[0], new int[0], Fixed.ONE,
                new int[count], new int[count], new int[count], new int[count], new byte[count]);
    }

    /**
     * Returns points that no program has moved or touched yet. They are also their own unscaled positions, as for the
     * instructions of a composite glyph, which refer to components that are already hinted.
     *
     * @param coordinates x and y of each point in turn, as 26.6 numbers
     */
    static HintZone of(int... coordinates) {
        return scaled(Fixed.ONE, coordinates);
    }

    /**
     * Returns points in font units after scaling them, which no program has moved or touched yet.
     *
     * @param scale       26.6 units per font unit as a 16.16 fixed-point number, see {@link HintState#scale}
     * @param coordinates x and y of each point in turn
     */
    static HintZone scaled(int scale, int... coordinates) {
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
        return new HintZone(unscaledX, unscaledY, scale, x, y, x.clone(), y.clone(), new byte[count]);
    }

    int count() {
        return currentX.length;
    }

    /** Returns a copy that a program can modify. It shares the unscaled positions, which never change. */
    HintZone copy() {
        return copy(count());
    }

    /** Returns a copy with another number of points, where additional ones are at the origin. */
    HintZone copy(int count) {
        return new HintZone(unscaledX, unscaledY, scale, Arrays.copyOf(originalX, count),
                Arrays.copyOf(originalY, count), Arrays.copyOf(currentX, count), Arrays.copyOf(currentY, count),
                Arrays.copyOf(touched, count));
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
