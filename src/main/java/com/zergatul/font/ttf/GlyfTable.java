package com.zergatul.font.ttf;

/**
 * Glyph descriptions. Each one is parsed when requested, so a malformed glyph does not affect the others.
 */
final class GlyfTable {

    static final String TAG = "glyf";

    private final FontReader table;
    private final LocaTable loca;

    /** Creates a table without reading it. The reader's position is neither used nor changed. */
    GlyfTable(FontReader table, LocaTable loca) {
        this.table = table;
        this.loca = loca;
    }

    int numGlyphs() {
        return loca.numGlyphs();
    }

    /**
     * Parses a glyph description without reading the components it refers to.
     * Data after the end of the description is ignored as padding.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Glyph glyph(int glyphId) throws FontFormatException {
        int length = loca.length(glyphId);
        if (length == 0) {
            return new Glyph.Empty();
        }
        FontReader glyph = table.slice(loca.offset(glyphId), length, "glyph " + glyphId);
        int numberOfContours = glyph.readInt16();
        GlyphBounds bounds = new GlyphBounds(
                glyph.readInt16(), glyph.readInt16(), glyph.readInt16(), glyph.readInt16());
        // Composite glyphs should use -1, but all negative values denote them.
        return numberOfContours < 0
                ? CompositeGlyph.read(glyph, numGlyphs(), bounds)
                : SimpleGlyph.read(glyph, numberOfContours, bounds);
    }

    /**
     * Parses a glyph together with all of its components and combines them into one outline.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphOutline outline(int glyphId) throws FontFormatException {
        return OutlineResolver.resolve(this, glyphId);
    }
}
