package com.zergatul.font.ttf;

/**
 * How the characters of a line are divided among the primary font and its fallback, see {@link FontFallback#with}. The
 * strategy does not matter if the primary font has everything.
 */
enum FallbackStrategy {

    /**
     * Every character uses the first font that has it, together with its variation selector but without regard to other
     * characters. A combining mark can come from another font than its base character, and is not attached to it then.
     */
    CHARACTER,

    /**
     * A base character and the combining marks after it use the first font that covers all of them. If there is none,
     * they are resolved like with {@link #CHARACTER}, and so are all other characters.
     *
     * <ul>
     * <li>Marks are the characters of the Unicode categories Mn, Mc and Me, apart from variation selectors. Any other
     *     character can be a base, except for format characters (Cf) and unpaired surrogates. These end a sequence.
     *     Marks without a base are resolved separately.
     * <li>A font covers a sequence if it maps every character to a glyph other than 0. If a character has a variation
     *     selector, the font also has to support this variation, unless none of the fonts for this character does. A
     *     mark therefore never replaces a supported variation by the usual glyph.
     * <li>The primary font comes first, then the candidates for the base character, and then those for each mark in the
     *     order of the text. Unusable candidates are skipped. Characters that the primary font has count as well,
     *     because their candidates can include a font for the whole sequence.
     * </ul>
     *
     * <p>Only the character mapping matters. Whether the font has anchors for the marks is not checked. Sequences are
     * neither normalized nor extended to grapheme clusters, so zero-width joiners, skin tones and flags are not taken
     * into account.
     */
    COMBINING_SEQUENCE
}
