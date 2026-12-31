package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Paints one frame of the canvas with a line of text. The glyphs come only from the combined mask or
 * color image, and all positions from the layout.
 */
final class TextPainter extends CanvasPainter {

    static final Color SELECTION = new Color(0x7A3FD1);
    static final Color KERNING = Overlay.KERNING_PAIR.color;

    /** Adjustments of the selected features, which are not a part of the kerning. */
    static final Color POSITIONING = new Color(0x1D66D6);

    /** Letter spacing after a glyph, which can also be negative. */
    static final Color SPACING = new Color(0x7A3FD1);

    /** Smallest average distance on the screen between glyphs with their own marks. */
    private static final double MIN_GLYPH_SPACING = 6;

    /** Smallest average distance between origins on the screen, which leaves some room between the markers. */
    private static final double MIN_ORIGIN_SPACING = 16;

    private static final int MAX_VISIBLE_POINTS = 100_000;
    private static final int RULER_GAP = 9; // between the descender and the advance widths
    private static final int RULER_TICK = 4;
    private static final int PAIR_GAP = 7; // between the arrow of a kerning pair and the ascender
    private static final int ARROW_HEAD = 5;

    /** Largest size of an outline on the screen that is dashed. Dashing takes long for huge ones. */
    private static final double MAX_DASHED_SIZE = 5000;

    /** Smallest average distance on the screen between base glyphs with anchors. */
    private static final double MIN_ANCHOR_SPACING = 12;

    /** The same for ligatures with numbers of components. These need more room, but the anchors do not need them. */
    private static final double MIN_COMPONENT_SPACING = 48;

    /** How far lines continue outside of the canvas. Dashes of an entire long line could take seconds to paint. */
    private static final int CLIP_MARGIN = 8;

    /** Shapes of the anchors, which tell what a mark is attached to. */
    enum AnchorShape {
        /** A base glyph. */
        DIAMOND,
        /** A component of a ligature. */
        TRIANGLE,
        /** Another mark. */
        SQUARE
    }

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
        for (int i : visible) {
            PlacedGlyph glyph = render.glyphs().get(i);
            if (overlays.contains(Overlay.MISSING_GLYPHS) && TextRender.isMissing(glyph)) {
                paintCell(i, Overlay.MISSING_GLYPHS.color, 70);
            }
            if (overlays.contains(Overlay.FALLBACK_GLYPHS) && render.isFallback(glyph)) {
                paintCell(i, Overlay.FALLBACK_GLYPHS.color, 45);
            }
        }
        Optional<KerningPair> pair = scene.pair().filter(_ -> overlays.contains(Overlay.KERNING_PAIR));
        scene.selected().ifPresent(index -> paintCell(index, SELECTION, 45));
        pair.stream().flatMapToInt(selected -> IntStream.of(selected.left(), selected.right()))
                .filter(index -> scene.selected().isEmpty() || scene.selected().getAsInt() != index)
                .forEach(index -> paintCell(index, KERNING, 30));
        RenderSettings settings = render.settings();
        Shades shades = Shades.translucent(new Color(settings.coloring().foreground()));
        paintPixels(scene, shades, render.samplesPerAxis(), overlays, hovered);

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
        if (overlays.contains(Overlay.MARK_ATTACHMENTS)) {
            paintAttachments();
        }
        pair.filter(KerningPair::isAdjusted).ifPresent(this::paintKerningPair);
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

    /** Highlights the advance of a glyph, including all adjustments, over the height of the line. */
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
                graphics.setColor(glyph.glyph().kerning() != 0 ? KERNING
                        : glyph.glyph().positioning().xAdvance() != 0 ? POSITIONING
                        : glyph.letterSpacing() != 0 ? SPACING : color);
                graphics.drawString(text, (float) ((left + right - textWidth) / 2),
                        (float) (ruler + RULER_TICK + metrics.getAscent()));
            }
        }
        // On top of the ruler, from where each next glyph would be without the adjustment. The kerning follows the
        // other features, and the letter spacing comes last. If one goes back over another, all of them remain visible
        // because of their thickness.
        for (int i : visible) {
            PlacedGlyph glyph = render.glyphs().get(i);
            double positioned = glyph.x() + glyph.advanceWidth() + glyph.positioning();
            double end = glyph.x() + glyph.advance();
            double unspaced = end - glyph.letterSpacing();
            if (glyph.glyph().positioning().xAdvance() != 0) {
                paintRuler(viewport.toScreenX(glyph.x() + glyph.advanceWidth()), viewport.toScreenX(positioned),
                        ruler, POSITIONING, 7);
            }
            if (glyph.glyph().kerning() != 0) {
                paintRuler(viewport.toScreenX(positioned), viewport.toScreenX(unspaced), ruler, KERNING, 4);
            }
            if (glyph.letterSpacing() != 0) {
                paintRuler(viewport.toScreenX(unspaced), viewport.toScreenX(end), ruler, SPACING, 2);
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
        GlyphPosition position = render.origin();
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
            indices = scene.selected().stream().filter(i -> render.shapes().get(i).isPaintable()).boxed().toList();
        } else if (visible.stream().mapToLong(i -> render.shapes().get(i).pointCount()).sum() > MAX_VISIBLE_POINTS) {
            hiddenDetails.add("glyph outlines");
            return;
        }
        for (int index : indices) {
            PlacedGlyph glyph = render.glyphs().get(index);
            GlyphPosition position = glyph.position();
            double scale = render.shapes().get(index).scale() * viewport.zoom();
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

    // Marks

    /**
     * Paints the anchors of all visible marks. Those of the selected glyph are larger, and always visible. If marks are
     * attached to each other, this includes the whole chain that leads to the glyph, and what is attached to it.
     */
    private void paintAttachments() {
        List<Integer> marks = visible.stream()
                .filter(i -> render.glyphs().get(i).glyph().attachment().isPresent()).toList();
        if (marks.isEmpty()) {
            return;
        }
        BitSet selected = selectedAttachments();
        int[] roots = render.attachmentRoots();
        if (isCrowded(MIN_ANCHOR_SPACING, (int) marks.stream().mapToInt(i -> roots[i]).distinct().count())) {
            hiddenDetails.add("mark attachments");
        } else {
            List<Integer> others = marks.stream().filter(i -> !selected.get(i)).toList();
            paintAttachments(others, false);
            List<Integer> numbered = others.stream().filter(i -> componentOf(i).isPresent()).toList();
            if (isCrowded(MIN_COMPONENT_SPACING, (int) numbered.stream().mapToInt(this::baseOf).distinct().count())) {
                hiddenDetails.add("component numbers");
            } else {
                paintComponents(numbered);
            }
        }
        List<Integer> own = marks.stream().filter(selected::get).toList();
        paintAttachments(own, true);
        paintComponents(own.stream().filter(i -> componentOf(i).isPresent()).toList());
    }

    private void paintAttachments(List<Integer> marks, boolean isSelected) {
        marks.forEach(i -> paintChain(i, isSelected)); // below all of the anchors
        marks.forEach(i -> paintAttachment(i, isSelected));
    }

    /**
     * Paints the number of the component next to each anchor of a ligature, such as "1/2". Marks can share an anchor,
     * so the same number is only painted once at each position.
     */
    private void paintComponents(List<Integer> marks) {
        int ascent = graphics.getFontMetrics(TAG_FONT).getAscent();
        Set<String> painted = new HashSet<>();
        for (int mark : marks) {
            MarkAttachment.Component component = componentOf(mark).orElseThrow();
            Point2D anchor = anchorOf(
                    baseOf(mark), render.glyphs().get(mark).glyph().attachment().orElseThrow().anchors().base(), false);
            String text = component.number() + "/" + component.count();
            if (painted.add(text + " " + Math.round(anchor.getX()) + " " + Math.round(anchor.getY()))) {
                paintTag(text, Overlay.MARK_ATTACHMENTS.color, anchor.getX() + 13, anchor.getY() + ascent / 2.0 - 1,
                        false);
            }
        }
    }

    private Optional<MarkAttachment.Component> componentOf(int mark) {
        return render.glyphs().get(mark).glyph().attachment().orElseThrow().anchors().component();
    }

    private int baseOf(int mark) {
        return render.glyphs().get(mark).glyph().attachment().orElseThrow().base();
    }

    /** Returns the marks between the selected glyph and its base glyph, and all marks that depend on it. */
    private BitSet selectedAttachments() {
        BitSet marks = new BitSet();
        if (scene.selected().isEmpty()) {
            return marks;
        }
        int selected = scene.selected().getAsInt();
        marks.set(selected);
        for (int i = selected + 1; i < render.glyphs().size(); i++) {
            Optional<MarkAttachment> attachment = render.glyphs().get(i).glyph().attachment();
            if (attachment.isPresent() && marks.get(attachment.get().base())) {
                marks.set(i);
            }
        }
        marks.clear(selected);
        for (int i = selected; render.glyphs().get(i).glyph().attachment().isPresent(); i = baseOf(i)) {
            marks.set(i);
        }
        return marks;
    }

    /** Connects both anchors of the mark that another one is attached to, so that a chain has no gaps. */
    private void paintChain(int mark, boolean isSelected) {
        int earlier = baseOf(mark);
        Optional<MarkAttachment> attachment = render.glyphs().get(earlier).glyph().attachment();
        if (render.isStacked(mark) && attachment.isPresent()) {
            MarkAttachment.Anchors anchors = render.glyphs().get(mark).glyph().attachment().orElseThrow().anchors();
            Point2D from = anchorOf(earlier, attachment.get().anchors().mark(), false);
            Point2D to = anchorOf(earlier, anchors.base(), false);
            paintLine(new Line2D.Double(from, to), Overlay.MARK_ATTACHMENTS.color,
                    new BasicStroke(isSelected ? 2 : 1.25f));
        }
    }

    private void paintAttachment(int mark, boolean isSelected) {
        MarkAttachment.Anchors anchors = render.glyphs().get(mark).glyph().attachment().orElseThrow().anchors();
        // Where the glyphs are drawn. Snapping can move the anchors apart, just like later lookups.
        Point2D base = anchorOf(baseOf(mark), anchors.base(), isSelected);
        Point2D attached = anchorOf(mark, anchors.mark(), isSelected);
        AnchorShape shape = render.isStacked(mark) ? AnchorShape.SQUARE
                : anchors.component().isPresent() ? AnchorShape.TRIANGLE : AnchorShape.DIAMOND;
        paintAnchors(base.getX(), base.getY(), attached.getX(), attached.getY(), shape, isSelected, graphics);
    }

    /** Returns the position of an anchor on the screen, and can connect it to the origin of its glyph. */
    private Point2D anchorOf(int index, MarkAttachment.Anchor anchor, boolean isConnected) {
        PlacedGlyph glyph = render.glyphs().get(index);
        GlyphPosition position = glyph.position();
        double scale = TextRender.scaleOf(glyph);
        double originX = position.x() + position.fractionX();
        double originY = position.baselineY() + position.fractionY();
        Point2D point = new Point2D.Double(viewport.toScreenX(originX + scale * anchor.x()),
                viewport.toScreenY(originY - scale * anchor.y()));
        if (isConnected) {
            Point2D origin = new Point2D.Double(viewport.toScreenX(originX), viewport.toScreenY(originY));
            boolean isDashed = origin.distance(point) <= MAX_DASHED_SIZE;
            paintLine(new Line2D.Double(origin, point), Overlay.MARK_ATTACHMENTS.color,
                    isDashed ? dashed(1.25f, 3) : new BasicStroke(1.25f));
            graphics.setColor(Overlay.MARK_ATTACHMENTS.color);
            graphics.fill(circle(origin.getX(), origin.getY(), 2.5));
        }
        return point;
    }

    /**
     * Paints a hollow shape at the anchor that a mark is attached to, and a filled one at that of the mark itself. The
     * legend uses the same markers.
     */
    static void paintAnchors(
            double baseX, double baseY, double markX, double markY, AnchorShape shape, boolean isLarge,
            Graphics2D graphics) {
        double size = isLarge ? 7 : 5;
        graphics.setColor(Color.WHITE);
        graphics.fill(anchor(baseX, baseY, size + 1.5, shape));
        graphics.fill(anchor(markX, markY, size / 2 + 1.5, shape));
        graphics.setColor(Overlay.MARK_ATTACHMENTS.color);
        graphics.setStroke(new BasicStroke(isLarge ? 2 : 1.5f));
        graphics.draw(anchor(baseX, baseY, size, shape));
        graphics.draw(new Line2D.Double(baseX, baseY, markX, markY));
        graphics.fill(anchor(markX, markY, size / 2, shape));
    }

    /** Returns shapes of about the same size, whose center is the anchor. */
    private static Shape anchor(double x, double y, double radius, AnchorShape shape) {
        double half = 0.8 * radius;
        return switch (shape) {
            case DIAMOND -> polygon(x, y - radius, x + radius, y, x, y + radius, x - radius, y);
            case TRIANGLE -> polygon(x, y - 1.2 * radius, x + 1.1 * radius, y + 0.7 * radius,
                    x - 1.1 * radius, y + 0.7 * radius);
            case SQUARE -> new Rectangle2D.Double(x - half, y - half, 2 * half, 2 * half);
        };
    }

    private static Shape polygon(double... points) {
        Path2D polygon = new Path2D.Double();
        polygon.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) {
            polygon.lineTo(points[i], points[i + 1]);
        }
        polygon.closePath();
        return polygon;
    }

    // Kerning pair

    /** Shows where both glyphs would be without the adjustments of the pair, and how these move the glyphs. */
    private void paintKerningPair(KerningPair pair) {
        ValueRecord left = pair.leftValue();
        ValueRecord right = pair.rightValue();
        paintDisplacement(pair.left(), 0, left);
        paintDisplacement(pair.right(), left.xAdvance(), right);

        // The marks stay on the canvas when the ascender is above it.
        double y = Math.max(viewport.toScreenY(logical.top()) - PAIR_GAP, 34);
        PlacedGlyph glyph = render.glyphs().get(pair.right());
        // Both glyphs come from the same font.
        paintAdvanceShift(glyph.x(), glyph.glyph().toPixels(left.xAdvance()), y);
        paintAdvanceShift(glyph.x() + glyph.advance(), glyph.glyph().toPixels(right.xAdvance()), y);
        paintLabel(KerningText.summary(render, pair), viewport.toScreenX(glyph.x()), y - PAIR_GAP);
    }

    /**
     * Paints the glyph again where it would be without the pair. An arrow shows its placement. An attached mark is left
     * out, because it depends on its base glyph instead, and usually does not move by the values of the pair.
     *
     * @param advance adjustment by the pair of the advance before the glyph, in font units
     * @param value   of the glyph itself, whose placement also moves it
     */
    private void paintDisplacement(int index, int advance, ValueRecord value) {
        PlacedGlyph glyph = render.glyphs().get(index);
        if (glyph.glyph().attachment().isPresent()) {
            return;
        }
        int dx = advance + value.xPlacement();
        // Like the advance arrows, placement arrows show the change before snapping.
        if (value.xPlacement() != 0 || value.yPlacement() != 0) {
            paintArrow(viewport.toScreenX(glyph.originX() - glyph.glyph().toPixels(value.xPlacement())),
                    viewport.toScreenY(glyph.originY() + glyph.glyph().toPixels(value.yPlacement())),
                    viewport.toScreenX(glyph.originX()), viewport.toScreenY(glyph.originY()));
        }
        if (dx == 0 && value.yPlacement() == 0 || !render.shapes().get(index).isPaintable()) {
            return;
        }
        GlyphPosition position;
        try {
            position = render.line().line().positionWithout(
                    glyph.glyph(), advance, value, render.settings().originX(), glyph.baselineY(),
                    render.settings().positioning());
        } catch (IllegalArgumentException _) {
            return; // out of range
        }
        if (position.equals(glyph.position())) {
            return;
        }
        double scale = render.shapes().get(index).scale() * viewport.zoom();
        double x = viewport.toScreenX(position.x() + position.fractionX());
        double y = viewport.toScreenY(position.baselineY() + position.fractionY());
        AffineTransform transform = new AffineTransform(scale, 0, 0, -scale, x, y);
        Shape shape = render.shapes().get(index).path().createTransformedShape(transform);
        Rectangle2D bounds = shape.getBounds2D();
        if (bounds.intersects(0, 0, width, height)) {
            graphics.setColor(new Color(KERNING.getRed(), KERNING.getGreen(), KERNING.getBlue(), 40));
            graphics.fill(shape);
            boolean isDashed = Math.max(bounds.getWidth(), bounds.getHeight()) <= MAX_DASHED_SIZE;
            paintLine(shape, KERNING, isDashed ? dashed(1.5f, 4) : new BasicStroke(1.5f));
        }
    }

    /** Marks the position of the pen with a change of the advance, and connects it to the one without. */
    private void paintAdvanceShift(double penX, double shift, double y) {
        if (shift == 0) {
            return;
        }
        double to = viewport.toScreenX(penX);
        double from = viewport.toScreenX(penX - shift);
        double bottom = Math.min(viewport.toScreenY(logical.bottom()), height + CLIP_MARGIN);
        for (double x : new double[] { from, to }) {
            if (x >= -CLIP_MARGIN && x <= width + CLIP_MARGIN && y < bottom) {
                paintLine(new Line2D.Double(x, y, x, bottom), KERNING,
                        x == from ? dashed(1.25f, 3) : new BasicStroke(1.25f));
            }
        }
        paintArrow(from, y, to, y);
    }

    private void paintArrow(double fromX, double fromY, double toX, double toY) {
        Line2D line = new Line2D.Double(fromX, fromY, toX, toY);
        double length = line.getP1().distance(line.getP2());
        if (!line.intersects(-CLIP_MARGIN, -CLIP_MARGIN, width + 2 * CLIP_MARGIN, height + 2 * CLIP_MARGIN)) {
            return;
        }
        paintLine(line, KERNING, new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        double head = Math.min(ARROW_HEAD, length);
        if (head > 0) {
            double dx = (toX - fromX) / length * head;
            double dy = (toY - fromY) / length * head;
            Path2D triangle = new Path2D.Double();
            triangle.moveTo(toX, toY);
            triangle.lineTo(toX - dx - dy * 0.8, toY - dy + dx * 0.8);
            triangle.lineTo(toX - dx + dy * 0.8, toY - dy - dx * 0.8);
            triangle.closePath();
            graphics.setColor(KERNING);
            graphics.fill(triangle);
        }
    }

    /** Paints a box with text above a position, moved as far as necessary to stay on the canvas. */
    private void paintLabel(String text, double centerX, double bottom) {
        graphics.setFont(Theme.font(Font.BOLD, 1));
        FontMetrics metrics = graphics.getFontMetrics();
        double boxWidth = metrics.stringWidth(text) + 12;
        double boxHeight = metrics.getHeight() + 4;
        double left = Math.max(Math.min(centerX - boxWidth / 2, width - boxWidth - 4), 4);
        double top = Math.max(Math.min(bottom, height - 4) - boxHeight, 4);
        Shape box = new RoundRectangle2D.Double(left, top, boxWidth, boxHeight, 8, 8);
        graphics.setColor(Theme.PAPER);
        graphics.fill(box);
        paintStroke(box, KERNING, new BasicStroke(1.5f));
        graphics.setColor(Theme.TEXT);
        graphics.drawString(text, (float) (left + 6), (float) (top + 2 + metrics.getAscent()));
    }

    /** Tells whether marks of the visible glyphs would run into each other. */
    private boolean isCrowded(double minSpacing) {
        return isCrowded(minSpacing, visible.size());
    }

    private boolean isCrowded(double minSpacing, int count) {
        double left = Math.max(viewport.toScreenX(logical.left()), 0);
        double right = Math.min(viewport.toScreenX(logical.right()), width);
        return count > 1 && (right - left) / count < minSpacing;
    }
}
