package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Horizontal metrics of TrueType glyphs at one position in the design space, which follow from their outlines and the
 * {@code gvar} table, and the outlines relative to the origins that belong to these metrics. As in {@link HvarTable},
 * the metrics are differences in font units to those of the default instance and are not rounded.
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
 *
 * <p>Metrics and pen positions refer to the origin of a glyph. If variations move it, the {@linkplain #outline outline}
 * moves in the opposite direction, so that the origin stays at 0. Bearings already count from the moved origin, so they
 * must not be corrected again. An origin that is not at 0 by default does not move the default outline, so only the
 * difference counts here.
 */
final class GvarMetrics {

    /**
     * Adjustments for one glyph with metrics of its own, in font units and not rounded.
     *
     * @param origin          distance that the origin moves, positive to the right
     * @param advanceWidth    adjustment of the advance width
     * @param leftSideBearing adjustment of the left side bearing, which counts from the moved origin
     */
    record Deltas(double origin, double advanceWidth, double leftSideBearing) {

        /**
         * Derives the adjustments from the deltas of a glyph.
         *
         * @param minimum smallest x coordinate of its varied outline, or infinite if it has no points
         */
        static Deltas of(Glyph glyph, GlyphDeltas deltas, double minimum) {
            int declared = switch (glyph) {
                case Glyph.Empty _ -> 0;
                case SimpleGlyph simple -> simple.bounds().xMin();
                case CompositeGlyph composite -> composite.bounds().xMin();
            };
            double origin = deltas.leftSideX();
            return new Deltas(origin, advanceWidth(deltas),
                    (minimum == Double.POSITIVE_INFINITY ? 0 : minimum - declared) - origin);
        }

        private static double advanceWidth(GlyphDeltas deltas) {
            return deltas.rightSideX() - deltas.leftSideX();
        }
    }

    /** Identifies this instance without keeping the font data alive in a cached outline. */
    static final class InstanceKey {
        private InstanceKey() {}
    }

    private final InstanceKey key = new InstanceKey();
    private final GvarTable gvar;
    private final GlyfTable glyf;
    private final NormalizedCoordinates coordinates;

    /** Only called by {@link GvarTable#metrics}, which checks that everything is for the same font. */
    GvarMetrics(GvarTable gvar, GlyfTable glyf, NormalizedCoordinates coordinates) {
        this.gvar = gvar;
        this.glyf = glyf;
        this.coordinates = coordinates;
    }

    InstanceKey key() {
        return key;
    }

    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /**
     * Returns the outline of a glyph relative to its origin. The origin is that of the glyph that provides the metrics,
     * without regard to how it is transformed or moved as a component. Those of other components do not matter.
     *
     * <p>The result also has the metrics, see {@link #glyph(FaceOutline)}. If the origin is unknown because a component
     * without contours provides the metrics and has malformed variations, it stays where it is by default, and so do the
     * metrics.
     *
     * @throws FontFormatException       for the same reasons as
     *                                   {@link GvarTable#outline(GlyfTable, int, NormalizedCoordinates)}
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphOutline outline(int glyphId) throws FontFormatException {
        return outline(glyphId, Optional.empty());
    }

    /**
     * Returns the same as {@link #outline(int)}.
     *
     * @param budget pays for the variations of any glyph, or empty to use the limit for a single outline
     */
    GlyphOutline outline(int glyphId, Optional<VariationBudget> budget) throws FontFormatException {
        if (coordinates.isDefault()) {
            return glyf.outline(glyphId);
        }
        OutlineResolver.Resolved resolved = gvar.resolve(glyf, glyphId, coordinates, budget);
        return resolved.metrics().map(deltas -> resolved.outline().withOrigin(this, deltas))
                .orElse(resolved.outline());
    }

    /** Selects a glyph without reading it. */
    GlyphSource glyph(int glyphId) {
        return new GlyphSource(glyphId, Optional.empty());
    }

    /**
     * Selects the glyph that provides the metrics of an outline. If the outline comes from {@link #outline}, nothing
     * has to be read again, except for the variations of a glyph without contours. The metrics are always those at this
     * position, even if the outline comes from another one.
     */
    GlyphSource glyph(FaceOutline outline) {
        return new GlyphSource(outline.metricsGlyphId(),
                outline instanceof GlyphOutline trueType ? trueType.metricDeltas(this) : Optional.empty());
    }

    /** Reads the parts of a glyph that a metric needs. Keep it only to get both metrics. */
    final class GlyphSource {

        private final int glyphId;
        private final Optional<Deltas> known;
        private Glyph glyph; // null until it is read, together with its deltas
        private GlyphDeltas deltas;

        private GlyphSource(int glyphId, Optional<Deltas> known) {
            this.glyphId = glyphId;
            this.known = known;
        }

        /**
         * Returns the adjustment of the advance width. This does not read the components of a composite glyph.
         *
         * @throws FontFormatException       if the glyph or its own variations are malformed, see
         *                                   {@link GvarTable#deltas}
         * @throws IndexOutOfBoundsException if the font has no such glyph
         */
        double advanceWidthDelta() throws FontFormatException {
            if (known.isPresent()) {
                return known.get().advanceWidth;
            }
            read();
            return Deltas.advanceWidth(deltas);
        }

        /**
         * Returns the adjustment of the left side bearing. This resolves the outline of a composite glyph.
         *
         * @throws FontFormatException       for the same reasons as {@link #advanceWidthDelta} and
         *                                   {@link GvarTable#outline(GlyfTable, int, NormalizedCoordinates)}
         * @throws IndexOutOfBoundsException if the font has no such glyph
         */
        double leftSideBearingDelta() throws FontFormatException {
            if (known.isPresent()) {
                return known.get().leftSideBearing;
            }
            read();
            return coordinates.isDefault() ? 0 : Deltas.of(glyph, deltas, minimum()).leftSideBearing;
        }

        private void read() throws FontFormatException {
            if (deltas == null) {
                glyph = glyf.glyph(glyphId);
                deltas = gvar.deltas(glyphId, glyph, coordinates);
            }
        }

        /** Returns the smallest coordinate, which is infinite if there are no points. */
        private double minimum() throws FontFormatException {
            double minimum = Double.POSITIVE_INFINITY;
            switch (glyph) {
                case Glyph.Empty _ -> {}
                case SimpleGlyph simple -> {
                    for (int i = 0; i < simple.pointCount(); i++) {
                        minimum = Math.min(minimum, simple.x(i) + deltas.x(i));
                    }
                }
                case CompositeGlyph _ -> {
                    // Not relative to the origin, because the caller subtracts that.
                    GlyphOutline outline = gvar.outline(glyf, glyphId, coordinates);
                    for (int i = 0; i < outline.pointCount(); i++) {
                        minimum = Math.min(minimum, outline.x(i));
                    }
                }
            }
            return minimum;
        }
    }
}
