package com.zergatul.font.ttf;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * Color glyphs made of solid layers, from the version 0 records of the {@code COLR} table.
 *
 * <p>A table of version 1 can have the same records for compatibility, and only these are used. Its paint graphs with
 * gradients, transforms and variations are not read, so glyphs that have nothing else count as having no colors.
 *
 * <p>All records are checked when the table is opened. The layers of different glyphs can overlap in the file, and are
 * stored only once.
 */
final class ColrTable {

    static final String TAG = "COLR";

    private static final int BASE_GLYPH_SIZE = 6;
    private static final int LAYER_SIZE = 4;

    private final char[] baseGlyphIds; // in ascending order
    private final char[] firstLayers; // for each base glyph
    private final char[] layerCounts;
    private final char[] layerGlyphIds;
    private final char[] layerPaletteIndices;

    private ColrTable(
            char[] baseGlyphIds, char[] firstLayers, char[] layerCounts,
            char[] layerGlyphIds, char[] layerPaletteIndices) {
        this.baseGlyphIds = baseGlyphIds;
        this.firstLayers = firstLayers;
        this.layerCounts = layerCounts;
        this.layerGlyphIds = layerGlyphIds;
        this.layerPaletteIndices = layerPaletteIndices;
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param paletteEntryCount number of entries in each palette, see {@link CpalTable#entryCount()}
     */
    static ColrTable read(FontReader table, int numGlyphs, int paletteEntryCount) throws FontFormatException {
        int version = table.readUInt16();
        if (version > 1) {
            throw table.error(0, "unsupported version " + version);
        }
        int baseGlyphCount = table.readUInt16();
        long baseGlyphsOffset = table.readUInt32();
        long layersOffset = table.readUInt32();
        int layerCount = table.readUInt16();
        if (version == 1) {
            table.skip(20); // offsets of the paint graphs, clip boxes and variations
        }

        FontReader layers = openRecords(table, layersOffset, layerCount, LAYER_SIZE, "layer records");
        char[] layerGlyphIds = new char[layerCount];
        char[] layerPaletteIndices = new char[layerCount];
        for (int i = 0; i < layerCount; i++) {
            int glyphId = layers.readUInt16();
            if (glyphId >= numGlyphs) {
                throw layers.error(i * LAYER_SIZE, "layer glyph " + glyphId + " does not exist");
            }
            int paletteIndex = layers.readUInt16();
            if (paletteIndex != ColorLayer.FOREGROUND && paletteIndex >= paletteEntryCount) {
                throw layers.error(i * LAYER_SIZE + 2, "palette entry " + paletteIndex + " does not exist");
            }
            layerGlyphIds[i] = (char) glyphId;
            layerPaletteIndices[i] = (char) paletteIndex;
        }

        FontReader baseGlyphs = openRecords(
                table, baseGlyphsOffset, baseGlyphCount, BASE_GLYPH_SIZE, "base glyph records");
        char[] baseGlyphIds = new char[baseGlyphCount];
        char[] firstLayers = new char[baseGlyphCount];
        char[] layerCounts = new char[baseGlyphCount];
        for (int i = 0; i < baseGlyphCount; i++) {
            int glyphId = baseGlyphs.readUInt16();
            if (glyphId >= numGlyphs) {
                throw baseGlyphs.error(i * BASE_GLYPH_SIZE, "base glyph " + glyphId + " does not exist");
            }
            if (i > 0 && glyphId <= baseGlyphIds[i - 1]) {
                throw baseGlyphs.error(i * BASE_GLYPH_SIZE, "base glyphs are not in ascending order");
            }
            int first = baseGlyphs.readUInt16();
            int count = baseGlyphs.readUInt16();
            if (count > 0 && first + count > layerCount) {
                throw baseGlyphs.error(i * BASE_GLYPH_SIZE + 2, "layers " + first + " to " + (first + count - 1)
                        + " of glyph " + glyphId + " are out of range, count is " + layerCount);
            }
            baseGlyphIds[i] = (char) glyphId;
            firstLayers[i] = (char) first;
            layerCounts[i] = (char) count;
        }
        return new ColrTable(baseGlyphIds, firstLayers, layerCounts, layerGlyphIds, layerPaletteIndices);
    }

    /** Opens an array of records. Without any, the offset is usually null and has no meaning. */
    private static FontReader openRecords(FontReader table, long offset, int count, int size, String name)
            throws FontFormatException {
        return count == 0
                ? table.slice(0, 0, name)
                : LayoutTable.open(table, offset, table.position(), name).slice(0, (long) count * size, name);
    }

    /** Tells whether no glyph has layers. */
    boolean isEmpty() {
        for (char count : layerCounts) {
            if (count > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the layers of a glyph from bottom to top. The list is empty if the glyph has none, even if the table
     * mentions it. It is an unmodifiable view, which costs nothing no matter how long it is.
     */
    List<ColorLayer> layers(int glyphId) {
        if (glyphId < 0 || glyphId > 0xFFFF) {
            return List.of();
        }
        int index = Arrays.binarySearch(baseGlyphIds, (char) glyphId);
        return index < 0 || layerCounts[index] == 0
                ? List.of()
                : new Layers(firstLayers[index], layerCounts[index]);
    }

    private final class Layers extends AbstractList<ColorLayer> implements RandomAccess {

        private final int first;
        private final int count;

        Layers(int first, int count) {
            this.first = first;
            this.count = count;
        }

        @Override
        public ColorLayer get(int index) {
            Objects.checkIndex(index, count);
            return new ColorLayer(layerGlyphIds[first + index], layerPaletteIndices[first + index]);
        }

        @Override
        public int size() {
            return count;
        }
    }
}
