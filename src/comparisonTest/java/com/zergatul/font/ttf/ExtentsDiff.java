package com.zergatul.font.ttf;

import java.util.List;

/**
 * Compares the outlines in a line of TrueType glyphs with the extents that HarfBuzz calculates for them. Both are
 * relative to the origin of the glyph, so an outline that did not follow a moved origin would be in another place.
 *
 * <p>HarfBuzz calculates in single precision and rounds every side outwards. If a side is close to a whole number, the
 * rounded one can therefore be the next one.
 *
 * <p>If the origin of a glyph is not at 0 by default, HarfBuzz moves its outline by this distance, while the library
 * draws it as it is in the font. The specification does not allow this in variable fonts.
 */
final class ExtentsDiff {

    private final double tolerance;
    private final GvarTable gvar;
    private final HmtxTable hmtx;

    int compared;
    int movedOrigins; // through variations
    int otherDefaultOrigins;

    /** @param tolerance in font units, for the effects of single precision and different coordinates */
    ExtentsDiff(TableDirectory font, FontFace face, double tolerance) throws FontFormatException {
        MaxpTable maxp = MaxpTable.read(font.open(MaxpTable.TAG));
        this.tolerance = tolerance;
        gvar = GvarTable.read(font.open(GvarTable.TAG), face.variations().orElseThrow().axes().size(), maxp.numGlyphs());
        hmtx = HmtxTable.read(font.open(HmtxTable.TAG), HheaTable.read(font.open(HheaTable.TAG)), maxp);
    }

    /** Describes the first difference, or returns an empty string if there is none. */
    String compare(List<TextLine.LineGlyph> glyphs, List<HbShape.Extents> reference) throws FontFormatException {
        for (int i = 0; i < glyphs.size(); i++) {
            GlyphOutline outline = (GlyphOutline) glyphs.get(i).outline();
            double[] box = {
                    Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
                    Double.POSITIVE_INFINITY };
            for (int point = 0; point < outline.pointCount(); point++) {
                box[0] = Math.min(box[0], outline.x(point));
                box[1] = Math.max(box[1], outline.y(point));
                box[2] = Math.max(box[2], outline.x(point));
                box[3] = Math.min(box[3], outline.y(point));
            }
            if (!(box[0] < box[2] && box[3] < box[1])) {
                continue;
            }
            FontInstance instance = glyphs.get(i).font().instance();
            int source = outline.metricsGlyphId();
            int origin = instance.coordinates().isDefault()
                    ? 0 : defaultOrigin(instance.face().glyph(source), hmtx.metrics(source));
            box[0] -= origin;
            box[2] -= origin;
            HbShape.Extents extents = reference.get(i);
            if (isOutside(-box[0], -extents.left()) || isOutside(box[1], extents.top())
                    || isOutside(box[2], extents.right()) || isOutside(-box[3], -extents.bottom())) {
                return "Glyph " + i + " with ID " + glyphs.get(i).glyphId() + " and the metrics of " + source
                        + "\n  library   left " + box[0] + ", top " + box[1] + ", right " + box[2] + ", bottom "
                        + box[3] + "\n  HarfBuzz  " + extents;
            }
            compared++;
            otherDefaultOrigins += origin == 0 ? 0 : 1;
            movedOrigins += gvar.deltas(source, instance.face().glyph(source), instance.coordinates()).leftSideX() == 0
                    ? 0 : 1;
        }
        return "";
    }

    /** Checks a coordinate that was rounded up. */
    private boolean isOutside(double exact, int rounded) {
        return rounded < exact - tolerance || rounded > exact + 1 + tolerance;
    }

    /** Returns where the first phantom point of a glyph is in the default instance. */
    static int defaultOrigin(Glyph glyph, GlyphMetrics metrics) {
        int bearing = metrics.leftSideBearing();
        return switch (glyph) {
            case Glyph.Empty _ -> -bearing;
            case SimpleGlyph simple -> simple.bounds().xMin() - bearing;
            case CompositeGlyph composite -> composite.bounds().xMin() - bearing;
        };
    }
}
