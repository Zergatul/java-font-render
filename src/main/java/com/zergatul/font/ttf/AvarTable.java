package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Adjustments of normalized coordinates from the {@code avar} table, version 1. Each axis can have a map that
 * consists of linear segments. It always keeps the minimum, default and maximum, and only moves what is between them.
 *
 * <p>Version 2 starts with the same maps, but adds variations of the coordinates that depend on several axes. It is
 * rejected, because the maps alone would yield wrong coordinates.
 */
final class AvarTable {

    static final String TAG = "avar";

    /** Start and end points of the segments as {@linkplain Fixed 16.16 numbers}. */
    private record SegmentMap(int[] from, int[] to) {

        static final SegmentMap IDENTITY = new SegmentMap(new int[] { -Fixed.ONE, Fixed.ONE },
                new int[] { -Fixed.ONE, Fixed.ONE });
    }

    private final SegmentMap[] maps;

    private AvarTable(SegmentMap[] maps) {
        this.maps = maps;
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param axisCount number of axes in {@code fvar}, which has to be the same
     */
    static AvarTable read(FontReader table, int axisCount) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        table.skip(2); // reserved
        int count = table.readUInt16();
        if (count != axisCount) {
            throw table.error(6, "there are maps for " + count + " axes, but the font has " + axisCount);
        }
        SegmentMap[] maps = new SegmentMap[count];
        for (int i = 0; i < count; i++) {
            maps[i] = readMap(table.readSlice(table.readUInt16() * 4L, "segment map " + i));
        }
        return new AvarTable(maps);
    }

    /**
     * Reads the map of an axis. As the specification suggests, points that are out of order are ignored. Without the
     * required points at -1, 0 and 1, the axis has no map.
     */
    private static SegmentMap readMap(FontReader points) throws FontFormatException {
        int[] from = new int[points.length() / 4];
        int[] to = new int[from.length];
        int count = 0;
        while (points.remaining() > 0) {
            int x = points.readInt16() * 4; // from 2.14 to 16.16
            int y = points.readInt16() * 4;
            if (count == 0 || x > from[count - 1] && y >= to[count - 1]) {
                from[count] = x;
                to[count++] = y;
            }
        }
        for (int required = -Fixed.ONE; required <= Fixed.ONE; required += Fixed.ONE) {
            int index = Arrays.binarySearch(from, 0, count, required);
            if (index < 0 || to[index] != required) {
                return SegmentMap.IDENTITY;
            }
        }
        return new SegmentMap(Arrays.copyOf(from, count), Arrays.copyOf(to, count));
    }

    /**
     * Applies the map of an axis.
     *
     * @param value {@linkplain Fixed 16.16 number} from -1 to 1
     * @return a 16.16 number in the same range
     * @throws IndexOutOfBoundsException if there is no such axis
     */
    int map(int axis, int value) {
        SegmentMap map = maps[axis];
        int end = Arrays.binarySearch(map.from, value);
        if (end >= 0) {
            return map.to[end];
        }
        end = -end - 1;
        int start = end - 1; // The maps have points at both ends of the range.
        return map.to[start] + (int) Fixed.multiplyDivide(
                value - map.from[start], map.to[end] - map.to[start], map.from[end] - map.from[start]);
    }
}
