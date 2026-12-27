package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * A single line of text laid out from left to right, not yet placed on a canvas.
 *
 * <p>Every code point becomes one glyph, in the order of the text. Each glyph starts where the advance width of the
 * previous one ends, moved by kerning if it is enabled. There is no shaping, bidirectional reordering or font fallback,
 * so scripts that need them are not displayed properly. Combining marks and invisible format characters are treated
 * like any others. They also separate the glyphs around them for kerning, except where a lookup in {@code GPOS} skips
 * them.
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
     * @param x            distance from the start of the line to the pen position of the glyph, negative if kerning
     *                     moves it there
     * @param advanceWidth advance width from the font without any adjustments, can be 0
     * @param kerning      adjustment of the distance to the next pen position, negative if the glyphs move closer
     *                     together. For the last glyph, it can only differ from 0 if it comes from {@code GPOS}.
     * @param xPlacement   distance from the pen position to the glyph origin, positive to the right. It does not affect
     *                     other glyphs. Only {@code GPOS} can make it differ from 0.
     * @param yPlacement   distance from the baseline to the glyph origin, positive up, otherwise like xPlacement
     */
    record LineGlyph(
            int codePoint, int textIndex, int glyphId, GlyphOutline outline, long x, int advanceWidth, int kerning,
            int xPlacement, int yPlacement) {

        /** Returns the distance to the next pen position or the end of the line. Kerning can make it negative. */
        long advance() {
            return (long) advanceWidth + kerning;
        }

        /** Returns the distance from the start of the line to the origin that the outline is relative to. */
        long originX() {
            return x + xPlacement;
        }
    }

    /** Tag of the Latin script, whose kerning applies unless another script is requested. */
    static final String DEFAULT_SCRIPT = "latn";

    private final ScaledFont font;
    private final Kerning kerning;
    private final List<LineGlyph> glyphs;
    private final double advanceWidth;

    private TextLine(ScaledFont font, Kerning kerning, List<LineGlyph> glyphs, double advanceWidth) {
        this.font = font;
        this.kerning = kerning;
        this.glyphs = glyphs;
        this.advanceWidth = advanceWidth;
    }

    /** Lays out a text without kerning, see {@link #layOut(ScaledFont, String, Kerning)}. */
    static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return layOut(font, text, Kerning.NONE);
    }

    /**
     * Lays out a text with the kerning for the Latin script and its default language, see
     * {@link #layOut(ScaledFont, String, Kerning, String, String)}.
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning) throws FontFormatException {
        return layOut(font, text, kerning, DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE);
    }

    /**
     * Lays out a text and reads the outlines of its glyphs. The text can be empty.
     *
     * <p>Line breaks and other control characters, including tabs, are not accepted. Split or expand them first.
     * Characters missing from the font and unpaired surrogates are shown as glyph 0 (.notdef).
     *
     * @param script   OpenType tag of the script of the whole text, such as {@code "latn"}. It only selects the
     *                 kerning in {@code GPOS}, and is not derived from the text.
     * @param language OpenType language system tag padded with spaces, such as {@code "DEU "}, or
     *                 {@link LayoutTable#DEFAULT_LANGUAGE}
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator,
     *                                  if the line is too wide to be measured, or if a tag is not valid
     * @throws FontFormatException      if the text is not empty and the font has no usable horizontal metrics or no
     *                                  supported outlines, or if a glyph is malformed
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning, String script, String language)
            throws FontFormatException {
        return layOut(font, text, kerning, script, language, _ -> {});
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, String, String)}, and explains the kerning.
     *
     * @param trace receives the pairs that the kerning comes from, including those with zero values. For each glyph,
     *              they add up to the adjustments in {@link LineGlyph}, except that a legacy override replaces the
     *              earlier values of its pair. Pairs in {@code GPOS} are reported lookup by lookup, and legacy ones
     *              from left to right. If the layout fails, some pairs may already have been reported.
     */
    static TextLine layOut(
            ScaledFont font, String text, Kerning kerning, String script, String language,
            Consumer<PairAdjustment> trace) throws FontFormatException {
        Objects.requireNonNull(kerning, "kerning");
        LayoutTable.parseTag(script); // also if they are not needed
        LayoutTable.parseTag(language);
        FontFace face = font.face();
        Optional<GposKerning> gpos = kerning == Kerning.GPOS || kerning == Kerning.AUTO
                ? face.gposKerning(script, language)
                : Optional.empty();
        boolean usesLegacy = gpos.isEmpty() && (kerning == Kerning.LEGACY || kerning == Kerning.AUTO)
                && face.hasLegacyKerning();
        Kerning source = gpos.isPresent() ? Kerning.GPOS : usesLegacy ? Kerning.LEGACY : Kerning.NONE;

        // GPOS can change either glyph of a pair, so resolve adjustments before assigning pen positions.
        int[] glyphIds = text.codePoints().map(face::glyphId).toArray();
        ValueRecord[] adjustments = switch (source) {
            case GPOS -> gpos.get().adjustments(glyphIds, trace);
            case LEGACY -> legacyAdjustments(face, glyphIds, trace);
            default -> null;
        };
        List<LineGlyph> glyphs = new ArrayList<>(glyphIds.length);
        long x = 0;
        int textIndex = 0;
        for (int i = 0; i < glyphIds.length; i++) {
            int codePoint = text.codePointAt(textIndex);
            if (isControl(codePoint)) {
                throw new IllegalArgumentException(String.format(
                        "Text must be a single line without control characters, found U+%04X at index %d",
                        codePoint, textIndex));
            }
            int glyphId = glyphIds[i];
            GlyphOutline outline = face.outline(glyphId);
            int advanceWidth = face.metrics(outline)
                    .orElseThrow(() -> new FontFormatException("Font has no usable horizontal metrics"))
                    .advanceWidth();
            ValueRecord value = adjustments == null ? ValueRecord.ZERO : adjustments[i];
            LineGlyph glyph = new LineGlyph(codePoint, textIndex, glyphId, outline, x, advanceWidth,
                    value.xAdvance(), value.xPlacement(), value.yPlacement());
            glyphs.add(glyph);
            x += glyph.advance();
            textIndex += Character.charCount(codePoint);
        }
        double advanceWidth = font.scale() * x;
        if (!Double.isFinite(advanceWidth)) {
            throw new IllegalArgumentException("Cannot represent the width of the line");
        }
        return new TextLine(font, source, List.copyOf(glyphs), advanceWidth);
    }

    private static ValueRecord[] legacyAdjustments(FontFace face, int[] glyphIds, Consumer<PairAdjustment> trace) {
        ValueRecord[] adjustments = new ValueRecord[glyphIds.length];
        Arrays.fill(adjustments, ValueRecord.ZERO);
        for (int i = 0; i + 1 < glyphIds.length; i++) {
            int left = i;
            int kerning = face.legacyKerning(glyphIds[i], glyphIds[i + 1], (source, value) -> trace.accept(
                    new PairAdjustment(left, left + 1, new ValueRecord(0, 0, value), Optional.empty(), source)));
            adjustments[i] = new ValueRecord(0, 0, kerning);
        }
        return adjustments;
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

    /**
     * Returns the source of the kerning that was used, which is never {@link Kerning#AUTO}. If the font has nothing
     * usable in the requested source, it is {@link Kerning#NONE}. It does not depend on the text, so it does not tell
     * whether anything was adjusted.
     */
    Kerning kerning() {
        return kerning;
    }

    /** Returns the glyphs in the order of the text, including those that draw nothing. The list is unmodifiable. */
    List<LineGlyph> glyphs() {
        return glyphs;
    }

    /**
     * Returns the sum of all advance widths and their kerning in pixels. It does not depend on where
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
