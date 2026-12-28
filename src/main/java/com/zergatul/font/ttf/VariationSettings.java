package com.zergatul.font.ttf;

import java.util.HashMap;
import java.util.Map;

/**
 * Values that an application selects for the axes of variable fonts, on their user scales. They do not belong to a
 * specific font. Axes without a value use their default, and values for axes that a font does not have are ignored. See
 * {@link FontVariations#normalize(VariationSettings)}.
 *
 * <p>As the specification requires, values are rounded to 16.16 fixed-point numbers. The range of an axis is only
 * applied later, so {@link #values()} returns the same for all fonts.
 *
 * @param values value for each tag, which is case-sensitive
 */
record VariationSettings(Map<String, Double> values) {

    /** Uses the default of every axis. */
    static final VariationSettings DEFAULT = new VariationSettings(Map.of());

    /** @throws IllegalArgumentException if a tag is not valid, or if a value is not finite */
    VariationSettings {
        Map<String, Double> rounded = new HashMap<>();
        values.forEach((tag, value) -> {
            LayoutTable.parseTag(tag);
            rounded.put(tag, Fixed.toDouble(Fixed.of(value)));
        });
        values = Map.copyOf(rounded);
    }

    /**
     * Returns the same settings with another value for the axes with a tag, which can be their first one.
     *
     * @throws IllegalArgumentException if the tag is not valid, or if the value is not finite
     */
    VariationSettings with(String tag, double value) {
        Map<String, Double> changed = new HashMap<>(values);
        changed.put(tag, value);
        return new VariationSettings(changed);
    }
}
