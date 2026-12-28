package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;

/**
 * Variations of TrueType outlines from the {@code gvar} table, as stored in the font. Nothing here depends on a
 * position in the design space, and nothing is interpolated.
 *
 * <p>The header and the shared tuples are checked up front. Everything else is read when a glyph is requested, so a
 * malformed glyph does not affect the others.
 */
final class GvarTable {

    static final String TAG = "gvar";

    private static final int LONG_OFFSETS = 0x0001; // The other flags are reserved.

    private final int axisCount;
    private final int numGlyphs;
    private final int glyphCount;
    private final boolean longOffsets;
    private final short[] sharedTuples; // coordinates for all axes, one tuple after another
    private final FontReader offsets;
    private final FontReader glyphs;

    private GvarTable(int axisCount, int numGlyphs, int glyphCount, boolean longOffsets, short[] sharedTuples,
                      FontReader offsets, FontReader glyphs) {
        this.axisCount = axisCount;
        this.numGlyphs = numGlyphs;
        this.glyphCount = glyphCount;
        this.longOffsets = longOffsets;
        this.sharedTuples = sharedTuples;
        this.offsets = offsets;
        this.glyphs = glyphs;
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param axisCount number of axes in {@code fvar}, at least one, which has to be the same here
     * @param numGlyphs number of glyphs in the font. The table can have fewer, in which case the others do not vary.
     */
    static GvarTable read(FontReader table, int axisCount, int numGlyphs) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        int tableAxisCount = table.readUInt16();
        int sharedTupleCount = table.readUInt16();
        long sharedTuplesOffset = table.readUInt32();
        int glyphCount = table.readUInt16();
        boolean longOffsets = (table.readUInt16() & LONG_OFFSETS) != 0;
        long glyphsOffset = table.readUInt32();
        if (tableAxisCount == 0) {
            throw table.error(4, "there are no axes");
        }
        if (tableAxisCount != axisCount) {
            throw table.error(4, "there are regions for " + tableAxisCount + " axes, but the font has " + axisCount);
        }
        if (glyphCount > numGlyphs) {
            throw table.error(12, "there are variations for " + glyphCount + " glyphs, but the font has " + numGlyphs);
        }
        FontReader offsets = table.readSlice((glyphCount + 1L) * (longOffsets ? 4 : 2), "glyph variation offsets");
        short[] sharedTuples = new short[0];
        if (sharedTupleCount > 0) { // Otherwise, the offset has no meaning.
            checkOffset(table, 8, sharedTuplesOffset, "shared tuples");
            int size = 2 * axisCount;
            FontReader tuples = table.slice(sharedTuplesOffset, (long) sharedTupleCount * size, "shared tuples");
            sharedTuples = TupleRegion.readCoordinates(tuples, sharedTupleCount * axisCount);
        }
        checkOffset(table, 16, glyphsOffset, "glyph variations");
        return new GvarTable(axisCount, numGlyphs, glyphCount, longOffsets, sharedTuples, offsets,
                table.sliceFrom(glyphsOffset, "glyph variations"));
    }

    /** Checks an offset, given that the reader is at the end of the header. */
    private static void checkOffset(FontReader table, int position, long offset, String name)
            throws FontFormatException {
        if (offset < table.position()) {
            throw table.error(position, "offset " + offset + " of the " + name + " is inside the header");
        }
    }

    int axisCount() {
        return axisCount;
    }

    /** Returns the number of glyphs that the table covers. Further glyphs of the font do not vary. */
    int glyphCount() {
        return glyphCount;
    }

    /** Returns the number of peaks that the regions of all glyphs can refer to. */
    int sharedTupleCount() {
        return sharedTuples.length / axisCount;
    }

    /** Whether the offsets of the glyphs have 32 bits instead of 16. */
    boolean hasLongOffsets() {
        return longOffsets;
    }

    /**
     * Reads the variations of a glyph. Their deltas stay packed, see {@link TupleVariation#deltas}.
     *
     * @param glyph description of the same glyph in {@code glyf}, which determines the number of points
     * @throws FontFormatException       if the variations are malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphVariations glyph(int glyphId, Glyph glyph) throws FontFormatException {
        Objects.checkIndex(glyphId, numGlyphs);
        int pointCount = GlyphVariations.pointCount(glyph);
        if (glyphId >= glyphCount) {
            return new GlyphVariations(pointCount, List.of());
        }
        long start = offset(glyphId);
        long end = offset(glyphId + 1);
        if (start > end) {
            throw offsets.error(glyphId * (longOffsets ? 4 : 2), "variations of glyph " + glyphId + " start at offset "
                    + start + " and end at " + end);
        }
        String name = "variations of glyph " + glyphId;
        FontReader data = glyphs.slice(start, end - start, name);
        if (data.length() == 0) {
            return new GlyphVariations(pointCount, List.of());
        }
        return GlyphVariations.read(data, name, pointCount, axisCount, sharedTuples);
    }

    private long offset(int index) throws FontFormatException {
        int size = longOffsets ? 4 : 2;
        FontReader reader = offsets.slice((long) index * size, size, "glyph variation offset " + index);
        return longOffsets ? reader.readUInt32() : reader.readUInt16() * 2L;
    }
}
