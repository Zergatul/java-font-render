package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes {@code CFF2} tables. Like those of {@link CffBuilder}, dictionaries can have additional operators, and the last
 * occurrence counts.
 */
final class Cff2Builder {

    static final int VSINDEX = 22;
    static final int BLEND = 23;
    static final int VARIATION_STORE = 24;

    /** Font DICT and Private DICT with its local subroutines. */
    static final class Font {

        private final ByteArrayOutputStream dict = new ByteArrayOutputStream();
        private final ByteArrayOutputStream values = new ByteArrayOutputStream();
        private byte[][] subrs = {};

        /** Appends an operator to the Font DICT. */
        Font dict(int operator, Number... operands) {
            dict.writeBytes(CffBuilder.dict(operator, operands));
            return this;
        }

        /** Appends an operator to the Private DICT. Operands of a later one can include results of a blend operator. */
        Font value(int operator, Number... operands) {
            values.writeBytes(CffBuilder.dict(operator, operands));
            return this;
        }

        Font subrs(byte[]... subrs) {
            this.subrs = subrs;
            return this;
        }
    }

    private final ByteArrayOutputStream topDict = new ByteArrayOutputStream();
    private final byte[][] charStrings;
    private byte[][] globalSubrs = {};
    private int headerSize = 5;
    private int offsetSize = 2;
    private byte[] charStringsIndex;
    private byte[] store;
    private int storeLength = -1;
    private List<Font> fonts = List.of(new Font());
    private byte[] selection;

    Cff2Builder(byte[]... charStrings) {
        this.charStrings = charStrings;
    }

    /** Appends an operator to the Top DICT. */
    Cff2Builder top(int operator, Number... operands) {
        topDict.writeBytes(CffBuilder.dict(operator, operands));
        return this;
    }

    Cff2Builder globalSubrs(byte[]... subrs) {
        globalSubrs = subrs;
        return this;
    }

    Cff2Builder headerSize(int size) {
        headerSize = size;
        return this;
    }

    /** Sets the size of the offsets in every INDEX. */
    Cff2Builder offsetSize(int size) {
        offsetSize = size;
        return this;
    }

    /** Replaces the INDEX with the charstrings by raw data. */
    Cff2Builder charStringsIndex(byte[] index) {
        charStringsIndex = index;
        return this;
    }

    /** Adds an item variation store, for example from {@link #store(int, double[][], int[][])}. */
    Cff2Builder store(byte[] store) {
        this.store = store;
        return this;
    }

    /** Replaces the length that precedes the item variation store. */
    Cff2Builder storeLength(int length) {
        storeLength = length;
        return this;
    }

    /** @param selection {@code FDSelect}, or null to leave it out */
    Cff2Builder fonts(byte[] selection, Font... fonts) {
        this.selection = selection;
        this.fonts = List.of(fonts);
        return this;
    }

    int glyphCount() {
        return charStrings.length;
    }

    byte[] build() {
        // Offsets have five bytes, so the size of the dictionary does not depend on them.
        int position = fixedPart(topDict(0, 0, 0, 0)).length;
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int storeOffset = position;
        if (store != null) {
            writeInt(data, storeLength < 0 ? store.length : storeLength, 2);
            data.writeBytes(store);
        }
        int selectionOffset = position + data.size();
        if (selection != null) {
            data.writeBytes(selection);
        }
        int charStringsOffset = position + data.size();
        data.writeBytes(charStringsIndex == null ? index(offsetSize, charStrings) : charStringsIndex);
        List<byte[]> dicts = new ArrayList<>();
        for (Font font : fonts) {
            ByteArrayOutputStream values = new ByteArrayOutputStream();
            if (font.subrs.length > 0) {
                writeOffset(values, 6 + font.values.size());
                values.write(CffBuilder.SUBRS);
            }
            values.writeBytes(font.values.toByteArray());
            ByteArrayOutputStream dict = new ByteArrayOutputStream();
            writeOffset(dict, values.size());
            writeOffset(dict, position + data.size());
            dict.write(CffBuilder.PRIVATE);
            dict.writeBytes(font.dict.toByteArray());
            dicts.add(dict.toByteArray());
            data.writeBytes(values.toByteArray());
            if (font.subrs.length > 0) {
                data.writeBytes(index(offsetSize, font.subrs));
            }
        }
        int fontDictsOffset = position + data.size();
        data.writeBytes(index(4, dicts.toArray(byte[][]::new)));

        ByteArrayOutputStream table = new ByteArrayOutputStream();
        table.writeBytes(fixedPart(topDict(charStringsOffset, fontDictsOffset, selectionOffset, storeOffset)));
        table.writeBytes(data.toByteArray());
        return table.toByteArray();
    }

    private byte[] topDict(int charStrings, int fontDicts, int selection, int store) {
        ByteArrayOutputStream dict = new ByteArrayOutputStream();
        writeOffset(dict, charStrings);
        dict.write(CffBuilder.CHAR_STRINGS);
        writeOffset(dict, fontDicts);
        writeInt(dict, CffBuilder.FD_ARRAY, 2);
        if (this.selection != null) {
            writeOffset(dict, selection);
            writeInt(dict, CffBuilder.FD_SELECT, 2);
        }
        if (this.store != null) {
            writeOffset(dict, store);
            dict.write(VARIATION_STORE);
        }
        dict.writeBytes(topDict.toByteArray());
        return dict.toByteArray();
    }

    private byte[] fixedPart(byte[] topDict) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.writeBytes(new byte[] { 2, 0, (byte) headerSize });
        writeInt(data, topDict.length, 2);
        data.writeBytes(new byte[Math.max(0, headerSize - 5)]);
        data.writeBytes(topDict);
        data.writeBytes(index(offsetSize, globalSubrs));
        return data.toByteArray();
    }

    /** The only difference to version 1 is that the number of objects has four bytes instead of two. */
    static byte[] index(int offsetSize, byte[]... objects) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeInt(data, 0, 2);
        data.writeBytes(CffBuilder.index(offsetSize, objects));
        return data.toByteArray();
    }

    /**
     * Writes an item variation store.
     *
     * @param regions start, peak and end for each axis, for every region
     * @param data    lists of the regions that deltas refer to, or null for one that does not exist
     */
    static byte[] store(int axisCount, double[][] regions, int[]... data) {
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
        int offset = 8 + 4 * data.length;
        writeInt(store, 1, 2);
        writeInt(store, offset, 4);
        writeInt(store, data.length, 2);
        offset += list.size();
        for (int[] indexes : data) {
            writeInt(store, indexes == null ? 0 : offset, 4);
            offset += indexes == null ? 0 : 6 + 2 * indexes.length;
        }
        store.writeBytes(list.toByteArray());
        for (int[] indexes : data) {
            if (indexes != null) {
                writeInt(store, 0, 4);
                writeInt(store, indexes.length, 2);
                for (int index : indexes) {
                    writeInt(store, index, 2);
                }
            }
        }
        return store.toByteArray();
    }

    private static void writeOffset(ByteArrayOutputStream dict, int value) {
        dict.write(29);
        writeInt(dict, value, 4);
    }

    private static void writeInt(ByteArrayOutputStream data, int value, int size) {
        for (int i = size - 1; i >= 0; i--) {
            data.write(value >> 8 * i);
        }
    }
}
