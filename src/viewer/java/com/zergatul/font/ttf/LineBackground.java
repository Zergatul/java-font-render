package com.zergatul.font.ttf;

import java.awt.Color;

/** Rectangle behind a line of text. The colors differ, so that it is clear which one is shown. */
enum LineBackground {

    OFF("Off", null, "No background"),
    LOGICAL("Logical", new Color(0xD3E5FF), "Fill the logical bounds. Overhanging ink sticks out."),
    UNION("Logical + ink", new Color(0xFFE3B8), "Fill the union of the logical and ink bounds, which covers all ink");

    final String label;
    final Color color; // null if there is no background
    final String description;

    LineBackground(String label, Color color, String description) {
        this.label = label;
        this.color = color;
        this.description = description;
    }
}
