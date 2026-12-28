package com.zergatul.font.ttf;

/**
 * The data that charstrings depend on besides the global subroutines. A CID-keyed font has several of these, and any
 * other font has one for all glyphs.
 *
 * @param fontMatrix    complete transformation to text space. The font can define it independently of {@code head}.
 * @param defaultWidthX advance width of glyphs whose charstring has none
 * @param nominalWidthX value to which the width in a charstring is added
 * @param initialRandomSeed starting seed for the Type 2 random operator
 */
record CffFontDict(CffMatrix fontMatrix, double defaultWidthX, double nominalWidthX, double initialRandomSeed,
                   CffSubrs localSubrs) {}
