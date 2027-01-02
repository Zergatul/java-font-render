package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Describes a face of a font file without loading it, for example to list the installed fonts. It comes from
 * {@link FontFile#inspect}, and does not keep any other data of the file.
 *
 * <p>A name is empty if the font does not have it, if it is blank or not in a supported encoding, or if the table with
 * the names is missing or malformed. Otherwise, US English names are preferred, then other English ones, then those
 * without a language, then any other language.
 *
 * @param faceIndex            index of the face for {@link FontFile#face}
 * @param fullName             the same name as {@link FontFace#fullName()}, such as "Tahoma Bold"
 * @param alternativeFullNames all different full names other than {@code fullName}, usually in other languages and in
 *                             the order of the file. An example is "Tahoma Negreta". They allow an application to
 *                             recognize a font by a name that was stored earlier. The list is immutable and never
 *                             has any blank names.
 * @param family               name that all styles of the font have in common, such as "Segoe UI". If the font does not
 *                             store it separately, this is the family with at most four styles, such as
 *                             "Segoe UI Light".
 * @param style                style within the typographic family, such as "Semibold Italic", or the one of the family
 *                             with at most four styles if the font does not store it separately
 * @param monospace            whether the font declares in its {@code post} table that all characters have the same
 *                             width. This is false if the table is missing or too short. The widths are not checked.
 */
public record FontInfo(
        int faceIndex,
        Optional<String> fullName,
        List<String> alternativeFullNames,
        Optional<String> family,
        Optional<String> style,
        boolean monospace
) {

    /** Copies the list. */
    public FontInfo {
        Objects.requireNonNull(fullName, "fullName");
        alternativeFullNames = List.copyOf(alternativeFullNames);
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(style, "style");
    }
}
