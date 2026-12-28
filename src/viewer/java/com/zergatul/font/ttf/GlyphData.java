package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.Optional;

/**
 * Parsed glyph with everything the viewer shows about it. Coordinates are in font units.
 *
 * @param instance       instance of the font that the outline belongs to, or empty if it does not come from a font
 * @param declaredBounds bounds from the glyph header, or empty if the glyph has no data. Only TrueType glyphs have one.
 * @param metrics        metrics that apply to the outline, or empty if the font has no usable ones. They are those of the
 *                       default instance, even if the outline is from another one.
 */
record GlyphData(
        Optional<FontInstance> instance, int glyphId, String kind, FaceOutline outline, Optional<OutlineBounds> bounds,
        Optional<GlyphBounds> declaredBounds, Optional<GlyphMetrics> metrics, GlyphPoints points,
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

    /** Reads a glyph of an instance whose outlines come from the font. */
    static GlyphData read(FontInstance instance, int glyphId) throws FontFormatException {
        FaceOutline outline = instance.outline(glyphId);
        return switch (instance.face().outlineFormat()) {
            case TRUETYPE -> readTrueType(instance, glyphId, outline);
            case CFF -> create(instance, glyphId, "CFF (cubic)", outline, Optional.empty());
            case CFF2 -> create(instance, glyphId, "CFF2 (cubic)", outline, Optional.empty());
        };
    }

    private static GlyphData readTrueType(FontInstance instance, int glyphId, FaceOutline outline)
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
        return create(instance, glyphId, kind, outline, declaredBounds);
    }

    private static GlyphData create(
            FontInstance instance, int glyphId, String kind, FaceOutline outline,
            Optional<GlyphBounds> declaredBounds) {
        return new GlyphData(Optional.of(instance), glyphId, kind, outline, outline.bounds(), declaredBounds,
                instance.face().metrics(outline), GlyphPoints.of(outline), ImpliedPoints.of(outline));
    }

    /** Names the advance width, which does not belong to the outline if this is not the default instance. */
    String advanceLabel() {
        return instance.isEmpty() || instance.get().coordinates().isDefault() ? "advance" : "default advance";
    }
}
