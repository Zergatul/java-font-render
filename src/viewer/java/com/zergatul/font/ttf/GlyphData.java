package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.Optional;

/**
 * Parsed glyph with everything the viewer shows about it. Coordinates are in font units.
 *
 * @param declaredBounds bounds from the glyph header, or empty if the glyph has no data
 * @param metrics        metrics that apply to the outline, or empty if the font has no usable ones
 */
record GlyphData(
        int glyphId, String kind, GlyphOutline outline, Optional<OutlineBounds> bounds,
        Optional<GlyphBounds> declaredBounds, Optional<GlyphMetrics> metrics, ImpliedPoints impliedPoints) {

    /** On-curve points that the font leaves out between consecutive off-curve points. */
    record ImpliedPoints(double[] xs, double[] ys) {

        static ImpliedPoints of(GlyphOutline outline) {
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

    /** Reads a glyph of a face whose outlines are available, which are TrueType ones or come from AWT. */
    static GlyphData read(FontFace face, int glyphId) throws FontFormatException {
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
            GlyphOutline outline = face.outline(glyphId);
            return new GlyphData(glyphId, face.outlineFormat() + " (AWT → quadratic)", outline, outline.bounds(),
                    Optional.empty(), face.metrics(outline), ImpliedPoints.of(outline));
        }
        Glyph glyph = face.glyph(glyphId);
        GlyphOutline outline = face.outline(glyphId);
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
        return new GlyphData(
                glyphId, kind, outline, outline.bounds(), declaredBounds,
                face.metrics(outline), ImpliedPoints.of(outline));
    }
}
