package com.zergatul.font.ttf;

/**
 * Colors chosen in the viewer.
 *
 * @param usesLayers      whether glyphs with color layers are drawn from them, instead of from their own outline
 * @param foreground      color of everything else as {@code 0xAARRGGBB}. The viewer only offers opaque ones.
 * @param palette         palette of the opened font. Fonts without such a palette use their default.
 * @param fallbackPalette palette of the fallback font
 */
record Coloring(boolean usesLayers, int foreground, int palette, int fallbackPalette) {

    static final Coloring MONOCHROME = new Coloring(false, Theme.INK.getRGB(), 0, 0);

    /** Returns the colors for showing a glyph of the fallback font on its own. */
    Coloring forFallback() {
        return new Coloring(usesLayers, foreground, fallbackPalette, fallbackPalette);
    }

    /** Selects the palettes for a font and any others that are used together with it. */
    GlyphColors colors(FontFace primary) {
        return new GlyphColors(foreground, face -> {
            int index = face == primary ? palette : fallbackPalette;
            // The selection can still belong to a font that has just been replaced.
            return index < face.palettes().map(CpalTable::paletteCount).orElse(0) ? index : 0;
        });
    }
}
