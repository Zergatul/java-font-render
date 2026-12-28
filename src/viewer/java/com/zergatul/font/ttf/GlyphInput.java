package com.zergatul.font.ttf;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Interprets what the user types to select a glyph, and formats code points. The messages of exceptions are shown to
 * the user.
 */
final class GlyphInput {

    /**
     * Character that the user entered.
     *
     * @param selector variation selector after it, or empty if there is none
     */
    record Input(int codePoint, OptionalInt selector) {}

    /** Number of characters of a ligature that are described in one line. */
    private static final int MAX_CHARACTERS = 6;

    private GlyphInput() {}

    /**
     * Accepts everything that {@link #parseCodePoint} does, optionally followed by a variation selector. The selector
     * has to be in the same notation as the character, such as {@code U+2764 U+FE0F}.
     *
     * @throws IllegalArgumentException if the text is anything else
     */
    static Input parseCharacter(String text) {
        for (String characters : new String[] { text, text.strip() }) { // A space can also be the character.
            int[] codePoints = characters.length() > 4 ? new int[0] : characters.codePoints().toArray();
            if (codePoints.length == 2 && isSequence(codePoints[0], codePoints[1])) {
                return new Input(checkScalar(codePoints[0]), OptionalInt.of(codePoints[1]));
            }
        }
        String[] parts = text.strip().split("\\s+", 3);
        if (parts.length == 2 && isNotation(parts[0]) && isNotation(parts[1])) {
            int codePoint = parseCodePoint(parts[0]);
            int selector = parseCodePoint(parts[1]);
            if (!isSequence(codePoint, selector)) {
                throw new IllegalArgumentException(
                        "Only a variation selector such as U+FE0F can follow the character.");
            }
            return new Input(codePoint, OptionalInt.of(selector));
        }
        return new Input(parseCodePoint(text), OptionalInt.empty());
    }

    private static boolean isSequence(int codePoint, int selector) {
        return Variation.isSelector(selector) && !Variation.isSelector(codePoint);
    }

    private static boolean isNotation(String text) {
        return text.regionMatches(true, 0, "U+", 0, 2);
    }

    /**
     * Accepts a single character, including a space, or a code point such as {@code U+1F600}.
     *
     * @throws IllegalArgumentException if the text is neither, or is not a Unicode scalar value
     */
    static int parseCodePoint(String text) {
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Enter a character or a code point such as U+1F600.");
        }
        if (isSingleCodePoint(text)) {
            return checkScalar(text.codePointAt(0));
        }
        String stripped = text.strip();
        if (isSingleCodePoint(stripped)) {
            return checkScalar(stripped.codePointAt(0));
        }
        if (isNotation(stripped)) {
            String digits = stripped.substring(2);
            if (!digits.matches("[0-9A-Fa-f]{1,8}")) {
                throw new IllegalArgumentException("Enter hexadecimal digits after U+, for example U+1F600.");
            }
            long value = Long.parseLong(digits, 16);
            if (value > Character.MAX_CODE_POINT) {
                throw new IllegalArgumentException("Code points end at U+10FFFF.");
            }
            return checkScalar((int) value);
        }
        int count = stripped.codePointCount(0, stripped.length());
        throw new IllegalArgumentException(count == 0
                ? "Enter one character or a code point such as U+1F600."
                : "This is a sequence of " + count + " code points. Enter one, or one with a variation selector.");
    }

    /** Accepts a decimal glyph ID that exists in the font. */
    static int parseGlyphId(String text, int numGlyphs) {
        String stripped = text.strip();
        if (stripped.matches("[0-9]{1,9}")) {
            int glyphId = Integer.parseInt(stripped);
            if (glyphId < numGlyphs) {
                return glyphId;
            }
        }
        throw new IllegalArgumentException("Enter a glyph ID from 0 to " + (numGlyphs - 1) + ".");
    }

    static String format(int codePoint) {
        return String.format("U+%04X", codePoint);
    }

    /** Formats a character together with its variation selector. */
    static String format(int codePoint, Optional<Variation> variation) {
        return format(codePoint) + variation.map(value -> " " + format(value.selector())).orElse("");
    }

    /** Returns the character with its variation selector, or only the code points if it cannot be shown. */
    static String describe(int codePoint, Optional<Variation> variation) {
        return isPrintable(codePoint)
                ? toString(codePoint, variation) + " " + format(codePoint, variation)
                : format(codePoint, variation);
    }

    /** Returns the characters of a glyph in a line, which are several for a ligature. */
    static String describe(TextLine.LineGlyph glyph) {
        return describe(glyph.characters());
    }

    /** Joins the first characters of a glyph. */
    static String describe(List<ResolvedGlyph> characters) {
        String text = characters.stream().limit(MAX_CHARACTERS)
                .map(character -> describe(character.codePoint(), character.variation()))
                .collect(Collectors.joining(" + "));
        return characters.size() > MAX_CHARACTERS
                ? text + " + " + (characters.size() - MAX_CHARACTERS) + " more" : text;
    }

    static String toString(int codePoint, Optional<Variation> variation) {
        return Character.toString(codePoint)
                + variation.map(value -> Character.toString(value.selector())).orElse("");
    }

    /** Explains what the font of the glyph makes of a variation selector. */
    static String explain(Variation variation) {
        String support = switch (variation.support()) {
            case DEFAULT -> "The font lists this sequence with the usual glyph.";
            case ALTERNATE -> "The font lists this sequence with its own glyph.";
            case UNSUPPORTED -> "The font does not list this sequence, so this is the glyph without the selector.";
        };
        return variation.isText() ? support + " Text presentation does not use color layers." : support;
    }

    /** Returns the character and its code point, or only the latter if the character cannot be shown. */
    static String describe(int codePoint) {
        return isPrintable(codePoint)
                ? Character.toString(codePoint) + " " + format(codePoint)
                : format(codePoint);
    }

    /** Returns the character, or its code point if it cannot be shown. */
    static String name(int codePoint) {
        return isPrintable(codePoint) ? Character.toString(codePoint) : format(codePoint);
    }

    /** Tells whether the character is visible on its own. */
    static boolean isPrintable(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.UNASSIGNED, Character.PRIVATE_USE, Character.SURROGATE,
                 Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false;
            default -> true;
        };
    }

    private static boolean isSingleCodePoint(String text) {
        return !text.isEmpty() && text.codePointCount(0, text.length()) == 1;
    }

    private static int checkScalar(int codePoint) {
        if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
            throw new IllegalArgumentException(format(codePoint) + " is a surrogate, not a character.");
        }
        return codePoint;
    }
}
