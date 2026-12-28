package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Explicit deltas of a {@link TupleVariation} in font units, in ascending order of the points. A point with the deltas
 * 0,0 is part of the list. One without explicit deltas is not, and has another meaning: in a simple glyph, its deltas
 * have to be inferred from other points of the contour, see {@link GlyphDeltas}. Instances are immutable.
 */
final class PointDeltas {

    private static final int DELTAS_ARE_ZERO = 0x80;
    private static final int DELTAS_ARE_WORDS = 0x40;
    private static final int RUN_COUNT_MASK = 0x3F;
    private static final int MAX_RUN_LENGTH = 64;

    private final int pointCount;
    // One element for each point with deltas. Other points take no memory, since a glyph can have very many of them.
    private final int[] points;
    private final int[] xs;
    private final int[] ys;

    private PointDeltas(int pointCount, int[] points, int[] xs, int[] ys) {
        this.pointCount = pointCount;
        this.points = points;
        this.xs = xs;
        this.ys = ys;
    }

    /** Reads packed deltas for both axes. If a point occurs several times, its deltas are added up. */
    static PointDeltas read(FontReader reader, PointNumbers numbers) throws FontFormatException {
        int count = numbers.count();
        int minLength = 2 * ((count + MAX_RUN_LENGTH - 1) / MAX_RUN_LENGTH);
        if (reader.remaining() < minLength) { // Even if all are 0, each run takes a byte.
            throw reader.error(reader.position(), "there is no data for the deltas of " + count + " points");
        }
        int[] xs = readAxis(reader, count);
        int[] ys = readAxis(reader, count);
        int[] points = new int[count];
        int size = 0;
        for (int i = 0; i < count; i++) {
            int point = numbers.get(i);
            if (size > 0 && points[size - 1] == point) {
                xs[size - 1] += xs[i]; // There are too few numbers of 16 bits for an overflow.
                ys[size - 1] += ys[i];
            } else {
                points[size] = point;
                xs[size] = xs[i];
                ys[size] = ys[i];
                size++;
            }
        }
        return size == count ? new PointDeltas(numbers.pointCount(), points, xs, ys) : new PointDeltas(
                numbers.pointCount(), Arrays.copyOf(points, size), Arrays.copyOf(xs, size), Arrays.copyOf(ys, size));
    }

    private static int[] readAxis(FontReader reader, int count) throws FontFormatException {
        int[] deltas = new int[count];
        int i = 0;
        while (i < count) {
            int position = reader.position();
            int control = reader.readUInt8();
            boolean areZero = (control & DELTAS_ARE_ZERO) != 0;
            boolean areWords = (control & DELTAS_ARE_WORDS) != 0;
            int runLength = (control & RUN_COUNT_MASK) + 1;
            if (areZero && areWords) {
                // The specification does not define this. Some programs expect 32-bit numbers here, and others no data.
                throw reader.error(position, "run of deltas has conflicting flags");
            }
            if (runLength > count - i) {
                throw reader.error(position, "run of " + runLength + " deltas, but only " + (count - i) + " remain");
            }
            if (areZero) {
                i += runLength;
                continue;
            }
            for (int end = i + runLength; i < end; i++) {
                deltas[i] = areWords ? reader.readInt16() : reader.readInt8();
            }
        }
        return deltas;
    }

    /** Returns the number of points of the glyph including the phantom points, with or without explicit deltas. */
    int pointCount() {
        return pointCount;
    }

    /** Returns the number of points that have explicit deltas. */
    int size() {
        return points.length;
    }

    /** Returns the point with the given index in the list. */
    int point(int index) {
        return points[index];
    }

    /** Returns the horizontal delta of the point with the given index in the list. */
    int x(int index) {
        return xs[index];
    }

    /** Returns the vertical delta of the point with the given index in the list. */
    int y(int index) {
        return ys[index];
    }

    /** Returns the index of a point in the list, or -1 if it has no explicit deltas. */
    int indexOf(int point) {
        return Math.max(-1, Arrays.binarySearch(points, point));
    }
}
