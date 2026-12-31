package com.zergatul.font.ttf;

/**
 * Widths of the digits, see {@link TextOptions#withFigureSpacing}. The font decides which glyphs change. If it does not
 * have the feature, its digits can already be like this, or there is no such design.
 */
public enum FigureSpacing {

    /** The digits that the font has by default, which can be either. */
    DEFAULT,

    /** Digits with individual widths ({@code pnum}). */
    PROPORTIONAL,

    /** Digits that are meant to have the same width ({@code tnum}), for columns and changing numbers. */
    TABULAR
}
