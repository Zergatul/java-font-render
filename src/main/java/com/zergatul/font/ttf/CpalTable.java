package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Color palettes from the {@code CPAL} table, version 0 or 1. All palettes have the same number of entries, and an
 * entry has the same purpose in each of them. Palette 0 is the default.
 *
 * <p>Palettes can share colors in the file, which are stored only once. The types and labels of version 1 are ignored.
 */
final class CpalTable {

    static final String TAG = "CPAL";

    private static final int COLOR_SIZE = 4;

    private final int entryCount;
    private final char[] firstColors; // for each palette
    private final int[] colors; // ARGB

    private CpalTable(int entryCount, char[] firstColors, int[] colors) {
        this.entryCount = entryCount;
        this.firstColors = firstColors;
        this.colors = colors;
    }

    /** Reads the table from a reader positioned at its start. */
    static CpalTable read(FontReader table) throws FontFormatException {
        int version = table.readUInt16();
        if (version > 1) {
            throw table.error(0, "unsupported version " + version);
        }
        int entryCount = table.readUInt16();
        int paletteCount = table.readUInt16();
        int colorCount = table.readUInt16();
        if (entryCount == 0 || paletteCount == 0) {
            throw table.error(2, "there are no colors");
        }
        long colorsOffset = table.readUInt32();
        char[] firstColors = new char[paletteCount];
        FontReader indices = table.readSlice(paletteCount * 2L, "palette indices");
        for (int i = 0; i < paletteCount; i++) {
            int first = indices.readUInt16();
            if (first + entryCount > colorCount) {
                throw indices.error(i * 2, "colors " + first + " to " + (first + entryCount - 1) + " of palette " + i
                        + " are out of range, count is " + colorCount);
            }
            firstColors[i] = (char) first;
        }
        if (version == 1) {
            table.skip(12); // offsets of the palette types and labels
        }

        FontReader records = LayoutTable.open(table, colorsOffset, table.position(), "color records")
                .slice(0, (long) colorCount * COLOR_SIZE, "color records");
        int[] colors = new int[colorCount];
        for (int i = 0; i < colorCount; i++) {
            colors[i] = Integer.reverseBytes(records.readInt32()); // stored as blue, green, red and alpha
        }
        return new CpalTable(entryCount, firstColors, colors);
    }

    /** Returns the number of palettes, which is at least 1. */
    int paletteCount() {
        return firstColors.length;
    }

    /** Returns the number of colors in each palette, which is at least 1. */
    int entryCount() {
        return entryCount;
    }

    /**
     * Returns a color as {@code 0xAARRGGBB} in sRGB. The components are not multiplied by alpha.
     *
     * @throws IndexOutOfBoundsException if there is no such palette or entry
     */
    int color(int palette, int entry) {
        Objects.checkIndex(palette, firstColors.length);
        Objects.checkIndex(entry, entryCount);
        return colors[firstColors[palette] + entry];
    }
}
