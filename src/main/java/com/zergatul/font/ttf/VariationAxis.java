package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * Axis along which the design of a variable font changes, such as its weight. {@link FontFace#axes()} lists them. Use
 * the {@link #tag()} to select a value with {@link VariationSettings#with}.
 *
 * <p>The values are on the user scale of this axis, for example 400 for a regular weight. They are ordered, but can be
 * equal, so an axis can extend in only one direction from its default, or have no extent at all.
 *
 * <p>Axes are immutable and compare by value.
 */
public final class VariationAxis {

    private final String tag;
    private final double minValue;
    private final double defaultValue;
    private final double maxValue;
    private final boolean hidden;
    private final int nameId;
    private final Optional<String> name;

    /**
     * @param nameId ID of the name in the {@code name} table
     * @param name   preferred name for display, or empty if the font has none, or if the ID is not valid for an axis
     */
    VariationAxis(
            String tag, double minValue, double defaultValue, double maxValue, boolean hidden, int nameId,
            Optional<String> name) {
        if (!(minValue <= defaultValue && defaultValue <= maxValue)) {
            throw new IllegalArgumentException("Values of the axis are not in ascending order");
        }
        this.tag = Objects.requireNonNull(tag, "tag");
        this.minValue = minValue;
        this.defaultValue = defaultValue;
        this.maxValue = maxValue;
        this.hidden = hidden;
        this.nameId = nameId;
        this.name = Objects.requireNonNull(name, "name");
    }

    /** {@return the four characters that identify the axis, such as {@code "wght"}} Several axes can have the same. */
    public String tag() {
        return tag;
    }

    /** {@return the smallest value} Smaller ones have the same effect. */
    public double minValue() {
        return minValue;
    }

    /** {@return the value that applies if none is selected} */
    public double defaultValue() {
        return defaultValue;
    }

    /** {@return the greatest value} Greater ones have the same effect. */
    public double maxValue() {
        return maxValue;
    }

    /** {@return whether the font asks not to show the axis in user interfaces} It can be used like any other. */
    public boolean hidden() {
        return hidden;
    }

    /** {@return the name for display, preferably in English, or empty if the font has no usable one} */
    public Optional<String> name() {
        return name;
    }

    int nameId() {
        return nameId;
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

    @Override
    public boolean equals(Object other) {
        return other instanceof VariationAxis that
                && tag.equals(that.tag)
                && Double.compare(minValue, that.minValue) == 0
                && Double.compare(defaultValue, that.defaultValue) == 0
                && Double.compare(maxValue, that.maxValue) == 0
                && hidden == that.hidden
                && nameId == that.nameId
                && name.equals(that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tag, minValue, defaultValue, maxValue, hidden, nameId, name);
    }

    @Override
    public String toString() {
        return "VariationAxis[tag=" + tag + ", minValue=" + minValue + ", defaultValue=" + defaultValue + ", maxValue="
                + maxValue + ", hidden=" + hidden + ", nameId=" + nameId + ", name=" + name + "]";
    }
}
