package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Face with TrueType outlines whose glyphs can be hinted at any size. It connects the parser of the font with
 * {@link HintFont}. Lines of text use it if this is requested, see {@link TextLine#hinted}.
 *
 * <p>Everything except for the glyphs is read and checked once, including tables that {@link FontFace} does not need.
 * So opening it can fail although the font can be drawn without hinting. A variable font always has its default
 * coordinates.
 *
 * <p>It never changes, so several threads can use it at once, and the same is true for its {@linkplain #atSize sizes}.
 */
final class HintedFace {

    static final String VHEA_TAG = "vhea";
    static final String VMTX_TAG = "vmtx";

    private static final int TYPO_ASCENDER_OFFSET = 68; // in OS/2, followed by the descender
    private static final int NO_VERSION = 0xFFFF; // of OS/2 in FreeType if there is no such table

    /** Replaces the vertical metrics of all glyphs if the font does not have any. */
    private record Vertical(int ascender, int descender) {}

    private final TrueTypeHints hints;
    private final HintFont font;
    private final GlyfTable glyf;
    private final HmtxTable horizontalMetrics;
    private final Optional<HmtxTable> verticalMetrics; // advance heights and top side bearings
    private final Vertical defaults;

    private HintedFace(TrueTypeHints hints, HintFont font, GlyfTable glyf, HmtxTable horizontalMetrics,
                       Optional<HmtxTable> verticalMetrics, Vertical defaults) {
        this.hints = hints;
        this.font = font;
        this.glyf = glyf;
        this.horizontalMetrics = horizontalMetrics;
        this.verticalMetrics = verticalMetrics;
        this.defaults = defaults;
    }

    /**
     * Reads the font and runs {@code fpgm}.
     *
     * @param directory of a single face, see {@link FontFile#directory}
     * @throws FontFormatException if the face has CFF outlines, if a required table is missing, which includes
     *                             {@code hhea} and {@code hmtx}, if a table is malformed, or if {@code fpgm} fails.
     *                             Vertical metrics are optional, but cannot be malformed. Only an {@code OS/2} table
     *                             without the necessary data counts as missing.
     */
    static HintedFace read(TableDirectory directory) throws FontFormatException {
        TrueTypeHints hints = TrueTypeHints.open(directory);
        HintFont font = HintFont.prepare(hints);
        MaxpTable maxp = MaxpTable.read(directory.open(MaxpTable.TAG));
        HheaTable hhea = HheaTable.read(directory.open(HheaTable.TAG));
        HmtxTable hmtx = HmtxTable.read(directory.open(HmtxTable.TAG), hhea, maxp);
        Optional<HmtxTable> vmtx = Optional.empty();
        if (hasData(directory, VHEA_TAG) && hasData(directory, VMTX_TAG)) {
            // Both tables have the same layout as their horizontal counterparts.
            HheaTable vhea = HheaTable.read(directory.open(VHEA_TAG));
            vmtx = Optional.of(HmtxTable.read(directory.open(VMTX_TAG), vhea, maxp));
        }
        return new HintedFace(hints, font, hints.outlines(), hmtx, vmtx, defaults(directory, hhea));
    }

    /** FreeType treats an empty table like a missing one. */
    private static boolean hasData(TableDirectory directory, String tag) {
        return directory.find(tag).filter(record -> record.length() > 0).isPresent();
    }

    /**
     * Prefers the typographic metrics, even if the font does not ask for them with USE_TYPO_METRICS. Unlike
     * {@link Os2Table}, this accepts all versions and tables that end after these metrics, as FreeType does.
     */
    private static Vertical defaults(TableDirectory directory, HheaTable hhea) {
        if (hasData(directory, Os2Table.TAG)) {
            try {
                FontReader table = directory.open(Os2Table.TAG);
                int version = table.readUInt16();
                table.seek(TYPO_ASCENDER_OFFSET);
                Vertical metrics = new Vertical(table.readInt16(), table.readInt16());
                if (version != NO_VERSION) {
                    return metrics;
                }
            } catch (FontFormatException _) {
                // The table is too short, such as the one in Apple's specification.
            }
        }
        return new Vertical(hhea.ascender(), hhea.descender());
    }

    int numGlyphs() {
        return glyf.numGlyphs();
    }

    /**
     * Runs {@code prep} for a size. Nothing is cached, so keep the result to hint several glyphs.
     *
     * @throws FontFormatException      if {@code prep} fails. Other sizes can still work.
     * @throws IllegalArgumentException if the size is not from 1 to {@value HintFont#MAX_PIXELS_PER_EM}
     */
    HintedSize atSize(int pixelsPerEm) throws FontFormatException {
        return new HintedSize(this, font.atSize(pixelsPerEm));
    }

    /**
     * Returns the description of a glyph, whose components are not resolved.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Glyph glyph(int glyphId) throws FontFormatException {
        return glyf.glyph(glyphId);
    }

    /** Returns the instructions of a glyph, which are empty if it has none. */
    HintProgram program(int glyphId) throws FontFormatException {
        return hints.glyph(glyphId).program().orElse(HintProgram.EMPTY);
    }

    /**
     * Returns the phantom points of a glyph as x and y of each point in turn, in font units. The first two are the
     * origin and the advance width on the baseline, and the others are at the top and bottom of the advance height.
     *
     * @param xMin declared left side of the glyph, or 0 if it has no contours
     * @param yMax declared top of the glyph, or 0 if it has no contours
     */
    int[] phantomPoints(int glyphId, int xMin, int yMax) {
        GlyphMetrics horizontal = horizontalMetrics.metrics(glyphId);
        int origin = xMin - horizontal.leftSideBearing();
        int topSideBearing;
        int advanceHeight;
        if (verticalMetrics.isPresent()) {
            GlyphMetrics vertical = verticalMetrics.get().metrics(glyphId);
            topSideBearing = vertical.leftSideBearing();
            advanceHeight = vertical.advanceWidth();
        } else {
            topSideBearing = (short) (defaults.ascender - yMax); // FreeType also only keeps 16 bits.
            advanceHeight = Math.abs(defaults.ascender - defaults.descender);
        }
        int top = yMax + topSideBearing;
        return new int[] { origin, 0, origin + horizontal.advanceWidth(), 0, 0, top, 0, top - advanceHeight };
    }
}
