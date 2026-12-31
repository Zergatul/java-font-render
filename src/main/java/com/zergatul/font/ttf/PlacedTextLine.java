package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.IntUnaryOperator;

/**
 * A line of text at a certain place on the canvas, from {@link TextLine#place(double, double)}. It can be measured
 * without rendering it. All measurements are in canvas pixels, with y pointing down.
 *
 * <p>It is immutable, so several threads can share it, as long as they do not draw into the same image.
 */
public final class PlacedTextLine {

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
     * @param position     resolved origin where the glyph is drawn, which is always a whole pixel in a
     *                     {@linkplain TextLine#hinted hinted} run
     */
    record PlacedGlyph(
            LineGlyph glyph, double x, double baselineY, double advanceWidth, double kerning, double positioning,
            double originX, double originY, GlyphPosition position) {

        /**
         * Returns the distance to the pen position of the next glyph, including {@link #letterSpacing()}. Adjustments
         * can make it negative. Without the spacing, it is 0 for a {@link LineGlyph#isZeroWidthMark}.
         */
        double advance() {
            return (glyph.isZeroWidthMark() ? 0 : advanceWidth + kerning + positioning) + letterSpacing();
        }

        /** Returns the letter spacing between this glyph and the next one, which is 0 within a character. */
        double letterSpacing() {
            return glyph.spacing().after();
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
        double baseline = line.drawnBaseline(baselineY);
        List<PlacedGlyph> glyphs = new ArrayList<>(line.glyphs().size());
        for (LineGlyph glyph : line.glyphs()) {
            double advanceWidth = glyph.fit().isPresent()
                    ? glyph.fit().get().advanceWidth() : glyph.toPixels(glyph.advanceWidth());
            glyphs.add(new PlacedGlyph(
                    glyph, glyph.canvasPenX(x), baselineY, advanceWidth, glyph.toPixels(glyph.kerning()),
                    glyph.toPixels(glyph.positioning().xAdvance()), glyph.canvasX(x), glyph.canvasY(baselineY),
                    line.resolve(glyph, x, baseline, positioning)));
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
     * {@return the area that the line occupies in a layout, regardless of what its glyphs draw} It extends from the
     * start of the line by its advance width, and from the ascender to the descender. The line gap is not included.
     * If adjustments make the advance width negative, the area is to the left of the start.
     *
     * <p>The ascender and descender are always those of the primary font. The height of the area therefore does
     * not depend on the text, and taller glyphs from other fonts can extend beyond it.
     *
     * <p>The area is based on the requested position, so rounding of glyph origins does not affect it. It has zero
     * width but the usual height if the text is empty.
     */
    public PixelBounds logicalBounds() {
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
     * <p>Hinted glyphs count with their hinted outline. With {@link HintedMonochromeRasterizer}, pixels can be up to
     * one pixel outside, and there can be some even if the outline has no area. {@link #colorInkBounds} includes them.
     *
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    Optional<PixelBounds> inkBounds() {
        PixelBounds ink = null;
        for (PlacedGlyph placed : glyphs) {
            ink = addInk(ink, placed, placed.glyph().outlineBounds(), placed.glyph().outlineScale());
        }
        return Optional.ofNullable(ink);
    }

    /**
     * Calculates the smallest box around everything that the glyphs draw, whether they have colors of their own or not.
     * The result is empty if there is nothing to draw, as in a blank line.
     *
     * <p>These bounds describe unrounded geometry. Antialiasing extends it to whole pixels. The colors do not matter,
     * so transparent layers of color glyphs count as well.
     *
     * <p>Glyphs with {@link Hinting#MONOCHROME} count with whole pixels instead, which include all that are filled
     * outside of their outline. The box can be up to a pixel larger on some sides, because nothing is drawn to find out.
     *
     * <p>If this succeeds, none of the color glyphs is malformed.
     *
     * @return the ink bounds, or empty for a line without ink
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    public Optional<PixelBounds> colorInkBounds() throws FontFormatException {
        // Layers can extend beyond the outline of their glyph, or be the only thing that it draws. The layers of every
        // different glyph are read once.
        PixelBounds ink = null;
        Rasterizer rasterizer = line.rendering().rasterizer();
        Map<ColorGlyph, Optional<OutlineBounds>> known = new IdentityHashMap<>();
        for (PlacedGlyph placed : glyphs) {
            ColorGlyph glyph = line.colorGlyph(placed.glyph());
            Optional<OutlineBounds> bounds = known.get(glyph);
            if (bounds == null) {
                bounds = glyph.isColored() ? glyph.bounds() : placed.glyph().drawnBounds(rasterizer);
                known.put(glyph, bounds);
            }
            ink = addInk(ink, placed, bounds,
                    glyph.isColored() ? placed.glyph().font().scale() : placed.glyph().outlineScale());
        }
        return Optional.ofNullable(ink);
    }

    /**
     * Calculates the smallest box around both the {@linkplain #logicalBounds() area for layout} and
     * {@linkplain #colorInkBounds() everything that is drawn}. Extended to whole pixels, this is suitable for a
     * background or an image that does not cut off any overhangs.
     *
     * @return the union of logical and ink bounds
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if the scaled bounds overflow
     */
    public PixelBounds bounds() throws FontFormatException {
        PixelBounds logical = logicalBounds();
        return colorInkBounds().map(logical::union).orElse(logical);
    }

    /**
     * Draws the line in a single color over the current pixels of an image, see
     * {@link #drawTo(ColorImage, IntUnaryOperator)}.
     *
     * @param image destination in canvas coordinates
     * @param argb color of the text as {@code 0xAARRGGBB}, not multiplied by alpha
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if a glyph is larger than 8192 pixels on either axis
     */
    public void drawTo(ColorImage image, int argb) throws FontFormatException {
        drawTo(image, _ -> argb);
    }

    /**
     * Draws the line over the current pixels of an image, with a color for each segment. Parts outside of the image are
     * ignored.
     *
     * <p>Glyphs are drawn one after the other in the order of the text. If one of them fails, everything before
     * it is already in the image. Call {@link #bounds()} first to find malformed color glyphs in advance.
     *
     * @param image destination in canvas coordinates
     * @param colorOfSegment receives the index of a segment in {@link SegmentedText#segments()}, which is always 0 for
     *                       a single string, and returns its color as {@code 0xAARRGGBB}, not multiplied by alpha. It
     *                       can be called any number of times, and has no effect on glyphs with colors of their own.
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if a glyph is larger than 8192 pixels on either axis
     */
    public void drawTo(ColorImage image, IntUnaryOperator colorOfSegment) throws FontFormatException {
        Objects.requireNonNull(image, "image"); // also for a line without glyphs
        Objects.requireNonNull(colorOfSegment, "colorOfSegment");
        draw(line.rendering().rasterizer(), line.rendering().colors(), (glyph, layer) -> image.draw(
                layer.placed(), layer.layer().usesForeground()
                        ? colorOfSegment.applyAsInt(glyph.glyph().segmentIndex()) : layer.color()));
    }

    /** Extends the ink of the line, which is null if there is none yet, by the shape of a glyph. */
    private static PixelBounds addInk(
            PixelBounds ink, PlacedGlyph placed, Optional<OutlineBounds> bounds, double scale) {
        if (bounds.isEmpty() || !bounds.get().hasArea()) {
            return ink;
        }
        PixelBounds box = placed.position().place(bounds.get(), scale);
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
            PlacedMask placed = glyph.glyph().rasterizeAt(glyph.position(), rasterizer);
            if (placed.mask().coverage().length > 0) {
                target.accept(glyph, placed);
            }
        }
    }

    /**
     * Draws the same glyphs in the same order as {@link #draw(Rasterizer, BiConsumer)}, but takes their masks from a
     * cache. Glyphs for which it returns null are skipped. The rasterizer is only used for masks that the cache does
     * not have.
     *
     * @param target receives each glyph together with its entry and the place where it belongs
     * @throws IllegalArgumentException if the rasterizer rejects a glyph. The target has then received the ones before.
     */
    <T> void draw(Rasterizer rasterizer, GlyphCache<T> cache, BiConsumer<PlacedGlyph, CachedMask<T>> target) {
        for (PlacedGlyph placed : glyphs) {
            CachedMask<T> mask = placed.glyph().cachedMask(placed.position(), rasterizer, cache);
            if (mask != null) {
                target.accept(placed, mask);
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
            ColorGlyph color = glyph.glyph().colorGlyph();
            if (color.isColored() || glyph.glyph().hinted().isEmpty()) {
                color.draw(rasterizer, glyph.glyph().font().scale(), glyph.position(), colors,
                        layer -> target.accept(glyph, layer));
                continue;
            }
            PlacedMask placed = glyph.glyph().rasterizeAt(glyph.position(), rasterizer);
            if (placed.mask().coverage().length > 0) {
                ColorLayer layer = color.layers().getFirst();
                target.accept(glyph, new LayerMask(layer, placed, color.color(layer, colors)));
            }
        }
    }

    /**
     * Draws the same layers in the same order as {@link #draw(Rasterizer, GlyphColors, BiConsumer)}, but takes their
     * masks from a cache. Every layer has its own entry, which does not depend on the colors.
     *
     * <p>Malformed and too complex glyphs fail in the same way, no matter what is in the cache. For this reason, the
     * first draw of a line reads the layers of every different glyph, unless {@link #colorInkBounds()} has already done
     * so. All further ones only read those that are missing in the cache.
     *
     * @param target receives each layer together with its glyph, its place and its color
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if the rasterizer rejects a layer, or if a selected palette does not exist
     */
    <T> void draw(Rasterizer rasterizer, GlyphColors colors, GlyphCache<T> cache,
            BiConsumer<PlacedGlyph, CachedLayer<T>> target) throws FontFormatException {
        for (PlacedGlyph placed : glyphs) {
            line.draw(placed.glyph(), placed.position(), rasterizer, colors, cache,
                    layer -> target.accept(placed, layer));
        }
    }

    /**
     * Passes on what {@link #draw(Rasterizer, GlyphCache, BiConsumer)} would draw, but leaves the masks to the target,
     * see {@link TextLine#drawDeferred(double, double, GlyphPositioning, Rasterizer, BiConsumer)}.
     *
     * @param target receives each glyph, also without any pixels, together with its key and the place where it belongs
     */
    void drawDeferred(Rasterizer rasterizer, BiConsumer<PlacedGlyph, DeferredMask> target) {
        for (PlacedGlyph placed : glyphs) {
            target.accept(placed, placed.glyph().deferredMask(placed.position(), rasterizer));
        }
    }

    /**
     * Passes on what {@link #draw(Rasterizer, GlyphColors, GlyphCache, BiConsumer)} would draw, but leaves the masks to
     * the target, see {@link TextLine#drawDeferred(double, double, GlyphPositioning, Rasterizer, GlyphColors,
     * BiConsumer)}.
     *
     * @param target receives each glyph together with all of its layers from bottom to top
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if a selected palette does not exist
     */
    void drawDeferred(Rasterizer rasterizer, GlyphColors colors, BiConsumer<PlacedGlyph, List<DeferredLayer>> target)
            throws FontFormatException {
        for (PlacedGlyph placed : glyphs) {
            target.accept(placed, line.deferredLayers(placed.glyph(), placed.position(), rasterizer, colors));
        }
    }
}
