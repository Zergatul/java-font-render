package com.zergatul.font.ttf;

import java.util.List;

/**
 * Colors chosen in the viewer.
 *
 * @param usesLayers      whether glyphs with color layers are drawn from them, instead of from their own outline
 * @param foreground      color of everything else as {@code 0xAARRGGBB}. The viewer only offers opaque ones.
 * @param palette         palette of the opened font. Fonts without such a palette use their default.
 * @param fallbackPalette palette of the fallback font
 * @param segments        colors that replace the foreground in the segments of a line, starting again after the last
 *                        one. Empty if the foreground applies to the whole line. They do not affect a single glyph.
 */
record Coloring(boolean usesLayers, int foreground, int palette, int fallbackPalette, List<Integer> segments) {

    static final Coloring MONOCHROME = new Coloring(false, Theme.INK.getRGB(), 0, 0);

    Coloring {
        segments = List.copyOf(segments);
    }

    /** Creates colors that do not depend on segments. */
    Coloring(boolean usesLayers, int foreground, int palette, int fallbackPalette) {
        this(usesLayers, foreground, palette, fallbackPalette, List.of());
    }

    Coloring withSegments(List<Integer> segments) {
        return new Coloring(usesLayers, foreground, palette, fallbackPalette, segments);
    }

    /** Returns the color of a segment for everything without a color from the font. */
    int foreground(int segmentIndex) {
        return segments.isEmpty() ? foreground : segments.get(segmentIndex % segments.size());
    }

    /** Tells whether a line only has to be drawn again after a change to other colors, and nothing else differs. */
    boolean differsOnlyInColors(Coloring other) {
        return usesLayers == other.usesLayers && segments.isEmpty() == other.segments.isEmpty();
    }

    /** Returns the colors for showing a glyph of the fallback font on its own. */
    Coloring forFallback() {
        return new Coloring(usesLayers, foreground, fallbackPalette, fallbackPalette, segments);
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
