package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Place of a glyph in a run whose font is hinted, see {@link TextLine#hinted}. All distances are whole pixels and
 * relative to the start of the run, without any {@link LetterSpacing}, which can have a fraction. The glyph itself
 * still has the values from the font in font units.
 *
 * @param x            pen position
 * @param advanceWidth advance width after hinting, or the rounded one of the font if the glyph could not be hinted
 * @param kerning      rounded {@link TextLine.LineGlyph#kerning()}
 * @param positioning  rounded advance of {@link TextLine.LineGlyph#positioning()}
 * @param originX      glyph origin, which includes the rounded placement or the distance to the glyph that a mark is
 *                     attached to
 * @param originY      distance from the baseline to the glyph origin, positive up
 * @param hinted       outline to draw, or empty to draw the one of the font at the same place
 * @param problem      reason why the glyph could not be hinted, present if and only if there is no hinted outline
 */
record GridFit(
        long x, long advanceWidth, long kerning, long positioning, long originX, long originY,
        Optional<HintedGlyph> hinted, Optional<String> problem) {}
