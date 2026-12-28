package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Glyph substitutions of the {@code GSUB} table that are applied to a line, separately for each of its runs.
 *
 * <p>Enabling any feature also enables required ligatures ({@code rlig}) and the feature required by the
 * selected script and language. With all choices off, layout skips the table entirely, see {@link #NONE}.
 *
 * <p>Only a part of the lookup types is supported, see {@link GsubSubstitution}. A feature that the font does not have,
 * or only with other types, does not affect the rest. A font without anything usable is laid out as with {@link #NONE}.
 *
 * @param standardLigatures      whether to apply {@code liga}, such as a single glyph for "fi". It can depend on the
 *                               glyphs around it, and also replace a letter instead of combining it.
 * @param discretionaryLigatures whether to apply {@code dlig}, which has rather decorative ligatures, such as "st"
 * @param figureSpacing          widths of the digits
 * @param figureStyle            heights of the digits
 * @param lowercaseSmallCaps     whether to apply {@code smcp}, which replaces lowercase letters by small capitals. One
 *                               letter can become several glyphs, such as two for "ß".
 * @param uppercaseSmallCaps     whether to apply {@code c2sc}, which replaces capital letters by small capitals. With
 *                               both, all letters look the same. Neither changes the text, and small capitals are never
 *                               made up from other glyphs if the font has none.
 */
record Substitutions(
        boolean standardLigatures, boolean discretionaryLigatures, FigureSpacing figureSpacing,
        FigureStyle figureStyle, boolean lowercaseSmallCaps, boolean uppercaseSmallCaps) {

    /**
     * Widths of the digits. The font decides which glyphs change. If it does not have the feature, its digits can
     * already be like this, or there is no such design.
     */
    enum FigureSpacing {

        /** The glyphs from the character map, which can be either. */
        DEFAULT,
        /** Digits with individual widths ({@code pnum}). */
        PROPORTIONAL,
        /** Digits that are meant to have the same width ({@code tnum}). */
        TABULAR
    }

    /** Heights of the digits, see {@link FigureSpacing} for fonts without the feature. */
    enum FigureStyle {

        /** The glyphs from the character map, which can be either. */
        DEFAULT,
        /** Digits that are about as tall as capital letters ({@code lnum}). */
        LINING,
        /** Digits of different heights, some of which descend below the baseline ({@code onum}). */
        OLD_STYLE
    }

    /** Every character has the glyph from the character map. */
    static final Substitutions NONE = new Substitutions(false, false, FigureSpacing.DEFAULT, FigureStyle.DEFAULT);

    /** Standard ligatures ({@code liga}) and required substitutions. */
    static final Substitutions STANDARD = NONE.withStandardLigatures(true);

    Substitutions {
        Objects.requireNonNull(figureSpacing, "figureSpacing");
        Objects.requireNonNull(figureStyle, "figureStyle");
    }

    /** Creates choices without small capitals. */
    Substitutions(
            boolean standardLigatures, boolean discretionaryLigatures, FigureSpacing figureSpacing,
            FigureStyle figureStyle) {
        this(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle, false, false);
    }

    Substitutions withStandardLigatures(boolean standardLigatures) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    Substitutions withDiscretionaryLigatures(boolean discretionaryLigatures) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    Substitutions with(FigureSpacing figureSpacing) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    Substitutions with(FigureStyle figureStyle) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    Substitutions withLowercaseSmallCaps(boolean lowercaseSmallCaps) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    Substitutions withUppercaseSmallCaps(boolean uppercaseSmallCaps) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps);
    }

    /**
     * Returns the tags of the selected features, without those that are always on. It is only empty for {@link #NONE}.
     * The font determines the lookup order independently of the order of these tags.
     */
    List<String> features() {
        List<String> features = new ArrayList<>();
        if (standardLigatures) {
            features.add("liga");
        }
        if (discretionaryLigatures) {
            features.add("dlig");
        }
        switch (figureSpacing) {
            case DEFAULT -> {}
            case PROPORTIONAL -> features.add("pnum");
            case TABULAR -> features.add("tnum");
        }
        switch (figureStyle) {
            case DEFAULT -> {}
            case LINING -> features.add("lnum");
            case OLD_STYLE -> features.add("onum");
        }
        if (lowercaseSmallCaps) {
            features.add("smcp");
        }
        if (uppercaseSmallCaps) {
            features.add("c2sc");
        }
        return List.copyOf(features);
    }
}
