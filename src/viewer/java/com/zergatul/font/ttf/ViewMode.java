package com.zergatul.font.ttf;

/** What the canvas shows. Rendering parameters are shared by both modes. */
enum ViewMode {

    GLYPH("Single glyph", "Inspect one glyph of the font (Ctrl+G)"),
    TEXT("Text line", "Type a line of text and inspect its layout (Ctrl+T)");

    final String label;
    final String description;

    ViewMode(String label, String description) {
        this.label = label;
        this.description = description;
    }
}
