package com.zergatul.font.ttf;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Selected values for the axes of every open font. Single glyphs and lines share them, so a font has the same design
 * wherever it is shown. Fonts are independent of each other, even if they were opened from the same file.
 */
final class AxisSelection {

    private final Map<FontAxes, List<Double>> selected = new WeakHashMap<>(); // unless they are the defaults

    /** Returns a value for each axis in the order of the font, which are the defaults until others are selected. */
    List<Double> values(FontAxes axes) {
        return selected.getOrDefault(axes, axes.defaults());
    }

    /** @param values position in the design space of the font, see {@link FontAxes} */
    void select(FontAxes axes, List<Double> values) {
        if (values.equals(axes.defaults())) {
            selected.remove(axes);
        } else {
            selected.put(axes, values);
        }
    }

    /** Selects the default instance of all fonts. */
    void reset() {
        selected.clear();
    }
}
