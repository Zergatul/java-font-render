package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

/** Explains the colors of a line or glyph and lists the selected glyph's layers from bottom to top. */
record ColorText(String summary, List<Layer> layers, int remaining) {

    static final ColorText EMPTY = new ColorText("");
    static final int MAX_LISTED = 12;

    record Layer(int color, String label) {}

    private ColorText(String summary) {
        this(summary, List.of(), 0);
    }

    static ColorText describe(GlyphRender render) {
        if (render.color().isEmpty()) {
            return new ColorText("This glyph takes the foreground color.");
        }
        ColorGlyph glyph = render.color().get();
        if (!render.isColored()) {
            return new ColorText("Choose Color to see this glyph’s " + layers(glyph.layers().size()) + ".");
        }
        String note = "Points and declared bounds are available in Monochrome.\n";
        if (!render.shape().isPaintable()) {
            note += "The layer outlines are too complex to show. ";
        }
        return list(note, glyph, render.settings().coloring().colors(glyph.face()));
    }

    static ColorText describe(TextRender render, OptionalInt selected) {
        List<PlacedGlyph> glyphs = render.glyphs();
        if (glyphs.isEmpty()) {
            return EMPTY;
        }
        boolean hasSegments = !render.settings().coloring().segments().isEmpty();
        String foreground = hasSegments ? "the color of their segment" : "the foreground color";
        long count = glyphs.stream().filter(glyph -> glyph.glyph().colorGlyph().isColored()).count();
        if (count == 0) {
            return new ColorText(glyphs.size() == 1
                    ? "This glyph takes the " + (hasSegments ? "color of its segment." : "foreground color.")
                    : "All glyphs take " + foreground + ".");
        }
        String numbers = glyphs.size() == 1 ? "This glyph"
                : String.format(Locale.US, "%,d of %,d glyphs", count, glyphs.size());
        if (!render.settings().coloring().usesLayers()) {
            return new ColorText(numbers + (count == 1 ? " has" : " have") + " color layers. Choose Color to see them.");
        }
        String text = numbers + (count == 1 ? " uses" : " use") + " color layers.";
        if (selected.isEmpty()) {
            return new ColorText(text + (count == glyphs.size() ? "" : " The rest take " + foreground + "."));
        }
        PlacedGlyph placed = glyphs.get(selected.getAsInt());
        ColorGlyph glyph = placed.glyph().colorGlyph();
        return glyph.isColored()
                ? list(text + "\n", glyph, render.colorsOf(placed))
                : new ColorText(text + "\nThe selected glyph takes the "
                        + (hasSegments ? "color of its segment." : "foreground color."));
    }

    private static ColorText list(String intro, ColorGlyph glyph, GlyphColors colors) {
        List<ColorLayer> layers = glyph.layers();
        List<Layer> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(layers.size(), MAX_LISTED); i++) {
            ColorLayer layer = layers.get(i);
            int color = glyph.color(layer, colors);
            String source = layer.usesForeground() ? "foreground" : "entry " + layer.paletteIndex();
            rows.add(new Layer(color, (i + 1) + ".  " + format(color) + "  " + source + ", glyph " + layer.glyphId()));
        }
        String order = layers.size() == 1 ? "1 color layer" : layers(layers.size()) + " from bottom to top";
        if (layers.size() > MAX_LISTED) {
            long foreground = layers.stream().filter(ColorLayer::usesForeground).count();
            order += " (" + (layers.size() - foreground) + " palette, " + foreground + " foreground)";
        }
        return new ColorText(intro + order, List.copyOf(rows), layers.size() - rows.size());
    }

    static String layers(int count) {
        return String.format(Locale.US, "%,d color %s", count, count == 1 ? "layer" : "layers");
    }

    /** Formats a color, together with its alpha unless it is opaque. */
    static String format(int color) {
        String rgb = String.format("#%06X", color & 0xFFFFFF);
        int alpha = color >>> 24;
        return alpha == 255 ? rgb : rgb + " alpha " + alpha + "/255";
    }
}
