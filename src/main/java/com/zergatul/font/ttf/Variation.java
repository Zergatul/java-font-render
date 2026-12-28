package com.zergatul.font.ttf;

/**
 * Variation selector that follows a character in the text, and what the font of the glyph makes of it.
 *
 * @param selector code point for which {@link #isSelector} is true
 */
record Variation(int selector, Support support) {

    /** How a font handles a sequence of a character and a variation selector. */
    enum Support {
        /** The font lists the sequence, and the usual glyph of the character is the right one for it. */
        DEFAULT,
        /** The font lists the sequence with a glyph of its own, which can be any glyph. */
        ALTERNATE,
        /** The font does not list the sequence. The character is shown as if there were no selector. */
        UNSUPPORTED
    }

    /** Selector 15, which requests text presentation. */
    static final int TEXT = 0xFE0E;

    /** Selector 16, which requests emoji presentation. */
    static final int EMOJI = 0xFE0F;

    /**
     * Tells whether a code point is one of the 256 generic variation selectors, which are U+FE00 to U+FE0F and U+E0100
     * to U+E01EF. Those for Mongolian do not count, because they need shaping.
     */
    static boolean isSelector(int codePoint) {
        return codePoint >= 0xFE00 && codePoint <= 0xFE0F || codePoint >= 0xE0100 && codePoint <= 0xE01EF;
    }

    /** Tells whether the glyph should look like text. Its color layers are not used then, even without support. */
    boolean isText() {
        return selector == TEXT;
    }
}
