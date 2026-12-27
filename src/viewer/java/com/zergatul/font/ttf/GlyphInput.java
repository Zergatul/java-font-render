package com.zergatul.font.ttf;

/**
 * Interprets what the user types to select a glyph, and formats code points. The messages of exceptions are shown to
 * the user.
 */
final class GlyphInput {

    private GlyphInput() {}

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
        if (stripped.regionMatches(true, 0, "U+", 0, 2)) {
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
                : "This is a sequence of " + count + " code points. Enter only one.");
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

    /** Returns the character and its code point, or only the latter if the character cannot be shown. */
    static String describe(int codePoint) {
        return isPrintable(codePoint)
                ? Character.toString(codePoint) + " " + format(codePoint)
                : format(codePoint);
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
