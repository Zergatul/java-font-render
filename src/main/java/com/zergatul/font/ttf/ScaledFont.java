package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * A face at a certain size. Measurements are in pixels and never rounded, so they can be added up along a line.
 * They keep the direction they have in the font, with y pointing up from the baseline.
 *
 * <p>Outlines stay in font units and are available from the face. Pass them to a {@link Rasterizer} together with
 * {@link #scale()}.
 *
 * @param pixelsPerEm size of the em square, positive and finite, not necessarily whole
 */
record ScaledFont(FontFace face, double pixelsPerEm) {

    /** Horizontal metrics of one glyph in pixels. */
    record ScaledGlyphMetrics(double advanceWidth, double leftSideBearing) {}

    /** Line metrics in pixels. Signs and sources are the same as in {@link LineMetrics}. */
    record ScaledLineMetrics(LineMetrics.Source source, double ascender, double descender, double lineGap) {

        /**
         * Returns the distance between the baselines of consecutive lines. On a canvas with y pointing down, add it to
         * a baseline to get the next one.
         */
        double lineHeight() {
            return ascender - descender + lineGap;
        }
    }

    ScaledFont {
        Objects.requireNonNull(face, "face");
        if (!(pixelsPerEm > 0) || !Double.isFinite(pixelsPerEm)) {
            throw new IllegalArgumentException("Pixels per em must be positive and finite: " + pixelsPerEm);
        }
        // Preserve a nonzero scale and room for the widest unsigned advance and a full line.
        double scale = pixelsPerEm / face.unitsPerEm();
        if (scale == 0 || !Double.isFinite(scale * Math.max(0xFFFF, face.lineMetrics().lineHeight()))) {
            throw new IllegalArgumentException("Cannot represent scaled font metrics at " + pixelsPerEm + " ppem");
        }
    }

    /** Returns the number of pixels per font unit. */
    double scale() {
        return pixelsPerEm / face.unitsPerEm();
    }

    /**
     * Returns the scaled metrics of a glyph, or empty if the font has no usable ones.
     *
     * @throws FontFormatException       if the font has metrics, but the glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     * @see FontFace#metrics(int)
     */
    Optional<ScaledGlyphMetrics> metrics(int glyphId) throws FontFormatException {
        return face.metrics(glyphId).map(this::scale);
    }

    /** Returns the scaled metrics that apply to an outline of the face, or empty if the font has no usable ones. */
    Optional<ScaledGlyphMetrics> metrics(GlyphOutline outline) {
        return face.metrics(outline).map(this::scale);
    }

    ScaledLineMetrics lineMetrics() {
        LineMetrics metrics = face.lineMetrics();
        double scale = scale();
        return new ScaledLineMetrics(
                metrics.source(), scale * metrics.ascender(), scale * metrics.descender(), scale * metrics.lineGap());
    }

    private ScaledGlyphMetrics scale(GlyphMetrics metrics) {
        double scale = scale();
        return new ScaledGlyphMetrics(scale * metrics.advanceWidth(), scale * metrics.leftSideBearing());
    }
}
