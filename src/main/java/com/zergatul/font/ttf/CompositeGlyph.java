package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;

/**
 * Glyph assembled from other glyphs. Its own instructions are skipped, see {@link TrueTypeHints#glyph} for them.
 *
 * <p>This is the description as stored in the font. Referenced glyphs are known to exist, but have not been read,
 * so point numbers are not verified and the references can form a cycle. {@link OutlineResolver} deals with both.
 *
 * @param components components in the order in which their points are numbered, at least one
 * @param overlap    whether the font declares that components could overlap, which it is not required to do
 * @param runsInstructions whether the last component declares instructions. If only another one does, they are there as
 *                   well, but FreeType does not run them.
 */
record CompositeGlyph(GlyphBounds bounds, List<Component> components, boolean overlap, boolean runsInstructions)
        implements Glyph {

    /** Largest component count that {@code maxp} can declare. */
    static final int MAX_COMPONENTS = 65535;

    private static final int ARG_1_AND_2_ARE_WORDS = 0x0001;
    private static final int ARGS_ARE_XY_VALUES = 0x0002;
    private static final int ROUND_XY_TO_GRID = 0x0004;
    private static final int WE_HAVE_A_SCALE = 0x0008;
    private static final int MORE_COMPONENTS = 0x0020;
    private static final int WE_HAVE_AN_X_AND_Y_SCALE = 0x0040;
    private static final int WE_HAVE_A_TWO_BY_TWO = 0x0080;
    private static final int WE_HAVE_INSTRUCTIONS = 0x0100;
    private static final int USE_MY_METRICS = 0x0200;
    private static final int OVERLAP_COMPOUND = 0x0400;
    private static final int SCALED_COMPONENT_OFFSET = 0x0800;
    private static final int UNSCALED_COMPONENT_OFFSET = 0x1000;
    // The other bits are reserved. They are ignored, because some old fonts set them and they do not affect parsing.

    CompositeGlyph {
        components = List.copyOf(components);
    }

    /**
     * Reference to another glyph. The matrix applies to the points of that glyph before they are placed:
     * {@code x' = xScale * x + scale10 * y} and {@code y' = scale01 * x + yScale * y}.
     *
     * @param useMyMetrics whether the composite glyph takes its metrics from this component
     */
    record Component(
            int glyphId, double xScale, double scale01, double scale10, double yScale,
            Placement placement, boolean useMyMetrics) {

        double transformX(double x, double y) {
            return xScale * x + scale10 * y;
        }

        double transformY(double x, double y) {
            return scale01 * x + yScale * y;
        }
    }

    /** Determines how the transformed points of a component are moved. */
    sealed interface Placement {

        /**
         * Moves the component by a vector in font units.
         *
         * @param scaled      whether the matrix of the component applies to the vector as well
         * @param ambiguous   whether the font asks for both a scaled and an unscaled vector. Then {@code scaled} is
         *                    false, which is the default, but FreeType scales it.
         * @param roundToGrid whether the vector should be rounded to whole pixels when the glyph is grid-fitted
         */
        record Offset(int x, int y, boolean scaled, boolean ambiguous, boolean roundToGrid) implements Placement {}

        /**
         * Moves the component so that two points coincide.
         *
         * @param parentPoint point number among all points of the preceding components
         * @param childPoint  point number in the component itself
         */
        record PointMatch(int parentPoint, int childPoint) implements Placement {}
    }

    /** Reads the rest of the glyph description from a reader positioned after the glyph header. */
    static CompositeGlyph read(FontReader glyph, int numGlyphs, GlyphBounds bounds) throws FontFormatException {
        List<Component> components = new ArrayList<>();
        boolean overlap = false;
        boolean hasInstructions = false;
        int flags;
        do {
            int index = components.size();
            int position = glyph.position();
            if (index == MAX_COMPONENTS) {
                throw glyph.error(position, "more than " + MAX_COMPONENTS + " components");
            }
            flags = glyph.readUInt16();
            if (index == 0) {
                // Only the first component is meaningful for overlaps.
                overlap = (flags & OVERLAP_COMPOUND) != 0;
                if ((flags & ARGS_ARE_XY_VALUES) == 0) {
                    throw glyph.error(position, "component 0 has no preceding points to be attached to");
                }
            }
            components.add(readComponent(glyph, index, flags, numGlyphs));
            hasInstructions |= (flags & WE_HAVE_INSTRUCTIONS) != 0;
        } while ((flags & MORE_COMPONENTS) != 0);
        if (hasInstructions) {
            glyph.skip(glyph.readUInt16());
        }
        return new CompositeGlyph(bounds, components, overlap, (flags & WE_HAVE_INSTRUCTIONS) != 0);
    }

    /** Reads a component from a reader positioned after its flags. */
    private static Component readComponent(FontReader glyph, int index, int flags, int numGlyphs)
            throws FontFormatException {
        int position = glyph.position();
        int scaleFlags = flags & (WE_HAVE_A_SCALE | WE_HAVE_AN_X_AND_Y_SCALE | WE_HAVE_A_TWO_BY_TWO);
        if (Integer.bitCount(scaleFlags) > 1) {
            // The length of the component would be ambiguous.
            throw glyph.error(position - 2, String.format(
                    "component %d has conflicting scale flags 0x%04X", index, scaleFlags));
        }
        int glyphId = glyph.readUInt16();
        if (glyphId >= numGlyphs) {
            throw glyph.error(position, "component " + index + " refers to glyph " + glyphId
                    + ", but there are only " + numGlyphs + " glyphs");
        }
        Placement placement = readPlacement(glyph, flags);

        double xScale = 1;
        double scale01 = 0;
        double scale10 = 0;
        double yScale = 1;
        switch (scaleFlags) {
            case WE_HAVE_A_SCALE -> xScale = yScale = glyph.readF2Dot14();
            case WE_HAVE_AN_X_AND_Y_SCALE -> {
                xScale = glyph.readF2Dot14();
                yScale = glyph.readF2Dot14();
            }
            case WE_HAVE_A_TWO_BY_TWO -> {
                xScale = glyph.readF2Dot14();
                scale01 = glyph.readF2Dot14();
                scale10 = glyph.readF2Dot14();
                yScale = glyph.readF2Dot14();
            }
            default -> {}
        }
        return new Component(
                glyphId, xScale, scale01, scale10, yScale, placement, (flags & USE_MY_METRICS) != 0);
    }

    private static Placement readPlacement(FontReader glyph, int flags) throws FontFormatException {
        boolean areWords = (flags & ARG_1_AND_2_ARE_WORDS) != 0;
        if ((flags & ARGS_ARE_XY_VALUES) == 0) {
            return areWords
                    ? new Placement.PointMatch(glyph.readUInt16(), glyph.readUInt16())
                    : new Placement.PointMatch(glyph.readUInt8(), glyph.readUInt8());
        }
        int x = areWords ? glyph.readInt16() : glyph.readInt8();
        int y = areWords ? glyph.readInt16() : glyph.readInt8();
        // Offsets are unscaled by default, which also applies if both flags are set.
        boolean asksForScaled = (flags & SCALED_COMPONENT_OFFSET) != 0;
        boolean asksForUnscaled = (flags & UNSCALED_COMPONENT_OFFSET) != 0;
        return new Placement.Offset(x, y, asksForScaled && !asksForUnscaled, asksForScaled && asksForUnscaled,
                (flags & ROUND_XY_TO_GRID) != 0);
    }
}
