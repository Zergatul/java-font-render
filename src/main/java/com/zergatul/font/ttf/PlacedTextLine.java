package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * A line of text at a certain place on the canvas. It can be measured without rendering it. All positions and
 * measurements are in canvas pixels, with y pointing down.
 */
final class PlacedTextLine {

    /**
     * One glyph on the canvas.
     *
     * @param glyph        the same glyph in font units, with its place in the text
     * @param x            horizontal pen position, before positioning
     * @param baselineY    requested position of the baseline, the same for the whole line
     * @param advanceWidth advance width from the font without any adjustments
     * @param kerning      adjustment of the distance to the next glyph, see {@link LineGlyph#kerning()}
     * @param positioning  the same from features other than kerning, see {@link LineGlyph#positioning()}
     * @param originX      ideal position of the glyph origin, before positioning. It differs from the pen position only
     *                     by {@link LineGlyph#xPlacement()}.
     * @param originY      ideal vertical position of the glyph origin. It differs from the baseline only by
     *                     {@link LineGlyph#yPlacement()}.
     * @param position     resolved origin where the glyph is drawn
     */
    record PlacedGlyph(
            LineGlyph glyph, double x, double baselineY, double advanceWidth, double kerning, double positioning,
            double originX, double originY, GlyphPosition position) {

        /**
         * Returns the distance to the pen position of the next glyph. Adjustments can make it negative. It is 0 for a
         * {@link LineGlyph#isZeroWidthMark}.
         */
        double advance() {
            return glyph.isZeroWidthMark() ? 0 : advanceWidth + kerning + positioning;
        }
    }

    private final TextLine line;
    private final double x;
    private final double baselineY;
    private final List<PlacedGlyph> glyphs;

    private PlacedTextLine(TextLine line, double x, double baselineY, List<PlacedGlyph> glyphs) {
        this.line = line;
        this.x = x;
        this.baselineY = baselineY;
        this.glyphs = glyphs;
    }

    static PlacedTextLine create(TextLine line, double x, double baselineY, GlyphPositioning positioning) {
        GlyphPosition.checkRange(x, baselineY); // also for a line without glyphs
        List<PlacedGlyph> glyphs = new ArrayList<>(line.glyphs().size());
        for (LineGlyph glyph : line.glyphs()) {
            double scale = glyph.font().scale();
            double runX = glyph.run().x();
            double originX = x + (runX + scale * glyph.originX());
            double originY = baselineY - scale * glyph.yPlacement(); // The y-axis of the font points up.
            glyphs.add(new PlacedGlyph(
                    glyph, x + (runX + scale * glyph.x()), baselineY,
                    scale * glyph.advanceWidth(), scale * glyph.kerning(),
                    scale * glyph.positioning().xAdvance(), originX, originY, positioning.resolve(originX, originY)));
        }
        return new PlacedTextLine(line, x, baselineY, List.copyOf(glyphs));
    }

    TextLine line() {
        return line;
    }

    /** Returns the glyphs in the order of the text, including those that draw nothing. The list is unmodifiable. */
    List<PlacedGlyph> glyphs() {
        return glyphs;
    }

    /**
     * Returns the area that the line occupies in a layout, regardless of what its glyphs draw. It extends from the
     * start of the line by its advance width, and from the ascender to the descender. The line gap is not included.
     * If adjustments make the advance width negative, the area is to the left of the start.
     *
     * <p>The ascender and descender are always those of the primary font, at its default settings. The height
     * of the area therefore does not depend on the text, and taller glyphs from other fonts can extend beyond it.
     *
     * <p>The area is based on the requested position, so rounding of glyph origins does not affect it. It has zero
     * width but the usual height if the text is empty.
     */
    PixelBounds logicalBounds() {
        var metrics = line.font().lineMetrics();
        double end = x + line.advanceWidth();
        return new PixelBounds(
                Math.min(x, end), baselineY - metrics.ascender(), Math.max(x, end), baselineY - metrics.descender());
    }

    /**
     * Calculates the smallest box around the outlines of all glyphs at their resolved positions. The result is empty
     * if there is nothing to draw, as in a blank line.
     *
     * <p>These bounds describe unrounded geometry. Antialiasing spreads coverage to whole pixels, while thin shapes
     * can miss all samples. Glyphs whose own bounds have no area are ignored.
     *
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    Optional<PixelBounds> inkBounds() {
        PixelBounds ink = null;
        for (PlacedGlyph placed : glyphs) {
            ink = addInk(ink, placed, placed.glyph().outline().bounds());
        }
        return Optional.ofNullable(ink);
    }

    /**
     * Calculates the same as {@link #inkBounds()} for the line in color. Layers can extend beyond the outline of their
     * glyph, or be the only thing that it draws. Their colors do not matter, so transparent layers count as well.
     *
     * <p>This reads the layers of every different glyph once. If it succeeds, none of them is malformed.
     *
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    Optional<PixelBounds> colorInkBounds() throws FontFormatException {
        PixelBounds ink = null;
        // The same glyph can occur with and without its layers.
        record Key(FontInstance instance, int glyphId, boolean isText) {}
        Map<Key, Optional<OutlineBounds>> known = new HashMap<>();
        for (PlacedGlyph placed : glyphs) {
            LineGlyph glyph = placed.glyph();
            Key key = new Key(glyph.font().instance(), glyph.glyphId(), glyph.isText());
            Optional<OutlineBounds> bounds = known.get(key);
            if (bounds == null) {
                bounds = glyph.colorGlyph().bounds();
                known.put(key, bounds);
            }
            ink = addInk(ink, placed, bounds);
        }
        return Optional.ofNullable(ink);
    }

    /** Extends the ink of the line, which is null if there is none yet, by the shape of a glyph. */
    private static PixelBounds addInk(PixelBounds ink, PlacedGlyph placed, Optional<OutlineBounds> bounds) {
        if (bounds.isEmpty() || !bounds.get().hasArea()) {
            return ink;
        }
        PixelBounds box = placed.position().place(bounds.get(), placed.glyph().font().scale());
        return ink == null ? box : ink.union(box);
    }

    /**
     * Renders the glyphs one by one in the order of the text and passes each mask to the target together with its
     * glyph. Glyphs with an empty mask are skipped. Only one mask is created at a time.
     *
     * <p>Masks of neighboring glyphs can overlap, and it is up to the target how to combine them. If a glyph cannot
     * be rendered, the target has already received the ones before it.
     *
     * @throws IllegalArgumentException if the rasterizer rejects a glyph, for example because it is too large
     */
    void draw(Rasterizer rasterizer, BiConsumer<PlacedGlyph, PlacedMask> target) {
        for (PlacedGlyph glyph : glyphs) {
            PlacedMask placed = rasterizer.rasterizeAt(
                    glyph.glyph().outline(), glyph.glyph().font().scale(), glyph.position());
            if (placed.mask().coverage().length > 0) {
                target.accept(glyph, placed);
            }
        }
    }

    /**
     * Renders the line in color. Every glyph is drawn completely before the next one, and its layers go from bottom to
     * top. The target receives each mask together with its color, and has to put it over what is already there. Empty
     * masks are skipped. Only one mask is created at a time.
     *
     * <p>If a glyph cannot be rendered, the target has already received everything before it. Call
     * {@link #colorInkBounds()} first to find malformed layers in advance.
     *
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if the rasterizer rejects a layer, or if a selected palette does not exist
     */
    void draw(Rasterizer rasterizer, GlyphColors colors, BiConsumer<PlacedGlyph, LayerMask> target)
            throws FontFormatException {
        for (PlacedGlyph glyph : glyphs) {
            glyph.glyph().colorGlyph().draw(
                    rasterizer, glyph.glyph().font().scale(), glyph.position(), colors,
                    layer -> target.accept(glyph, layer));
        }
    }
}
