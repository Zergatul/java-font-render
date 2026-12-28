package com.zergatul.font.ttf;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Position in the design space of a variable font that has a name, such as "Bold Condensed".
 *
 * @param nameId           ID of the subfamily name in the {@code name} table
 * @param name             preferred subfamily name, or empty if the font has none, or if the ID is not valid for this
 * @param postScriptNameId ID of the PostScript name in the {@code name} table, or empty if the font does not
 *                         specify one
 * @param postScriptName   preferred PostScript name as stored, or empty for the same reasons as {@code name}
 * @param values           values for all axes in their order. They are on the user scale and as stored in the font, so
 *                         they can be out of range.
 */
record NamedInstance(
        int nameId, Optional<String> name, OptionalInt postScriptNameId, Optional<String> postScriptName,
        List<Double> values) {

    NamedInstance {
        values = List.copyOf(values);
    }
}
