package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Horizontal metrics of every glyph in the font.
 */
final class HmtxTable {

    static final String TAG = "hmtx";

    private final short[] advanceWidths; // unsigned, the last one also applies to all remaining glyphs
    private final short[] leftSideBearings;

    private HmtxTable(short[] advanceWidths, short[] leftSideBearings) {
        this.advanceWidths = advanceWidths;
        this.leftSideBearings = leftSideBearings;
    }

    /** Reads the table from a reader positioned at its start. Its layout depends on the two other tables. */
    static HmtxTable read(FontReader table, HheaTable hhea, MaxpTable maxp) throws FontFormatException {
        int numberOfHMetrics = hhea.numberOfHMetrics();
        int numGlyphs = maxp.numGlyphs();
        if (numberOfHMetrics < 1 || numberOfHMetrics > numGlyphs) {
            throw table.error("numberOfHMetrics must be from 1 to the glyph count " + numGlyphs
                    + ", found " + numberOfHMetrics);
        }
        short[] advanceWidths = new short[numberOfHMetrics];
        short[] leftSideBearings = new short[numGlyphs];
        for (int i = 0; i < numberOfHMetrics; i++) {
            advanceWidths[i] = (short) table.readUInt16();
            leftSideBearings[i] = (short) table.readInt16();
        }
        for (int i = numberOfHMetrics; i < numGlyphs; i++) {
            leftSideBearings[i] = (short) table.readInt16();
        }
        return new HmtxTable(advanceWidths, leftSideBearings);
    }

    int numGlyphs() {
        return leftSideBearings.length;
    }

    /**
     * Returns the metrics of a glyph.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphMetrics metrics(int glyphId) {
        Objects.checkIndex(glyphId, leftSideBearings.length);
        int advanceWidth = Short.toUnsignedInt(advanceWidths[Math.min(glyphId, advanceWidths.length - 1)]);
        return new GlyphMetrics(advanceWidth, leftSideBearings[glyphId]);
    }
}
