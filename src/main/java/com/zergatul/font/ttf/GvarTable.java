package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Variations of TrueType outlines from the {@code gvar} table. They are available {@linkplain #glyph as stored in the
 * font}, as {@linkplain #deltas deltas} at a position in the design space, and applied to an {@linkplain #outline
 * outline}.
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
        return glyph(glyphId, glyph, VariationBudget.unlimited());
    }

    private GlyphVariations glyph(int glyphId, Glyph glyph, VariationBudget budget) throws FontFormatException {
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
        return GlyphVariations.read(data, name, pointCount, axisCount, sharedTuples, budget);
    }

    /**
     * Returns how far every point of a glyph moves at a position in the design space, see {@link GlyphDeltas#sum}. This
     * includes components, which are not resolved, and phantom points.
     *
     * <p>At the default position, nothing moves and the variations are not read. The default instance has no
     * adjustments, even if the font has a region that would apply everywhere.
     *
     * @param glyph description of the same glyph in {@code glyf}
     * @throws FontFormatException       if the variations are malformed, unless this only affects the points or deltas
     *                                   of variations that do not apply at this position
     * @throws IllegalArgumentException  if the coordinates are for another number of axes
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphDeltas deltas(int glyphId, Glyph glyph, NormalizedCoordinates coordinates) throws FontFormatException {
        check(glyphId, coordinates);
        return coordinates.isDefault() ? GlyphDeltas.zero(glyph)
                : variedDeltas(glyphId, glyph, coordinates, VariationBudget.unlimited());
    }

    /** The caller checks for the default position once for the entire outline. */
    private GlyphDeltas variedDeltas(int glyphId, Glyph glyph, NormalizedCoordinates coordinates, VariationBudget budget)
            throws FontFormatException {
        return GlyphDeltas.sum(glyph, glyph(glyphId, glyph, budget), coordinates, budget);
    }

    /**
     * Returns the outline of any glyph at a position in the design space. All components of a composite glyph vary on
     * their own before they are transformed, placed and combined, see {@link OutlineResolver}. Coordinates are not
     * rounded, and phantom points do not move the outline. The variations of glyphs without contours are not read.
     *
     * <p>At the default position, this is the outline from {@link GlyfTable#outline}, and no variations are read.
     *
     * @param glyf descriptions of all glyphs of the same font
     * @throws FontFormatException       if the glyph or one of its components is malformed, if this is the case for
     *                                   their variations as described for {@link #deltas}, or if a composite glyph
     *                                   exceeds a limit of {@link OutlineResolver} or {@link VariationBudget}
     * @throws IllegalArgumentException  if the coordinates are for another number of axes, or if the other table has
     *                                   another number of glyphs
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphOutline outline(GlyfTable glyf, int glyphId, NormalizedCoordinates coordinates) throws FontFormatException {
        check(glyf);
        check(glyphId, coordinates);
        if (coordinates.isDefault()) {
            return glyf.outline(glyphId);
        }
        return resolve(glyf, glyphId, coordinates, Optional.empty()).outline();
    }

    /**
     * Returns the same as {@link #outline(GlyfTable, int, NormalizedCoordinates)} together with the adjustments of its
     * metrics.
     *
     * @param coordinates not the default position, where nothing is adjusted
     * @param shared      budget for several outlines, which also applies to glyphs without components. If it is empty,
     *                    only a composite glyph is limited.
     */
    OutlineResolver.Resolved resolve(GlyfTable glyf, int glyphId, NormalizedCoordinates coordinates,
                                     Optional<VariationBudget> shared) throws FontFormatException {
        Glyph glyph = glyf.glyph(glyphId);
        VariationBudget budget = shared.orElseGet(() -> glyph instanceof CompositeGlyph
                ? VariationBudget.composite(glyphId) : VariationBudget.unlimited());
        OutlineResolver.Resolved resolved = OutlineResolver.resolve(glyf, glyphId, glyph,
                (childId, child) -> Optional.of(variedDeltas(childId, child, coordinates, budget)));
        budget.use(0); // The resolver ignores problems of a glyph that only provides the origin, but not the limit.
        return resolved;
    }

    /**
     * Returns the outline of a glyph without components like {@link #outline(GlyfTable, int, NormalizedCoordinates)},
     * for a description that has already been read.
     *
     * @param glyph description of the same glyph in {@code glyf}
     * @throws FontFormatException       for the same reasons as {@link #deltas}
     * @throws IllegalArgumentException  if the coordinates are for another number of axes, or if the glyph is a
     *                                   composite one, whose components are not known here
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphOutline outline(int glyphId, Glyph glyph, NormalizedCoordinates coordinates) throws FontFormatException {
        check(glyphId, coordinates);
        return switch (glyph) {
            case Glyph.Empty _ -> new GlyphOutline(
                    new int[0], new boolean[0], new double[0], new double[0], false, glyphId);
            case SimpleGlyph simple -> simple.outline(glyphId, simple.contourCount() == 0
                    ? GlyphDeltas.zero(simple) : deltas(glyphId, simple, coordinates));
            case CompositeGlyph _ -> throw new IllegalArgumentException(
                    "Glyph " + glyphId + " has components, which are only available from the table with all glyphs");
        };
    }

    /**
     * Returns the horizontal metrics at a position in the design space. Glyphs are only read when they are requested.
     *
     * @param glyf descriptions of all glyphs of the same font
     * @throws IllegalArgumentException for the same reasons as
     *                                  {@link #outline(GlyfTable, int, NormalizedCoordinates)}
     */
    GvarMetrics metrics(GlyfTable glyf, NormalizedCoordinates coordinates) {
        check(glyf);
        check(coordinates);
        return new GvarMetrics(this, glyf, coordinates);
    }

    private void check(GlyfTable glyf) {
        if (glyf.numGlyphs() != numGlyphs) {
            throw new IllegalArgumentException("There are outlines of " + glyf.numGlyphs()
                    + " glyphs, but the variations are for a font with " + numGlyphs);
        }
    }

    private void check(int glyphId, NormalizedCoordinates coordinates) {
        Objects.checkIndex(glyphId, numGlyphs);
        check(coordinates);
    }

    private void check(NormalizedCoordinates coordinates) {
        if (coordinates.axisCount() != axisCount) {
            throw new IllegalArgumentException("There are coordinates for " + coordinates.axisCount()
                    + " axes, but the font has " + axisCount);
        }
    }

    private long offset(int index) throws FontFormatException {
        int size = longOffsets ? 4 : 2;
        FontReader reader = offsets.slice((long) index * size, size, "glyph variation offset " + index);
        return longOffsets ? reader.readUInt32() : reader.readUInt16() * 2L;
    }
}
