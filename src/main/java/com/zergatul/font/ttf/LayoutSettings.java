package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Everything that selects the features of a line. It applies to all fonts of the line, whether they have the features
 * or not. Equal settings share their lookups in a {@link LayoutPlanCache}.
 *
 * @param script   OpenType tag of the script, such as {@code "latn"}, see {@link LayoutTable#languageSystem}
 * @param language OpenType language system tag padded with spaces, such as {@code "DEU "}, or
 *                 {@link LayoutTable#DEFAULT_LANGUAGE}
 */
record LayoutSettings(
        Kerning kerning, Substitutions substitutions, MarkPositioning marks, String script, String language) {

    /** @throws IllegalArgumentException if a tag is not valid */
    LayoutSettings {
        Objects.requireNonNull(kerning, "kerning");
        Objects.requireNonNull(substitutions, "substitutions");
        Objects.requireNonNull(marks, "marks");
        LayoutTable.parseTag(script); // also if they are not needed
        LayoutTable.parseTag(language);
    }

    /** Selects the features for the Latin script and its default language. */
    LayoutSettings(Kerning kerning, Substitutions substitutions, MarkPositioning marks) {
        this(kerning, substitutions, marks, TextLine.DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE);
    }
}
