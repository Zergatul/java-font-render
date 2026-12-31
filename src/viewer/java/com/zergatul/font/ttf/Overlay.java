package com.zergatul.font.ttf;

import java.awt.Color;
import java.util.Set;

/**
 * Optional layers of the canvas, in the order of the controls.
 */
enum Overlay {

    PIXEL_GRID("Pixel grid", new Color(0x8793A3), true, "Shown when pixels are large enough",
            ViewMode.GLYPH, ViewMode.TEXT),
    SAMPLES("Sample locations", new Color(0x586474), false,
            "N×N points tested in every pixel. Shown when they are far enough apart.",
            ViewMode.GLYPH, ViewMode.TEXT),

    OUTLINE("Bézier outline", new Color(0x1D66D6), true,
            "Unhinted contours at the resolved position. For a glyph in color, those of all layers.",
            ViewMode.GLYPH),
    POINTS("On-curve and off-curve points", new Color(0x1D66D6), true,
            "Outline points at the selected axis values. Off-curve points are hollow. Lines connect cubic control"
                    + " points to their curve endpoints. Hidden when drawing color layers.",
            ViewMode.GLYPH),
    IMPLIED_POINTS("Implied points", new Color(0x0B7F73), true,
            "On-curve points halfway between two consecutive off-curve points. CFF and CFF2 outlines have none.",
            ViewMode.GLYPH),
    POINT_INDICES("Point indices", new Color(0x1C2430), false,
            "Point numbers in the combined outline, or in the order of drawing for CFF and CFF2", ViewMode.GLYPH),
    BASELINE("Baseline and origin", new Color(0xC22F63), true, "Resolved origin of the glyph", ViewMode.GLYPH),
    ADVANCE("Advance", new Color(0x2B7A35), true,
            "Origin of the next glyph before any positioning. It is called default advance if the font cannot adjust it"
                    + " to the selected axes.", ViewMode.GLYPH),
    COMPUTED_BOUNDS("Computed bounds", new Color(0x7A3FD1), false,
            "Smallest box around the curves, or around all layers in color",
            ViewMode.GLYPH),
    DECLARED_BOUNDS("Declared bounds", new Color(0xA35A00), false,
            "Box stored in the TrueType glyph header for the default outline. Hidden when varying the outline"
                    + " or drawing color layers.",
            ViewMode.GLYPH),

    LINE_BASELINE("Baseline", new Color(0xC22F63), true, "Resolved baseline where the glyphs are drawn",
            ViewMode.TEXT),
    LINE_EXTENTS("Ascender and descender", new Color(0x0B7F73), true,
            "Measured from the requested baseline, before any positioning", ViewMode.TEXT),
    LINE_ADVANCES("Glyph advances", new Color(0x2B7A35), true,
            "Pen positions before snapping, with the distances between them in pixels below the line. Orange"
                    + " numbers include kerning, and bars show how much it is. Blue is for the selected features,"
                    + " and violet for the letter spacing.",
            ViewMode.TEXT),
    KERNING_PAIR("Selected kerning pair", new Color(0xE0561B), true,
            "Dashed outlines show where the glyphs would be without this pair, and arrows how it moves them."
                    + " Needs kerning and a selected glyph or pair.", ViewMode.TEXT),
    LINE_ORIGINS("Ideal and snapped origins", new Color(0xC22F63), false,
            "Rings are ideal glyph origins. Dots are the resolved ones where the glyphs are drawn.", ViewMode.TEXT),
    MARK_ATTACHMENTS("Mark attachments", new Color(0xA21CAF), true,
            "Hollow diamonds are anchors of base glyphs, and filled ones those of their marks, where the glyphs are"
                    + " drawn. Triangles with a number are for the component of a ligature, such as 1/2 for the first"
                    + " of two. Squares show the same between two marks, and thin lines the chain through them. For"
                    + " the selected glyph, lines connect them to the origins. Needs marks to be attached.",
            ViewMode.TEXT),
    LOGICAL_BOUNDS("Logical bounds", new Color(0x1D66D6), true,
            "From the start of the line to the end of its advance width, and from the ascender to the descender",
            ViewMode.TEXT),
    INK_BOUNDS("Ink bounds", new Color(0xB45309), true, "Smallest box around the outlines where they are drawn",
            ViewMode.TEXT),
    LINE_OUTLINES("Glyph outlines", new Color(0x7A3FD1), false,
            "Contours at the resolved positions, hinted if the glyphs are. The selected glyph always shows its own.",
            ViewMode.TEXT),
    MISSING_GLYPHS("Missing characters", new Color(0xC98A00), true,
            "Characters that are in no font and appear as .notdef", ViewMode.TEXT),
    FALLBACK_GLYPHS("Fallback glyphs", new Color(0x0E8FB3), true,
            "Characters that are not in the primary font and come from the fallback font", ViewMode.TEXT);

    /** Off-curve points need to be easy to tell apart from the ones on the curve. */
    static final Color OFF_CURVE = new Color(0xC2410C);

    final String label;
    final Color color;
    final boolean initiallyVisible;
    final String description;
    final Set<ViewMode> modes;

    Overlay(String label, Color color, boolean initiallyVisible, String description, ViewMode... modes) {
        this.label = label;
        this.color = color;
        this.initiallyVisible = initiallyVisible;
        this.description = description;
        this.modes = Set.of(modes);
    }
}
