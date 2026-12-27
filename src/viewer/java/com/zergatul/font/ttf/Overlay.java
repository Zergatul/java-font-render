package com.zergatul.font.ttf;

import java.awt.Color;

/**
 * Optional layers of the canvas, in the order of the controls.
 */
enum Overlay {

    PIXEL_GRID("Pixel grid", new Color(0x8793A3), true, "Shown when pixels are large enough"),
    SAMPLES("Sample locations", new Color(0x586474), false,
            "N×N points tested in every pixel. Shown when they are far enough apart."),
    OUTLINE("Bézier outline", new Color(0x1D66D6), true, "Unhinted contours at the resolved position"),
    POINTS("On-curve and off-curve points", new Color(0x1D66D6), true,
            "Points stored in the font. Off-curve points are hollow."),
    IMPLIED_POINTS("Implied points", new Color(0x0B7F73), true,
            "On-curve points halfway between two consecutive off-curve points"),
    POINT_INDICES("Point indices", new Color(0x1C2430), false, "Point numbers in the combined outline"),
    BASELINE("Baseline and origin", new Color(0xC22F63), true, "Resolved origin of the glyph"),
    ADVANCE("Advance", new Color(0x2B7A35), true, "Origin of the next glyph before any positioning"),
    COMPUTED_BOUNDS("Computed bounds", new Color(0x7A3FD1), false, "Smallest box around the curves"),
    DECLARED_BOUNDS("Declared bounds", new Color(0xA35A00), false, "Box stored in the glyph header");

    /** Off-curve points need to be easy to tell apart from the ones on the curve. */
    static final Color OFF_CURVE = new Color(0xC2410C);

    final String label;
    final Color color;
    final boolean initiallyVisible;
    final String description;

    Overlay(String label, Color color, boolean initiallyVisible, String description) {
        this.label = label;
        this.color = color;
        this.initiallyVisible = initiallyVisible;
        this.description = description;
    }
}
