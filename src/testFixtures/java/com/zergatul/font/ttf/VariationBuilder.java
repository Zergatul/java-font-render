package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Writes {@code HVAR} tables, the structures that they share with other tables for variations, and the ones that
 * {@code GDEF} and {@code GPOS} need for them.
 */
final class VariationBuilder {

    /** Flag in the number of word deltas for larger numbers. */
    static final int LONG_WORDS = 0x8000;

    private VariationBuilder() {}

    /**
     * Writes an {@code HVAR} table. Each of its parts can be null, which means that it does not exist.
     *
     * @param store from {@link #store}
     * @param maps  up to three of them from {@link #map}, for the advance widths and the left and right side bearings
     */
    static byte[] hvar(byte[] store, byte[]... maps) {
        ByteArrayOutputStream table = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeInt(table, 0x00010000, 4);
        for (int i = 0; i < 4; i++) {
            byte[] part = i == 0 ? store : i <= maps.length ? maps[i - 1] : null;
            writeInt(table, part == null ? 0 : 20 + data.size(), 4);
            if (part != null) {
                data.writeBytes(part);
            }
        }
        table.writeBytes(data.toByteArray());
        return table.toByteArray();
    }

    /**
     * Writes an item variation store.
     *
     * @param regions start, peak and end for each axis, for every region
     * @param lists   lists from {@link #list}, or null for one that does not exist
     */
    static byte[] store(int axisCount, double[][] regions, byte[]... lists) {
        ByteArrayOutputStream list = new ByteArrayOutputStream();
        writeInt(list, axisCount, 2);
        writeInt(list, regions.length, 2);
        for (double[] region : regions) {
            if (region.length != 3 * axisCount) {
                throw new IllegalArgumentException("wrong number of coordinates");
            }
            for (double coordinate : region) {
                writeInt(list, (int) Math.round(coordinate * 16384), 2);
            }
        }
        ByteArrayOutputStream store = new ByteArrayOutputStream();
        int offset = 8 + 4 * lists.length;
        writeInt(store, 1, 2);
        writeInt(store, offset, 4);
        writeInt(store, lists.length, 2);
        offset += list.size();
        for (byte[] data : lists) {
            writeInt(store, data == null ? 0 : offset, 4);
            offset += data == null ? 0 : data.length;
        }
        store.writeBytes(list.toByteArray());
        for (byte[] data : lists) {
            if (data != null) {
                store.writeBytes(data);
            }
        }
        return store.toByteArray();
    }

    /**
     * Writes a list of regions with delta sets for them. The size of the numbers is not checked.
     *
     * @param wordFormat number of deltas in each set with twice the size of the others, which can include
     *                   {@link #LONG_WORDS}
     */
    static byte[] list(int wordFormat, int[] regions, int[]... deltaSets) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeInt(data, deltaSets.length, 2);
        writeInt(data, wordFormat, 2);
        writeInt(data, regions.length, 2);
        for (int region : regions) {
            writeInt(data, region, 2);
        }
        int size = (wordFormat & LONG_WORDS) != 0 ? 2 : 1;
        for (int[] deltas : deltaSets) {
            for (int i = 0; i < deltas.length; i++) {
                writeInt(data, deltas[i], i < (wordFormat & ~LONG_WORDS) ? 2 * size : size);
            }
        }
        return data.toByteArray();
    }

    /**
     * Writes a map of delta sets.
     *
     * @param format    0 or 1
     * @param entrySize number of bytes from 1 to 4
     * @param innerBits number of bits for the inner index, from 1 to 16
     * @param entries   outer and inner index of each entry
     */
    static byte[] map(int format, int entrySize, int innerBits, int[]... entries) {
        ByteArrayOutputStream map = new ByteArrayOutputStream();
        writeInt(map, format, 1);
        writeInt(map, entrySize - 1 << 4 | innerBits - 1, 1);
        writeInt(map, entries.length, format == 0 ? 2 : 4);
        for (int[] entry : entries) {
            writeInt(map, entry[0] << innerBits | entry[1], entrySize);
        }
        return map.toByteArray();
    }

    /**
     * Adds a variation store to a {@code GDEF} table of version 1.2, which becomes version 1.3.
     *
     * @param store from {@link #store}
     */
    static byte[] withStore(byte[] gdef, byte[] store) {
        int headerSize = 14;
        ByteBuffer source = ByteBuffer.wrap(gdef);
        if (source.getInt(0) != 0x00010002) {
            throw new IllegalArgumentException("wrong version");
        }
        ByteBuffer table = ByteBuffer.allocate(gdef.length + 4 + store.length).putInt(0x00010003);
        for (int position = 4; position < headerSize; position += 2) {
            int offset = source.getShort(position);
            table.putShort((short) (offset == 0 ? 0 : offset + 4));
        }
        return table.putInt(gdef.length + 4).put(gdef, headerSize, gdef.length - headerSize).put(store).array();
    }

    /** Writes the table that values in {@code GPOS} have instead of a device table to refer to a delta set. */
    static byte[] variationIndex(int outer, int inner) {
        ByteArrayOutputStream table = new ByteArrayOutputStream();
        for (int value : Arrays.asList(outer, inner, 0x8000)) {
            writeInt(table, value, 2);
        }
        return table.toByteArray();
    }

    static void writeInt(ByteArrayOutputStream data, int value, int size) {
        for (int i = size - 1; i >= 0; i--) {
            data.write(value >> 8 * i);
        }
    }
}
