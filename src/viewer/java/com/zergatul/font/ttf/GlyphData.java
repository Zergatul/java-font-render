package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Parsed glyph with everything the viewer shows about it. Coordinates are in font units.
 *
 * @param instance       instance of the font that the outline belongs to, or empty if it does not come from a font
 * @param declaredBounds bounds from the glyph header, or empty if the glyph has no data. Only TrueType glyphs have one.
 *                       It describes the default outline, so this is also empty for other instances of a font whose
 *                       outlines vary.
 * @param metrics        metrics that apply to the outline, or empty if the font has no usable ones. They are for the
 *                       same instance, unless the font cannot adjust them.
 */
record GlyphData(
        Optional<FontInstance> instance, int glyphId, String kind, FaceOutline outline, Optional<OutlineBounds> bounds,
        Optional<GlyphBounds> declaredBounds, Optional<InstanceMetrics> metrics, GlyphPoints points,
        ImpliedPoints impliedPoints) {

    /** On-curve points that a TrueType font leaves out between consecutive off-curve points. */
    record ImpliedPoints(double[] xs, double[] ys) {

        static ImpliedPoints of(FaceOutline outline) {
            return switch (outline) {
                case GlyphOutline trueType -> between(trueType);
                case CffGlyphOutline _ -> new ImpliedPoints(new double[0], new double[0]);
            };
        }

        private static ImpliedPoints between(GlyphOutline outline) {
            double[] xs = new double[outline.pointCount()];
            double[] ys = new double[outline.pointCount()];
            int count = 0;
            int first = 0;
            for (int contour = 0; contour < outline.contourCount(); contour++) {
                int last = outline.contourEnd(contour);
                int previous = last;
                for (int i = first; i <= last; i++) {
                    if (!outline.onCurve(previous) && !outline.onCurve(i)) {
                        xs[count] = (outline.x(previous) + outline.x(i)) / 2;
                        ys[count++] = (outline.y(previous) + outline.y(i)) / 2;
                    }
                    previous = i;
                }
                first = last + 1;
            }
            return new ImpliedPoints(Arrays.copyOf(xs, count), Arrays.copyOf(ys, count));
        }

        int count() {
            return xs.length;
        }
    }

    /**
     * Reads a glyph of an instance whose outlines come from the font.
     *
     * @param outlines has outlines and metrics from earlier renders
     */
    static GlyphData read(FontInstance instance, int glyphId, OutlineCache outlines) throws FontFormatException {
        OutlineCache.CachedGlyph cached = outlines.glyph(instance, glyphId);
        return switch (instance.face().outlineFormat()) {
            case TRUETYPE -> readTrueType(instance, glyphId, cached);
            case CFF -> create(instance, glyphId, "CFF (cubic)", cached, Optional.empty());
            case CFF2 -> create(instance, glyphId, "CFF2 (cubic)", cached, Optional.empty());
        };
    }

    private static GlyphData readTrueType(FontInstance instance, int glyphId, OutlineCache.CachedGlyph cached)
            throws FontFormatException {
        Glyph glyph = instance.face().glyph(glyphId);
        String kind = switch (glyph) {
            case Glyph.Empty _ -> "empty";
            case SimpleGlyph _ -> "simple";
            case CompositeGlyph composite -> "composite of " + composite.components().size();
        };
        Optional<GlyphBounds> declaredBounds = switch (glyph) {
            case Glyph.Empty _ -> Optional.empty();
            case SimpleGlyph simple -> Optional.of(simple.bounds());
            case CompositeGlyph composite -> Optional.of(composite.bounds());
        };
        boolean usesDefaultOutline = instance.coordinates().isDefault() || !instance.face().hasVaryingOutlines();
        return create(instance, glyphId, kind, cached, usesDefaultOutline ? declaredBounds : Optional.empty());
    }

    private static GlyphData create(
            FontInstance instance, int glyphId, String kind, OutlineCache.CachedGlyph cached,
            Optional<GlyphBounds> declaredBounds) {
        FaceOutline outline = cached.outline();
        return new GlyphData(Optional.of(instance), glyphId, kind, outline, outline.bounds(), declaredBounds,
                cached.metrics(), GlyphPoints.of(outline), ImpliedPoints.of(outline));
    }

    /** Names the advance width, which can belong to the default instance although the outline does not. */
    String advanceLabel() {
        return metrics.flatMap(InstanceMetrics::advanceProblem).isEmpty() ? "advance" : "default advance";
    }

    /**
     * Describes the metrics. The label of each value tells if it belongs to the default instance although the outline
     * does not. The reason follows for the advance width. For the left side bearing, it is usually the same or that the
     * font has no such data, which is common.
     *
     * @param scale pixels per font unit
     */
    String describeMetrics(double scale) {
        if (metrics.isEmpty()) {
            return "no supported metrics";
        }
        InstanceMetrics metrics = this.metrics.get();
        return String.format(Locale.US, "%s %,d units (%.2f px)  ·  %s %,d units",
                advanceLabel(), metrics.advanceWidth(), metrics.advanceWidth() * scale,
                metrics.leftSideBearingProblem().isEmpty() ? "left side bearing" : "default left side bearing",
                metrics.leftSideBearing())
                + metrics.advanceProblem().map(problem -> "  ·  " + problem).orElse("");
    }
}
