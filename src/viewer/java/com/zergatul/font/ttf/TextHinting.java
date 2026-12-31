package com.zergatul.font.ttf;

/** Whether the glyphs of a line follow the TrueType instructions of their font, and how they are drawn then. */
enum TextHinting {

    OFF("Off", "Draw the outlines of the font at the selected steps"),
    SAMPLES("Antialiased", "Hint glyphs at whole pixels, and draw them with the selected samples"),
    MONOCHROME("1-bit",
            "Hint glyphs at whole pixels, and draw them with one bit per pixel and the drop-out control of the font");

    final String label;
    final String description;

    TextHinting(String label, String description) {
        this.label = label;
        this.description = description;
    }
}
