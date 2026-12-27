package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A single line of text laid out from left to right, not yet placed on a canvas.
 *
 * <p>Every code point becomes one glyph, in the order of the text. Each glyph starts where the advance width of the
 * previous one ends, moved by the kerning of the two if it is enabled. There is no shaping, bidirectional reordering
 * or font fallback, so scripts that need them are not displayed properly. Combining marks and invisible format
 * characters are treated like any others, so they also separate the glyphs around them for kerning.
 *
 * <p>The pen is tracked in whole font units, which are scaled only once for each position. Neither rounding errors
 * nor positioning on the pixel grid accumulate along the line.
 */
final class TextLine {

    /**
     * One glyph of the line in font units.
     *
     * @param codePoint    code point from the text, or the value of an unpaired surrogate
     * @param textIndex    index of the first UTF-16 code unit of the code point in the text
     * @param glyphId      0 (.notdef) if the font does not have the character
     * @param outline      outline relative to the glyph origin, which already includes the left side bearing
     * @param x            distance from the start of the line to the glyph origin, negative if kerning moves it there
     * @param advanceWidth advance width from the font without any adjustments, can be 0
     * @param kerning      adjustment of the distance to the next glyph, negative if they move closer together. It is 0
     *                     for the last glyph.
     */
    record LineGlyph(
            int codePoint, int textIndex, int glyphId, GlyphOutline outline, long x, int advanceWidth, int kerning) {

        /** Returns the distance to the next glyph origin or the end of the line. Kerning can make it negative. */
        long advance() {
            return (long) advanceWidth + kerning;
        }

        private LineGlyph withKerning(int kerning) {
            return new LineGlyph(codePoint, textIndex, glyphId, outline, x, advanceWidth, kerning);
        }
    }

    private final ScaledFont font;
    private final List<LineGlyph> glyphs;
    private final double advanceWidth;

    private TextLine(ScaledFont font, List<LineGlyph> glyphs, double advanceWidth) {
        this.font = font;
        this.glyphs = glyphs;
        this.advanceWidth = advanceWidth;
    }

    /** Lays out a text without kerning, see {@link #layOut(ScaledFont, String, Kerning)}. */
    static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return layOut(font, text, Kerning.NONE);
    }

    /**
     * Lays out a text and reads the outlines of its glyphs. The text can be empty.
     *
     * <p>Line breaks and other control characters, including tabs, are not accepted. Split or expand them first.
     * Characters missing from the font and unpaired surrogates are shown as glyph 0 (.notdef).
     *
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator,
     *                                  or if the line is too wide to be measured
     * @throws FontFormatException      if the text is not empty and the font has no usable horizontal metrics or no
     *                                  supported outlines, or if a glyph is malformed
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning) throws FontFormatException {
        Objects.requireNonNull(kerning, "kerning");
        FontFace face = font.face();
        boolean applyKerning = kerning == Kerning.LEGACY && face.hasLegacyKerning();
        List<LineGlyph> glyphs = new ArrayList<>();
        long x = 0;
        for (int i = 0; i < text.length();) {
            int codePoint = text.codePointAt(i);
            if (isControl(codePoint)) {
                throw new IllegalArgumentException(String.format(
                        "Text must be a single line without control characters, found U+%04X at index %d",
                        codePoint, i));
            }
            int glyphId = face.glyphId(codePoint);
            GlyphOutline outline = face.outline(glyphId);
            int advanceWidth = face.metrics(outline)
                    .orElseThrow(() -> new FontFormatException("Font has no usable horizontal metrics"))
                    .advanceWidth();
            if (applyKerning && !glyphs.isEmpty()) {
                LineGlyph previous = glyphs.getLast();
                int adjustment = face.legacyKerning(previous.glyphId(), glyphId);
                if (adjustment != 0) {
                    glyphs.set(glyphs.size() - 1, previous.withKerning(adjustment));
                    x += adjustment;
                }
            }
            glyphs.add(new LineGlyph(codePoint, i, glyphId, outline, x, advanceWidth, 0));
            x += advanceWidth;
            i += Character.charCount(codePoint);
        }
        double advanceWidth = font.scale() * x;
        if (!Double.isFinite(advanceWidth)) {
            throw new IllegalArgumentException("Cannot represent the width of the line");
        }
        return new TextLine(font, List.copyOf(glyphs), advanceWidth);
    }

    private static boolean isControl(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        };
    }

    ScaledFont font() {
        return font;
    }

    /** Returns the glyphs in the order of the text, including those that draw nothing. The list is unmodifiable. */
    List<LineGlyph> glyphs() {
        return glyphs;
    }

    /**
     * Returns the sum of all advance widths and the kerning between the glyphs in pixels. It does not depend on where
     * the line is placed. Glyphs can extend beyond it on both sides. Extreme kerning can make it negative.
     */
    double advanceWidth() {
        return advanceWidth;
    }

    /**
     * Places the line on a canvas. The same line can be placed any number of times.
     *
     * @param x         horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY vertical position of the baseline in pixels, pointing down and not necessarily whole
     * @throws IllegalArgumentException if the start of the line or any glyph origin is more than
     *                                  {@link Rasterizer#MAX_DISTANCE} away from 0 on either axis
     */
    PlacedTextLine place(double x, double baselineY, GlyphPositioning positioning) {
        return PlacedTextLine.create(this, x, baselineY, positioning);
    }
}
