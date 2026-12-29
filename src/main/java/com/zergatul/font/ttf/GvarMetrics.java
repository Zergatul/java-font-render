package com.zergatul.font.ttf;

/**
 * Horizontal metrics of TrueType glyphs at one position in the design space, which follow from their outlines and the
 * {@code gvar} table. As in {@link HvarTable}, they are differences in font units to the metrics of the default
 * instance and are not rounded.
 *
 * <p>The first two phantom points of a glyph are its origin and the end of its advance width. By default, the origin is
 * at {@code xMin - leftSideBearing}, with the minimum that the glyph declares, and the other point follows after the
 * advance width. Variations move both of them. The left side bearing is the distance from the origin to the smallest
 * coordinate of all points, no matter if they are on the curve, because this is how the specification defines the
 * bounds of a glyph. It can therefore be less than the distance to the ink. A glyph without any points has no such
 * coordinate, so only the origin counts.
 *
 * <p>These are the metrics of the glyph itself. The caller has to select the component that provides those of a
 * composite glyph, see {@link GlyphOutline#metricsGlyphId()}.
 */
final class GvarMetrics {

    private final GvarTable gvar;
    private final GlyfTable glyf;
    private final NormalizedCoordinates coordinates;

    /** Only called by {@link GvarTable#metrics}, which checks that everything is for the same font. */
    GvarMetrics(GvarTable gvar, GlyfTable glyf, NormalizedCoordinates coordinates) {
        this.gvar = gvar;
        this.glyf = glyf;
        this.coordinates = coordinates;
    }

    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /** Selects a glyph without reading it. */
    GlyphSource glyph(int glyphId) {
        return new GlyphSource(glyphId);
    }

    /** Reads the parts of a glyph that a metric needs. Keep it only to get both metrics. */
    final class GlyphSource {

        private final int glyphId;
        private Glyph glyph; // null until it is read, together with its deltas
        private GlyphDeltas deltas;

        private GlyphSource(int glyphId) {
            this.glyphId = glyphId;
        }

        /**
         * Returns the adjustment of the advance width. This does not read the components of a composite glyph.
         *
         * @throws FontFormatException       if the glyph or its own variations are malformed, see
         *                                   {@link GvarTable#deltas}
         * @throws IndexOutOfBoundsException if the font has no such glyph
         */
        double advanceWidthDelta() throws FontFormatException {
            read();
            return deltas.rightSideX() - deltas.leftSideX();
        }

        /**
         * Returns the adjustment of the left side bearing. This resolves the outline of a composite glyph.
         *
         * @throws FontFormatException       for the same reasons as {@link #advanceWidthDelta} and
         *                                   {@link GvarTable#outline(GlyfTable, int, NormalizedCoordinates)}
         * @throws IndexOutOfBoundsException if the font has no such glyph
         */
        double leftSideBearingDelta() throws FontFormatException {
            read();
            return coordinates.isDefault() ? 0 : minimumDelta() - deltas.leftSideX();
        }

        private void read() throws FontFormatException {
            if (deltas == null) {
                glyph = glyf.glyph(glyphId);
                deltas = gvar.deltas(glyphId, glyph, coordinates);
            }
        }

        /** Returns the difference between the smallest coordinate and the declared one. */
        private double minimumDelta() throws FontFormatException {
            double minimum = Double.POSITIVE_INFINITY;
            int declared = 0;
            switch (glyph) {
                case Glyph.Empty _ -> {}
                case SimpleGlyph simple -> {
                    declared = simple.bounds().xMin();
                    for (int i = 0; i < simple.pointCount(); i++) {
                        minimum = Math.min(minimum, simple.x(i) + deltas.x(i));
                    }
                }
                case CompositeGlyph composite -> {
                    declared = composite.bounds().xMin();
                    GlyphOutline outline = gvar.outline(glyf, glyphId, coordinates);
                    for (int i = 0; i < outline.pointCount(); i++) {
                        minimum = Math.min(minimum, outline.x(i));
                    }
                }
            }
            return minimum == Double.POSITIVE_INFINITY ? 0 : minimum - declared;
        }
    }
}
