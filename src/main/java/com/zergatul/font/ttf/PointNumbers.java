package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Points of a glyph for which there are deltas, in ascending order. A number can occur several times, each with a delta
 * of its own. Several variations of a glyph can share the same instance, which is immutable.
 */
final class PointNumbers {

    private static final int COUNT_IS_WORD = 0x80;
    private static final int POINTS_ARE_WORDS = 0x80;
    private static final int RUN_COUNT_MASK = 0x7F;

    private final int pointCount;
    private final Optional<int[]> numbers; // empty for all points

    private PointNumbers(int pointCount, Optional<int[]> numbers) {
        this.pointCount = pointCount;
        this.numbers = numbers;
    }

    /**
     * Reads packed point numbers and advances the reader past them.
     *
     * @param pointCount number of points of the glyph, which can all be selected at once
     * @throws FontFormatException if the numbers are truncated, or if one of the points does not exist. The outline
     *                             does not match its variations then, so the other numbers are not reliable either.
     */
    static PointNumbers read(FontReader reader, int pointCount) throws FontFormatException {
        int start = reader.position();
        int count = reader.readUInt8();
        if ((count & COUNT_IS_WORD) != 0) {
            count = (count & ~COUNT_IS_WORD) << 8 | reader.readUInt8();
        }
        if (count == 0) {
            return new PointNumbers(pointCount, Optional.empty());
        }
        if (count > reader.remaining()) { // Every number takes at least one byte.
            throw reader.error(start, "there is no data for " + count + " point numbers");
        }
        int[] numbers = new int[count];
        int point = 0; // Continues across runs, and cannot overflow with less than 2^15 numbers of 16 bits.
        int i = 0;
        while (i < count) {
            int position = reader.position();
            int control = reader.readUInt8();
            int runLength = (control & RUN_COUNT_MASK) + 1;
            if (runLength > count - i) {
                throw reader.error(position, "run of " + runLength + " point numbers, but only " + (count - i)
                        + " remain");
            }
            for (int end = i + runLength; i < end; i++) {
                position = reader.position();
                point += (control & POINTS_ARE_WORDS) != 0 ? reader.readUInt16() : reader.readUInt8();
                if (point >= pointCount) {
                    throw reader.error(position, "point " + point + " does not exist, there are " + pointCount
                            + " including the phantom points");
                }
                numbers[i] = point;
            }
        }
        return new PointNumbers(pointCount, Optional.of(numbers));
    }

    /** Returns the number of points against which the point numbers were checked, including phantom points. */
    int pointCount() {
        return pointCount;
    }

    /** Returns the number of deltas for each axis, including those for the same point. */
    int count() {
        return numbers.isPresent() ? numbers.get().length : pointCount;
    }

    /** Returns the point to which the delta with the given index applies. */
    int get(int index) {
        return numbers.isPresent() ? numbers.get()[index] : index;
    }
}
