package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Everything that selects the features of a line. It applies to all fonts of the line, whether they have the features
 * or not. Equal settings share their lookups in a {@link LayoutPlanCache}.
 *
 * @param script   OpenType tag of the script, such as {@code "latn"}, see {@link LayoutTable#languageSystem}
 * @param language OpenType language system tag padded with spaces, such as {@code "DEU "}, or
 *                 {@link LayoutTable#DEFAULT_LANGUAGE}
 * @param letterSpacing distance in pixels to add between characters, or to remove if it is negative, see
 *                 {@link LetterSpacing}. Anything but 0 also turns off optional ligatures, see
 *                 {@link #appliedSubstitutions()}.
 * @param excludesDigits whether the kerning leaves out all pairs with a decimal digit, see
 *                 {@link KerningMode#EXCEPT_DIGITS}. This does not affect which lookups there are.
 */
record LayoutSettings(
        Kerning kerning, Substitutions substitutions, MarkPositioning marks, String script, String language,
        double letterSpacing, boolean excludesDigits) {

    /** @throws IllegalArgumentException if a tag is not valid, or if the spacing is not a finite number */
    LayoutSettings {
        Objects.requireNonNull(kerning, "kerning");
        Objects.requireNonNull(substitutions, "substitutions");
        Objects.requireNonNull(marks, "marks");
        LayoutTable.parseTag(script); // also if they are not needed
        LayoutTable.parseTag(language);
        if (!Double.isFinite(letterSpacing)) {
            throw new IllegalArgumentException("Letter spacing must be finite: " + letterSpacing);
        }
        letterSpacing += 0.0; // turns -0.0 into 0.0
    }

    /** Selects the features with the kerning of all characters. */
    LayoutSettings(
            Kerning kerning, Substitutions substitutions, MarkPositioning marks, String script, String language,
            double letterSpacing) {
        this(kerning, substitutions, marks, script, language, letterSpacing, false);
    }

    /** Selects the features without any letter spacing. */
    LayoutSettings(
            Kerning kerning, Substitutions substitutions, MarkPositioning marks, String script, String language) {
        this(kerning, substitutions, marks, script, language, 0);
    }

    /** Selects the features for the Latin script and its default language. */
    LayoutSettings(Kerning kerning, Substitutions substitutions, MarkPositioning marks) {
        this(kerning, substitutions, marks, TextLine.DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE);
    }

    LayoutSettings with(KerningMode mode) {
        return new LayoutSettings(mode == KerningMode.NONE ? Kerning.NONE : Kerning.AUTO, substitutions, marks, script,
                language, letterSpacing, mode == KerningMode.EXCEPT_DIGITS);
    }

    LayoutSettings with(Substitutions substitutions) {
        return new LayoutSettings(
                kerning, substitutions, marks, script, language, letterSpacing, excludesDigits);
    }

    LayoutSettings withScript(String script, String language) {
        return new LayoutSettings(
                kerning, substitutions, marks, script, language, letterSpacing, excludesDigits);
    }

    LayoutSettings withLetterSpacing(double letterSpacing) {
        return new LayoutSettings(
                kerning, substitutions, marks, script, language, letterSpacing, excludesDigits);
    }

    /**
     * Returns the substitutions that a line uses. With any letter spacing, these are the requested ones without
     * standard and discretionary ligatures, whose characters could not be spaced. Required ligatures and all other
     * features stay.
     */
    Substitutions appliedSubstitutions() {
        return letterSpacing == 0 ? substitutions : substitutions.withoutOptionalLigatures();
    }

    /**
     * Returns the settings that select the same lookups without letter spacing and for all characters, so that all
     * distances share them, whether digits are kerned or not.
     */
    LayoutSettings forLookups() {
        return letterSpacing == 0 && !excludesDigits ? this
                : new LayoutSettings(kerning, appliedSubstitutions(), marks, script, language);
    }
}
