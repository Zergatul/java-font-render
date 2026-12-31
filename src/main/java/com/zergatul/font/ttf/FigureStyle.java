package com.zergatul.font.ttf;

/**
 * Heights of the digits, see {@link TextOptions#withFigureStyle}. As for {@link FigureSpacing}, this has no effect if
 * the font does not have the feature.
 */
public enum FigureStyle {

    /** The digits that the font has by default, which can be either. */
    DEFAULT,

    /** Digits that are about as tall as capital letters ({@code lnum}). */
    LINING,

    /** Digits of different heights, some of which descend below the baseline ({@code onum}). */
    OLD_STYLE
}
