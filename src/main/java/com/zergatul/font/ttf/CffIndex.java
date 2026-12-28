package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * INDEX structure of CFF version 1, an array of objects of different sizes.
 *
 * <p>Reading one only checks its header and its last offset, which define where it ends, so the cost does not depend on
 * the number of objects. The offsets of an object are checked on every access. A malformed one does not affect others.
 */
final class CffIndex {

    static final CffIndex EMPTY = new CffIndex("empty INDEX", 0, 0, null, null);

    private final String name;
    private final int count;
    private final int offsetSize;
    private final FontReader offsets; // one more than there are objects
    private final FontReader objects;

    private CffIndex(String name, int count, int offsetSize, FontReader offsets, FontReader objects) {
        this.name = name;
        this.count = count;
        this.offsetSize = offsetSize;
        this.offsets = offsets;
        this.objects = objects;
    }

    /**
     * Reads an INDEX from the current position and advances to its end. The reader can extend beyond it.
     *
     * @param name description for error messages
     */
    static CffIndex read(FontReader reader, String name) throws FontFormatException {
        int start = reader.position();
        int count = reader.readUInt16();
        if (count == 0) {
            return new CffIndex(name, 0, 0, null, null); // Nothing else is stored in this case.
        }
        int offsetSize = reader.readUInt8();
        if (offsetSize < 1 || offsetSize > 4) {
            throw reader.error(start + 2, name + " has invalid offset size " + offsetSize);
        }
        FontReader offsets = reader.readSlice((count + 1L) * offsetSize, name + " offsets");
        long first = readOffset(offsets, 0, offsetSize);
        if (first != 1) {
            throw offsets.error(0, "first offset must be 1, but it is " + first);
        }
        long end = readOffset(offsets, count, offsetSize);
        if (end < 1) {
            throw offsets.error(count * offsetSize, "invalid last offset " + end);
        }
        // Offsets are relative to the byte before the first object.
        return new CffIndex(name, count, offsetSize, offsets, reader.readSlice(end - 1, name + " objects"));
    }

    int count() {
        return count;
    }

    /**
     * Returns an independent reader that is bounded to an object, which can be empty.
     *
     * @throws FontFormatException       if the offsets of the object are malformed
     * @throws IndexOutOfBoundsException if there is no such object
     */
    FontReader get(int index) throws FontFormatException {
        Objects.checkIndex(index, count);
        long start = readOffset(offsets, index, offsetSize);
        long end = readOffset(offsets, index + 1, offsetSize);
        if (start < 1 || start > end || end - 1 > objects.length()) {
            throw offsets.error(index * offsetSize, "entry " + index + " has invalid offsets " + start + " to " + end
                    + ", the objects end at " + (objects.length() + 1L));
        }
        return objects.slice(start - 1, end - start, name + " entry " + index);
    }

    /** Does not change the position of the reader, so that an INDEX can be used from several threads. */
    private static long readOffset(FontReader offsets, int index, int size) throws FontFormatException {
        FontReader reader = offsets.slice((long) index * size, size, "INDEX offset");
        long offset = 0;
        for (int i = 0; i < size; i++) {
            offset = offset << 8 | reader.readUInt8();
        }
        return offset;
    }
}
