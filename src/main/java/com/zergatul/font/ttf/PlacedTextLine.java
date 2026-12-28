package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.List;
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
     * @param originX      ideal position of the glyph origin, before positioning. It differs from the pen position only
     *                     by {@link LineGlyph#xPlacement()}.
     * @param originY      ideal vertical position of the glyph origin. It differs from the baseline only by
     *                     {@link LineGlyph#yPlacement()}.
     * @param position     resolved origin where the glyph is drawn
     */
    record PlacedGlyph(
            LineGlyph glyph, double x, double baselineY, double advanceWidth, double kerning,
            double originX, double originY, GlyphPosition position) {

        /** Returns the distance to the pen position of the next glyph. Kerning can make it negative. */
        double advance() {
            return advanceWidth + kerning;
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
                    originX, originY, positioning.resolve(originX, originY)));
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
     * If kerning makes the advance width negative, the area is to the left of the start.
     *
     * <p>The ascender and descender are always those of the primary font. The height of the area therefore does not
     * depend on the text, and taller glyphs from other fonts can extend beyond it.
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
        double left = Double.POSITIVE_INFINITY;
        double top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        double bottom = Double.NEGATIVE_INFINITY;
        for (PlacedGlyph placed : glyphs) {
            Optional<OutlineBounds> outlineBounds = placed.glyph().outline().bounds();
            if (outlineBounds.isEmpty()) {
                continue;
            }
            OutlineBounds bounds = outlineBounds.get();
            if (bounds.xMin() == bounds.xMax() || bounds.yMin() == bounds.yMax()) {
                continue;
            }
            double scale = placed.glyph().font().scale();
            GlyphPosition position = placed.position();
            left = Math.min(left, position.x() + (position.fractionX() + scale * bounds.xMin()));
            top = Math.min(top, position.baselineY() + (position.fractionY() - scale * bounds.yMax()));
            right = Math.max(right, position.x() + (position.fractionX() + scale * bounds.xMax()));
            bottom = Math.max(bottom, position.baselineY() + (position.fractionY() - scale * bounds.yMin()));
        }
        return left > right ? Optional.empty() : Optional.of(new PixelBounds(left, top, right, bottom));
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
}
