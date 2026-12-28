package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * An instance of a face at a certain size. Measurements are in pixels and never rounded, so they can be added up along
 * a line. They keep the direction they have in the font, with y pointing up from the baseline.
 *
 * <p>Outlines stay in font units and are available from the instance. Pass them to a {@link Rasterizer} together with
 * {@link #scale()}.
 *
 * @param instance    position in the design space of the face, which only matters for variable fonts
 * @param pixelsPerEm size of the em square, positive and finite, not necessarily whole
 */
record ScaledFont(FontInstance instance, double pixelsPerEm) {

    /** Horizontal metrics of one glyph in pixels. */
    record ScaledGlyphMetrics(double advanceWidth, double leftSideBearing) {}

    /**
     * Line metrics in pixels, which are those of the default instance. Signs and sources are the same as in
     * {@link LineMetrics}.
     */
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
        Objects.requireNonNull(instance, "instance");
        if (!(pixelsPerEm > 0) || !Double.isFinite(pixelsPerEm)) {
            throw new IllegalArgumentException("Pixels per em must be positive and finite: " + pixelsPerEm);
        }
        // Preserve a nonzero scale and room for the widest unsigned advance and a full line.
        double scale = pixelsPerEm / instance.face().unitsPerEm();
        if (scale == 0 || !Double.isFinite(scale * Math.max(0xFFFF, instance.face().lineMetrics().lineHeight()))) {
            throw new IllegalArgumentException("Cannot represent scaled font metrics at " + pixelsPerEm + " ppem");
        }
    }

    /** Selects the default instance of a face, which is the only one of a font that is not variable. */
    ScaledFont(FontFace face, double pixelsPerEm) {
        this(face.defaultInstance(), pixelsPerEm);
    }

    FontFace face() {
        return instance.face();
    }

    /** Returns the number of pixels per font unit. */
    double scale() {
        return pixelsPerEm / face().unitsPerEm();
    }

    /**
     * Returns the scaled metrics of a glyph in the instance, or empty if the font has no usable ones. What the font
     * cannot adjust to the instance has the default value.
     *
     * @throws FontFormatException       if the font has metrics, but the glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     * @see FontInstance#metrics(int)
     */
    Optional<ScaledGlyphMetrics> metrics(int glyphId) throws FontFormatException {
        return instance.metrics(glyphId).map(this::scale);
    }

    /** Returns the scaled metrics that apply to an outline of the instance, or empty if the font has no usable ones. */
    Optional<ScaledGlyphMetrics> metrics(FaceOutline outline) {
        return instance.metrics(outline).map(this::scale);
    }

    ScaledLineMetrics lineMetrics() {
        LineMetrics metrics = face().lineMetrics();
        double scale = scale();
        return new ScaledLineMetrics(
                metrics.source(), scale * metrics.ascender(), scale * metrics.descender(), scale * metrics.lineGap());
    }

    private ScaledGlyphMetrics scale(InstanceMetrics metrics) {
        double scale = scale();
        return new ScaledGlyphMetrics(scale * metrics.advanceWidth(), scale * metrics.leftSideBearing());
    }
}
