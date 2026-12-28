package com.zergatul.font.ttf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Bounded big-endian cursor over in-memory font data.
 * Positions are relative to the start of this reader. Slices share the bytes but have their own bounds and position.
 */
final class FontReader {

    private final byte[] data;
    private final String name;
    private final int start;
    private final int length;
    private int position;

    /** Wraps the array without copying it. */
    FontReader(byte[] data) {
        this(data, "font file", 0, data.length);
    }

    private FontReader(byte[] data, String name, int start, int length) {
        this.data = data;
        this.name = name;
        this.start = start;
        this.length = length;
    }

    static FontReader open(Path path) throws IOException {
        return new FontReader(Files.readAllBytes(path));
    }

    int length() {
        return length;
    }

    int position() {
        return position;
    }

    int remaining() {
        return length - position;
    }

    /** Moves to a position relative to the start of this reader. The end is a valid position. */
    void seek(long position) throws FontFormatException {
        if (position < 0 || position > length) {
            throw error("cannot seek to offset " + position + ", length is " + length);
        }
        this.position = (int) position;
    }

    /** Moves forward from the current position. */
    void skip(long count) throws FontFormatException {
        if (count < 0 || count > remaining()) {
            throw error(position, "cannot skip " + count + " bytes, " + remaining() + " remaining");
        }
        position += (int) count;
    }

    /**
     * Creates an independent reader positioned at its start. This reader's position is neither used nor changed.
     *
     * @param offset offset relative to the start of this reader
     * @param name   description of the slice for error messages
     */
    FontReader slice(long offset, long length, String name) throws FontFormatException {
        if (offset < 0 || length < 0 || offset > this.length || length > this.length - offset) {
            throw error(name + " is out of bounds: offset " + offset + ", length " + length
                    + ", available length " + this.length);
        }
        return new FontReader(data, name, start + (int) offset, (int) length);
    }

    /**
     * Creates an independent reader from the given offset to the end of this one, for data whose length is only known
     * after reading a part of it.
     */
    FontReader sliceFrom(long offset, String name) throws FontFormatException {
        return slice(offset, length - offset, name);
    }

    /** Returns an independent reader over the next bytes and advances past them. */
    FontReader readSlice(long count, String name) throws FontFormatException {
        FontReader reader = slice(position, count, name);
        position += reader.length();
        return reader;
    }

    int readUInt8() throws FontFormatException {
        return Byte.toUnsignedInt(data[advance(1)]);
    }

    int readInt8() throws FontFormatException {
        return data[advance(1)];
    }

    int readUInt16() throws FontFormatException {
        int index = advance(2);
        return Byte.toUnsignedInt(data[index]) << 8 | Byte.toUnsignedInt(data[index + 1]);
    }

    int readUInt24() throws FontFormatException {
        int index = advance(3);
        return Byte.toUnsignedInt(data[index]) << 16
                | Byte.toUnsignedInt(data[index + 1]) << 8
                | Byte.toUnsignedInt(data[index + 2]);
    }

    int readInt16() throws FontFormatException {
        return (short) readUInt16();
    }

    long readUInt32() throws FontFormatException {
        return Integer.toUnsignedLong(readInt32());
    }

    int readInt32() throws FontFormatException {
        int index = advance(4);
        return Byte.toUnsignedInt(data[index]) << 24
                | Byte.toUnsignedInt(data[index + 1]) << 16
                | Byte.toUnsignedInt(data[index + 2]) << 8
                | Byte.toUnsignedInt(data[index + 3]);
    }

    /** Reads a signed 16.16 fixed-point number. */
    double readFixed() throws FontFormatException {
        return readInt32() / 65536.0;
    }

    /** Reads a signed 2.14 fixed-point number. */
    double readF2Dot14() throws FontFormatException {
        return readInt16() / 16384.0;
    }

    /** Reads a four-byte tag, mapping each byte to one char so that distinct tags stay distinct. */
    String readTag() throws FontFormatException {
        return new String(data, advance(4), 4, StandardCharsets.ISO_8859_1);
    }

    /** Reads the given number of bytes into a new array. */
    byte[] readBytes(int count) throws FontFormatException {
        if (count < 0) {
            throw error(position, "cannot read " + count + " bytes");
        }
        int index = advance(count);
        return Arrays.copyOfRange(data, index, index + count);
    }

    /** Creates an error about this reader's data as a whole. */
    FontFormatException error(String message) {
        return new FontFormatException(name + ": " + message);
    }

    /** Creates an error about the data at the given offset relative to the start of this reader. */
    FontFormatException error(int offset, String message) {
        String location = start == 0 ? "" : " (file offset " + ((long) start + offset) + ")";
        return new FontFormatException(name + ", offset " + offset + location + ": " + message);
    }

    /** Checks bounds, advances the position and returns the array index of the bytes to read. */
    private int advance(int count) throws FontFormatException {
        if (count > remaining()) {
            throw error(position, "unexpected end of data, need " + count + " bytes, " + remaining() + " remaining");
        }
        int index = start + position;
        position += count;
        return index;
    }
}
