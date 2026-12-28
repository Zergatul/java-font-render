package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Axis along which the design of a variable font changes, such as its weight. The values are on the user scale of this
 * axis, for example 400 for a regular weight. They are ordered, but can be equal, so an axis can extend in only one
 * direction from its default, or have no extent at all.
 *
 * @param tag    four characters, such as {@code "wght"}. Several axes of a font can have the same one.
 * @param hidden whether the font asks not to show the axis in user interfaces. This has no effect on anything else.
 * @param nameId ID of the name in the {@code name} table
 * @param name   preferred name for display, or empty if the font has none, or if the ID is not valid for an axis
 */
record VariationAxis(
        String tag, double minValue, double defaultValue, double maxValue, boolean hidden, int nameId,
        Optional<String> name) {

    VariationAxis {
        if (!(minValue <= defaultValue && defaultValue <= maxValue)) {
            throw new IllegalArgumentException("Values of the axis are not in ascending order");
        }
    }

    /**
     * Applies the default normalization, which does not include the mapping of {@code avar}. It takes the minimum,
     * default and maximum to -1, 0 and 1, and is linear between them.
     *
     * @param value value on the user scale, which is limited to the range of the axis
     * @return a {@linkplain Fixed 16.16 number} from -1 to 1
     */
    int normalize(double value) {
        int origin = Fixed.of(defaultValue);
        int min = Fixed.of(minValue);
        int max = Fixed.of(maxValue);
        long distance = (long) Math.clamp(Fixed.of(value), min, max) - origin;
        // The distance is 0 if there is no range on its side. Otherwise, it cannot exceed the range.
        if (distance < 0) {
            return (int) -Fixed.multiplyDivide(-distance, Fixed.ONE, (long) origin - min);
        }
        return distance == 0
                ? 0 : (int) Fixed.multiplyDivide(distance, Fixed.ONE, (long) max - origin);
    }
}
