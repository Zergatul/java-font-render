package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Paints one frame of the canvas with a line of text. The glyphs come only from the combined mask, and all positions
 * from the layout.
 */
final class TextPainter extends CanvasPainter {

    static final Color SELECTION = new Color(0x7A3FD1);
    static final Color KERNING = new Color(0xE0561B);

    /** Smallest average distance on the screen between glyphs with their own marks. */
    private static final double MIN_GLYPH_SPACING = 6;

    /** Smallest average distance between origins on the screen, which leaves some room between the markers. */
    private static final double MIN_ORIGIN_SPACING = 16;

    private static final int MAX_VISIBLE_POINTS = 100_000;
    private static final int RULER_GAP = 9; // between the descender and the advance widths
    private static final int RULER_TICK = 4;

    /** How far lines continue outside of the canvas. Dashes of an entire long line could take seconds to paint. */
    private static final int CLIP_MARGIN = 8;

    private final TextScene scene;
    private final TextRender render;
    private final PixelBounds logical;
    private final List<Integer> visible = new ArrayList<>(); // glyphs with an advance, origin or ink on the canvas

    private TextPainter(Graphics2D graphics, int width, int height, Viewport viewport, TextScene scene) {
        super(graphics, width, height, viewport);
        this.scene = scene;
        render = scene.render();
        logical = render.logical();
        for (int i = 0; i < render.glyphs().size(); i++) {
            PlacedGlyph glyph = render.glyphs().get(i);
            double left = Math.min(glyph.x(), glyph.x() + glyph.advance());
            double right = Math.max(glyph.x(), glyph.x() + glyph.advance());
            double snapped = glyph.position().x() + glyph.position().fractionX();
            left = Math.min(left, Math.min(glyph.originX(), snapped));
            right = Math.max(right, Math.max(glyph.originX(), snapped));
            Optional<PixelBounds> ink = render.inkOf(i);
            if (ink.isPresent()) {
                left = Math.min(left, ink.get().left());
                right = Math.max(right, ink.get().right());
            }
            if (viewport.toScreenX(right) >= -CLIP_MARGIN && viewport.toScreenX(left) <= width + CLIP_MARGIN) {
                visible.add(i);
            }
        }
    }

    /** See {@link CanvasContent#paint}. */
    static void paint(
            Graphics2D graphics, int width, int height, Viewport viewport, TextScene scene, Set<Overlay> overlays,
            Point hovered) {
        new TextPainter(graphics, width, height, viewport, scene).paint(overlays, hovered);
    }

    private void paint(Set<Overlay> overlays, Point hovered) {
        Theme.setHints(graphics);
        paintBackground();
        if (overlays.contains(Overlay.MISSING_GLYPHS)) {
            for (int i : visible) {
                if (TextRender.isMissing(render.glyphs().get(i))) {
                    paintCell(i, Overlay.MISSING_GLYPHS.color, 70);
                }
            }
        }
        scene.selected().ifPresent(index -> paintCell(index, SELECTION, 45));
        paintPixels(scene, Shades.TRANSLUCENT, render.settings().samplesPerAxis(), overlays, hovered);

        if (overlays.contains(Overlay.LINE_ADVANCES)) {
            paintAdvances();
        }
        if (overlays.contains(Overlay.LINE_EXTENTS)) {
            paintExtents();
        }
        if (overlays.contains(Overlay.LINE_BASELINE)) {
            paintBaseline();
        }
        paintBounds(overlays);
        paintOutlines(overlays);
        if (overlays.contains(Overlay.LINE_ORIGINS)) {
            paintOrigins();
        }
        paintHint();
    }

    // Areas

    /** Fills whole pixels. The edges are on the same device pixels as those of the mask. */
    private void paintBackground() {
        render.background(scene.background()).ifPresent(area -> {
            graphics.setTransform(new AffineTransform());
            int left = deviceX((int) area.left());
            int top = deviceY((int) area.top());
            graphics.setColor(scene.background().color);
            graphics.fillRect(left, top, deviceX((int) area.right()) - left, deviceY((int) area.bottom()) - top);
            graphics.setTransform(screen);
        });
    }

    /** Highlights the advance of a glyph, including kerning, over the height of the line. */
    private void paintCell(int index, Color color, int alpha) {
        PlacedGlyph glyph = render.glyphs().get(index);
        double left = viewport.toScreenX(Math.min(glyph.x(), glyph.x() + glyph.advance()));
        double top = viewport.toScreenY(logical.top());
        graphics.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha));
        graphics.fill(new Rectangle2D.Double(
                left, top, Math.max(Math.abs(glyph.advance()) * viewport.zoom(), 2), // also visible without an advance
                viewport.toScreenY(logical.bottom()) - top));
    }

    // Lines

    private void paintAdvances() {
        if (isCrowded(MIN_GLYPH_SPACING)) {
            hiddenDetails.add("glyph advances");
            return;
        }
        double top = viewport.toScreenY(logical.top());
        double ruler = viewport.toScreenY(logical.bottom()) + RULER_GAP;
        Color color = Overlay.LINE_ADVANCES.color;
        Color faint = new Color(color.getRed(), color.getGreen(), color.getBlue(), 120);
        FontMetrics metrics = graphics.getFontMetrics(TAG_FONT);
        for (int i : visible) {
            PlacedGlyph glyph = render.glyphs().get(i);
            double left = viewport.toScreenX(glyph.x());
            double right = viewport.toScreenX(glyph.x() + glyph.advance());
            paintStroke(new Line2D.Double(left, top, left, ruler), faint, new BasicStroke(1));
            if (i == render.glyphs().size() - 1) {
                paintStroke(new Line2D.Double(right, top, right, ruler), faint, new BasicStroke(1));
            }
            for (double x : new double[] { left, right }) {
                paintStroke(new Line2D.Double(x, ruler - RULER_TICK, x, ruler + RULER_TICK), color,
                        new BasicStroke(1.25f));
            }
            paintRuler(left, right, ruler, color, 1.25f);
            String text = String.format(Locale.ROOT, "%.1f", glyph.advance());
            int textWidth = metrics.stringWidth(text);
            if (textWidth + 2 <= right - left) {
                graphics.setFont(TAG_FONT);
                graphics.setColor(glyph.glyph().kerning() == 0 ? color : KERNING);
                graphics.drawString(text, (float) ((left + right - textWidth) / 2),
                        (float) (ruler + RULER_TICK + metrics.getAscent()));
            }
        }
        // On top of the ruler, from where each next glyph would be without the adjustment
        for (int i : visible) {
            PlacedGlyph glyph = render.glyphs().get(i);
            if (glyph.glyph().kerning() != 0) {
                paintRuler(viewport.toScreenX(glyph.x() + glyph.advanceWidth()),
                        viewport.toScreenX(glyph.x() + glyph.advance()), ruler, KERNING, 4);
            }
        }
    }

    /** Paints the visible part of a horizontal line between two positions in any order. */
    private void paintRuler(double from, double to, double y, Color color, float thickness) {
        double left = Math.max(Math.min(from, to), -CLIP_MARGIN);
        double right = Math.min(Math.max(from, to), width + CLIP_MARGIN);
        if (left < right) {
            paintStroke(new Line2D.Double(left, y, right, y), color,
                    new BasicStroke(thickness, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        }
    }

    private void paintExtents() {
        double ascender = viewport.toScreenY(logical.top());
        double descender = viewport.toScreenY(logical.bottom());
        Color color = Overlay.LINE_EXTENTS.color;
        paintLine(new Line2D.Double(0, ascender, width, ascender), color, dashed(1.25f, 3));
        paintLine(new Line2D.Double(0, descender, width, descender), color, dashed(1.25f, 3));
        int ascent = graphics.getFontMetrics(TAG_FONT).getAscent();
        paintTag("ascender", color, 8, ascender - 5, false);
        paintTag("descender", color, 8, descender + ascent + 3, false);
    }

    private void paintBaseline() {
        GlyphPosition position = render.settings().position();
        double y = viewport.toScreenY(position.baselineY() + position.fractionY());
        paintLine(new Line2D.Double(0, y, width, y), Overlay.LINE_BASELINE.color, new BasicStroke(1.25f));
        int ascent = graphics.getFontMetrics(TAG_FONT).getAscent();
        if (y - viewport.toScreenY(logical.top()) > ascent + 8) {
            paintTag("baseline", Overlay.LINE_BASELINE.color, 8, y - 5, false);
        }
    }

    private void paintBounds(Set<Overlay> overlays) {
        // The boxes can share edges, so the lower one is solid and stays visible between the dashes of the other.
        if (overlays.contains(Overlay.LOGICAL_BOUNDS)) {
            paintBox(logical, Overlay.LOGICAL_BOUNDS.color, 0);
        }
        if (overlays.contains(Overlay.INK_BOUNDS)) {
            render.ink().ifPresent(ink -> paintBox(ink, Overlay.INK_BOUNDS.color, 6));
        }
    }

    /** Draws the visible parts of a box, which can be much larger than the canvas. */
    private void paintBox(PixelBounds box, Color color, float dash) {
        double left = viewport.toScreenX(box.left());
        double top = viewport.toScreenY(box.top());
        double right = viewport.toScreenX(box.right());
        double bottom = viewport.toScreenY(box.bottom());
        for (double y : new double[] { top, bottom }) {
            paintEdge(left, right, width, color, dash, (from, to) -> new Line2D.Double(from, y, to, y));
        }
        for (double x : new double[] { left, right }) {
            paintEdge(top, bottom, height, color, dash, (from, to) -> new Line2D.Double(x, from, x, to));
        }
    }

    private void paintEdge(double start, double end, int limit, Color color, float dash, EdgeShape shape) {
        double from = Math.max(start, -CLIP_MARGIN);
        double to = Math.min(end, limit + CLIP_MARGIN);
        if (from > to) {
            return;
        }
        Shape line = shape.between(from, to);
        if (dash == 0) {
            paintLine(line, color, new BasicStroke(1.75f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
        } else {
            // Dashes move together with the box, even if its start is outside of the canvas.
            float period = 2 * dash;
            paintStroke(line, color, new BasicStroke(
                    1.75f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] { dash, dash },
                    (float) ((from - start) % period)));
        }
    }

    private interface EdgeShape {
        Shape between(double from, double to);
    }

    // Glyphs

    private void paintOutlines(Set<Overlay> overlays) {
        List<Integer> indices = visible;
        if (!overlays.contains(Overlay.LINE_OUTLINES)) {
            indices = scene.selected().isPresent() ? List.of(scene.selected().getAsInt()) : List.of();
        } else if (visible.stream().mapToLong(i -> render.shapes().get(i).pointCount()).sum() > MAX_VISIBLE_POINTS) {
            hiddenDetails.add("glyph outlines");
            return;
        }
        double scale = render.scale() * viewport.zoom();
        for (int index : indices) {
            GlyphPosition position = render.glyphs().get(index).position();
            AffineTransform transform = new AffineTransform(
                    scale, 0, 0, -scale, viewport.toScreenX(position.x() + position.fractionX()),
                    viewport.toScreenY(position.baselineY() + position.fractionY()));
            paintLine(render.shapes().get(index).path().createTransformedShape(transform),
                    Overlay.LINE_OUTLINES.color,
                    new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
        }
    }

    private void paintOrigins() {
        if (isCrowded(MIN_ORIGIN_SPACING)) {
            hiddenDetails.add("glyph origins");
            return;
        }
        for (int i : visible) {
            PlacedGlyph glyph = render.glyphs().get(i);
            GlyphPosition position = glyph.position();
            paintOrigins(
                    viewport.toScreenX(glyph.originX()), viewport.toScreenY(glyph.originY()),
                    viewport.toScreenX(position.x() + position.fractionX()),
                    viewport.toScreenY(position.baselineY() + position.fractionY()), graphics);
        }
    }

    /** Paints a ring at the ideal origin and a dot at the resolved one. The legend uses the same markers. */
    static void paintOrigins(double idealX, double idealY, double resolvedX, double resolvedY, Graphics2D graphics) {
        graphics.setColor(Color.WHITE);
        graphics.fill(circle(resolvedX, resolvedY, 4));
        graphics.fill(circle(idealX, idealY, 6.5));
        graphics.setStroke(new BasicStroke(1.5f));
        graphics.setColor(Theme.TEXT);
        graphics.draw(circle(idealX, idealY, 5));
        graphics.draw(new Line2D.Double(idealX, idealY, resolvedX, resolvedY));
        graphics.setColor(Overlay.LINE_ORIGINS.color);
        graphics.fill(circle(resolvedX, resolvedY, 2.75));
    }

    /** Tells whether marks of the visible glyphs would run into each other. */
    private boolean isCrowded(double minSpacing) {
        double left = Math.max(viewport.toScreenX(logical.left()), 0);
        double right = Math.min(viewport.toScreenX(logical.right()), width);
        return visible.size() > 1 && (right - left) / visible.size() < minSpacing;
    }
}
