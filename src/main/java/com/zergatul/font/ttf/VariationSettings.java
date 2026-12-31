package com.zergatul.font.ttf;

import java.util.HashMap;
import java.util.Map;

/**
 * Values that an application selects for the axes of variable fonts, such as a weight of 600. Pass them to
 * {@link FontFace#instance(VariationSettings)}. Settings are immutable, so use the result of {@link #with}:
 *
 * {@snippet :
 * VariationSettings settings = VariationSettings.DEFAULT.with("wght", 600).with("wdth", 87.5);
 * }
 *
 * <p>They do not belong to a specific font. Axes without a value use their default, and values for axes that a font
 * does not have are ignored. Each font limits them to its own range, so {@link #values()} is the same for all of them.
 *
 * <p>Values are on the user scale of the axis, see {@link VariationAxis}. As the specification requires, they are
 * rounded to multiples of 1/65536, and limited to what such a number with 32 bits can represent.
 *
 * @param values value for each tag, which is case-sensitive. The map is unmodifiable.
 */
public record VariationSettings(Map<String, Double> values) {

    /** Uses the default of every axis. */
    public static final VariationSettings DEFAULT = new VariationSettings(Map.of());

    /**
     * Creates settings from a copy of a map.
     *
     * @throws IllegalArgumentException if a tag does not have four printable ASCII characters, or if a value is not
     *                                  finite
     */
    public VariationSettings {
        Map<String, Double> rounded = new HashMap<>();
        values.forEach((tag, value) -> {
            LayoutTable.parseTag(tag);
            rounded.put(tag, Fixed.toDouble(Fixed.of(value)));
        });
        values = Map.copyOf(rounded);
    }

    /**
     * Selects a value for an axis, which replaces any earlier one. If a font has several axes with the same tag, the
     * value applies to all of them.
     *
     * @param tag   four characters, such as {@code "wght"} for the weight or {@code "wdth"} for the width
     * @param value value on the user scale of the axis
     * @return the settings with this value. The others stay the same.
     * @throws IllegalArgumentException if the tag does not have four printable ASCII characters, or if the value is not
     *                                  finite
     */
    public VariationSettings with(String tag, double value) {
        Map<String, Double> changed = new HashMap<>(values);
        changed.put(tag, value);
        return new VariationSettings(changed);
    }
}
