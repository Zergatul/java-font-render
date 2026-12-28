package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Character of a text together with the font and glyph that show it, before any glyph is read and before any
 * substitutions.
 *
 * @param codePoint code point from the text, or the value of an unpaired surrogate
 * @param variation selector after the character, or empty if there is none
 * @param textIndex index of the first UTF-16 code unit of the character in the text
 * @param glyphId   glyph in the face, which already takes the variation into account
 */
record ResolvedGlyph(int codePoint, Optional<Variation> variation, int textIndex, FontFace face, int glyphId) {

    private static final int NO_SELECTOR = 0;

    private record Sequence(int codePoint, int selector) {}

    private record Choice(Optional<Variation> variation, FontFace face, int glyphId) {}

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
     * <p>The fallback is asked at most once for each different character, and for each different sequence.
     *
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator. This
     *                                  is checked before the fallback is used.
     */
    static List<ResolvedGlyph> resolve(FontFace primary, FontFallback fallback, String text) {
        checkCharacters(text);
        Map<Sequence, Choice> choices = new HashMap<>();
        List<ResolvedGlyph> glyphs = new ArrayList<>(text.length());
        int next;
        for (int index = 0; index < text.length(); index = next) {
            int codePoint = text.codePointAt(index);
            next = index + Character.charCount(codePoint);
            if (Variation.isSelector(codePoint)) {
                continue; // It would have been consumed below if it belonged to a character.
            }
            int selector = NO_SELECTOR;
            if (next < text.length() && Character.getType(codePoint) != Character.SURROGATE
                    && Variation.isSelector(text.codePointAt(next))) {
                selector = text.codePointAt(next);
                next += Character.charCount(selector);
            }
            Choice choice = choices.computeIfAbsent(
                    new Sequence(codePoint, selector), sequence -> choose(primary, fallback, sequence));
            glyphs.add(new ResolvedGlyph(codePoint, choice.variation(), index, choice.face(), choice.glyphId()));
        }
        return glyphs;
    }

    private static Choice choose(FontFace primary, FontFallback fallback, Sequence sequence) {
        int codePoint = sequence.codePoint();
        int selector = sequence.selector();
        if (selector == NO_SELECTOR) {
            FontFace face = fallback.select(primary, codePoint);
            return new Choice(Optional.empty(), face, face.glyphId(codePoint));
        }
        FontFace face = fallback.select(primary, codePoint, selector);
        VariationGlyph glyph = face.variation(codePoint, selector);
        return new Choice(Optional.of(new Variation(selector, glyph.support())), face, glyph.glyphId());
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
