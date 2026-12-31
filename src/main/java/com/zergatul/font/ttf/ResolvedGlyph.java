package com.zergatul.font.ttf;

import java.util.List;
import java.util.Optional;

/**
 * Character of a text together with the font and glyph that show it, before any glyph is read and before any
 * substitutions.
 *
 * @param codePoint code point from the text, or the value of an unpaired surrogate
 * @param variation selector after the character, or empty if there is none
 * @param textIndex index of the first UTF-16 code unit of the character in the text
 * @param glyphId   glyph in the face, which already takes the variation into account
 * @param segmentIndex index of the segment that contains the character in {@link SegmentedText#segments()}, or 0 if the
 *                  text is a single string
 */
record ResolvedGlyph(
        int codePoint, Optional<Variation> variation, int textIndex, FontFace face, int glyphId, int segmentIndex) {

    /** Creates a character of a text that is a single string. */
    ResolvedGlyph(int codePoint, Optional<Variation> variation, int textIndex, FontFace face, int glyphId) {
        this(codePoint, variation, textIndex, face, glyphId, 0);
    }

    /**
     * Returns the index after the last UTF-16 code unit of the character in the text, including its selector. Further
     * selectors, which are ignored, do not count.
     */
    int textEnd() {
        return textIndex + Character.charCount(codePoint)
                + variation.map(value -> Character.charCount(value.selector())).orElse(0);
    }

    /**
     * Selects the fonts and glyphs for a line of text. Every character has one glyph. A variation selector belongs to
     * the character directly before it. It does not have a glyph of its own, even if no font supports the sequence.
     * Selectors that do not follow a character, including any after the first one, are ignored.
     *
     * <p>The fallback is asked at most once for each different character, and for each different sequence. With
     * {@link FallbackStrategy#COMBINING_SEQUENCE}, a font for a base character and all of its marks is preferred, and
     * the fallback is asked at most once for each different character in total.
     *
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator. This
     *                                  is checked before the fallback is used.
     */
    static List<ResolvedGlyph> resolve(FontFace primary, FontFallback fallback, String text) {
        return resolve(primary, fallback, SegmentedText.of(text));
    }

    /**
     * Selects the same fonts and glyphs as for the joined text, and adds the segment of each character. The boundaries
     * have no effect on the selection.
     */
    static List<ResolvedGlyph> resolve(FontFace primary, FontFallback fallback, SegmentedText text) {
        checkCharacters(text.text());
        return new CharacterResolver(primary, fallback).resolve(text);
    }

    private static void checkCharacters(String text) {
        int codePoint;
        for (int i = 0; i < text.length(); i += Character.charCount(codePoint)) {
            codePoint = text.codePointAt(i);
            if (isControl(codePoint)) {
                throw new IllegalArgumentException(String.format(
                        "Text must be a single line without control characters, found U+%04X at index %d",
                        codePoint, i));
            }
        }
    }

    private static boolean isControl(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true;
            default -> false;
        };
    }
}
