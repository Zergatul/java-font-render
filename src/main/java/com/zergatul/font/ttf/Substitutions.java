package com.zergatul.font.ttf;

/** Glyph substitutions of the {@code GSUB} table that are applied to a line, separately for each of its runs. */
enum Substitutions {

    /** Every character has the glyph from the character map. */
    NONE,

    /**
     * Substitutions that fonts expect to be always on: the required feature of the script and language, required
     * ligatures ({@code rlig}) and standard ligatures ({@code liga}). They can depend on the glyphs next to them, for
     * example to replace a letter instead of combining it. Only a part of the lookup types is supported,
     * see {@link GsubSubstitution}. A font without usable ones is laid out as with {@link #NONE}.
     */
    STANDARD
}
