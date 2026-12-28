package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import static com.zergatul.font.ttf.VariationBuilder.writeInt;

/** Writes {@code gvar} tables. Nothing is checked, so that tests can also create malformed ones. */
final class GvarBuilder {

    // Flags in the index of a tuple variation
    static final int EMBEDDED_PEAK = 0x8000;
    static final int INTERMEDIATE = 0x4000;
    static final int PRIVATE_POINTS = 0x2000;

    /**
     * Variation of a glyph.
     *
     * @param index       number of a shared tuple and flags
     * @param coordinates those in the header, which depend on the flags: the peaks of all axes, their starts and ends
     * @param data        packed point numbers and deltas
     */
    record Tuple(int index, double[] coordinates, byte[] data) {}

    private GvarBuilder() {}

    /**
     * Writes a table whose parts follow each other in the usual order.
     *
     * @param glyphs variations from {@link #glyph}, which are padded for short offsets. Empty ones do not vary.
     */
    static byte[] table(int axisCount, boolean longOffsets, double[][] sharedTuples, byte[]... glyphs) {
        ByteArrayOutputStream offsets = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeOffset(offsets, 0, longOffsets);
        for (byte[] glyph : glyphs) {
            data.writeBytes(longOffsets ? glyph : Arrays.copyOf(glyph, (glyph.length + 1) / 2 * 2));
            writeOffset(offsets, data.size(), longOffsets);
        }
        ByteArrayOutputStream table = new ByteArrayOutputStream();
        writeInt(table, 0x00010000, 4);
        writeInt(table, axisCount, 2);
        writeInt(table, sharedTuples.length, 2);
        int position = 20 + offsets.size();
        writeInt(table, position, 4);
        writeInt(table, glyphs.length, 2);
        writeInt(table, longOffsets ? 1 : 0, 2);
        writeInt(table, position + 2 * axisCount * sharedTuples.length, 4);
        table.writeBytes(offsets.toByteArray());
        for (double[] tuple : sharedTuples) {
            writeCoordinates(table, tuple);
        }
        table.writeBytes(data.toByteArray());
        return table.toByteArray();
    }

    private static void writeOffset(ByteArrayOutputStream offsets, int offset, boolean isLong) {
        writeInt(offsets, isLong ? offset : offset / 2, isLong ? 4 : 2);
    }

    /**
     * Writes the variations of a glyph.
     *
     * @param sharedPoints packed point numbers, or null if there are none
     */
    static byte[] glyph(byte[] sharedPoints, Tuple... tuples) {
        ByteArrayOutputStream headers = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        if (sharedPoints != null) {
            data.writeBytes(sharedPoints);
        }
        for (Tuple tuple : tuples) {
            writeInt(headers, tuple.data.length, 2);
            writeInt(headers, tuple.index, 2);
            writeCoordinates(headers, tuple.coordinates);
            data.writeBytes(tuple.data);
        }
        ByteArrayOutputStream glyph = new ByteArrayOutputStream();
        writeInt(glyph, tuples.length | (sharedPoints == null ? 0 : 0x8000), 2);
        writeInt(glyph, 4 + headers.size(), 2);
        glyph.writeBytes(headers.toByteArray());
        glyph.writeBytes(data.toByteArray());
        return glyph.toByteArray();
    }

    private static void writeCoordinates(ByteArrayOutputStream data, double[] coordinates) {
        for (double coordinate : coordinates) {
            writeInt(data, (int) Math.round(coordinate * 16384), 2);
        }
    }

    /** Creates data from single bytes. */
    static byte[] bytes(int... values) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int value : values) {
            data.write(value);
        }
        return data.toByteArray();
    }
}
