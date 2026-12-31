package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Features that are applied to a line, separately for each of its runs. They substitute glyphs with the {@code GSUB}
 * table, and then position the result with the features of the same tags in {@code GPOS}, see {@link GposPositioning}.
 * A font can have either of them without the other. The positions are independent of {@link Kerning}.
 *
 * <p>Enabling any feature also enables required ligatures ({@code rlig}) and the feature required by the
 * selected script and language. With all choices off, layout skips all of this, see {@link #NONE}.
 *
 * <p>Only a part of the lookup types is supported, see also {@link GsubSubstitution}. A feature that the font does not
 * have, or only with other types, does not affect the rest. A font without anything usable is laid out as with
 * {@link #NONE}.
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
 * @param requiredOnly           whether everything that comes with any feature still applies if all choices above are
 *                               off, which is the difference to {@link #NONE}. It is always false with any of them.
 */
record Substitutions(
        boolean standardLigatures, boolean discretionaryLigatures, FigureSpacing figureSpacing,
        FigureStyle figureStyle, boolean lowercaseSmallCaps, boolean uppercaseSmallCaps, boolean requiredOnly) {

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

    /** Every character has the glyph from the character map, and only kerning can move it. */
    static final Substitutions NONE = new Substitutions(false, false, FigureSpacing.DEFAULT, FigureStyle.DEFAULT);

    /** Standard ligatures ({@code liga}) and required substitutions. */
    static final Substitutions STANDARD = NONE.withStandardLigatures(true);

    Substitutions {
        Objects.requireNonNull(figureSpacing, "figureSpacing");
        Objects.requireNonNull(figureStyle, "figureStyle");
        // Equal selections have to be equal, since they share their lookups.
        requiredOnly &= !standardLigatures && !discretionaryLigatures && figureSpacing == FigureSpacing.DEFAULT
                && figureStyle == FigureStyle.DEFAULT && !lowercaseSmallCaps && !uppercaseSmallCaps;
    }

    Substitutions(
            boolean standardLigatures, boolean discretionaryLigatures, FigureSpacing figureSpacing,
            FigureStyle figureStyle, boolean lowercaseSmallCaps, boolean uppercaseSmallCaps) {
        this(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle, lowercaseSmallCaps,
                uppercaseSmallCaps, false);
    }

    /** Creates choices without small capitals. */
    Substitutions(
            boolean standardLigatures, boolean discretionaryLigatures, FigureSpacing figureSpacing,
            FigureStyle figureStyle) {
        this(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle, false, false);
    }

    Substitutions withStandardLigatures(boolean standardLigatures) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    Substitutions withDiscretionaryLigatures(boolean discretionaryLigatures) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    Substitutions with(FigureSpacing figureSpacing) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    Substitutions with(FigureStyle figureStyle) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    Substitutions withLowercaseSmallCaps(boolean lowercaseSmallCaps) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    Substitutions withUppercaseSmallCaps(boolean uppercaseSmallCaps) {
        return new Substitutions(standardLigatures, discretionaryLigatures, figureSpacing, figureStyle,
                lowercaseSmallCaps, uppercaseSmallCaps, requiredOnly);
    }

    /**
     * Returns the same choices without standard and discretionary ligatures. Unlike turning them off one by one, this
     * never turns off what the font requires, so it differs from {@link #NONE} unless this is already the same.
     */
    Substitutions withoutOptionalLigatures() {
        return new Substitutions(false, false, figureSpacing, figureStyle, lowercaseSmallCaps, uppercaseSmallCaps,
                !equals(NONE));
    }

    /** Tells whether {@link #withoutOptionalLigatures} would turn off anything. */
    boolean hasOptionalLigatures() {
        return standardLigatures || discretionaryLigatures;
    }

    /**
     * Adds the selected features and required ligatures to the lookups required by this table. Returns the
     * indexes by tag so the caller can report which selected features were supported and which took effect.
     */
    Map<String, BitSet> addLookups(LayoutTable.LanguageSystem system, BitSet indexes) throws FontFormatException {
        Map<String, BitSet> byTag = new LinkedHashMap<>();
        if (!equals(NONE)) {
            indexes.or(system.lookupIndexes("rlig"));
            for (String feature : features()) {
                BitSet featureIndexes = system.lookupIndexes(feature);
                byTag.put(feature, featureIndexes);
                indexes.or(featureIndexes);
            }
        }
        return byTag;
    }

    /**
     * Returns the tags of the selected features, without those that are always on. It is empty for {@link #NONE}, and
     * if only those are left, see {@link #requiredOnly}.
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
