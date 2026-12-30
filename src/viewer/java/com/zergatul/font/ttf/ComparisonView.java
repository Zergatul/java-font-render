package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows the images of a {@link HintComparison} next to each other. All of them use the same zoom and position, so the
 * same place in each one is the same pixel.
 */
final class ComparisonView extends JPanel {

    private static final int IMAGE_COUNT = 3;
    private static final int MARGIN = 6;
    private static final int DETAIL_ROWS = 4;
    private static final double MIN_GRID_ZOOM = 6;
    private static final IndexColorModel SHADES = createShades();

    /** Image that is ready to be painted. It has one byte for every pixel. */
    record Picture(HintComparison.Image source, BufferedImage pixels) {}

    /** Comparison with its pictures, which are created in the background because they can be large. */
    record Content(HintComparison comparison, List<Picture> pictures) {

        static Content of(HintComparison comparison) {
            return new Content(comparison, comparison.images().stream()
                    .map(image -> new Picture(image, toImage(image.mask()))).toList());
        }
    }

    private final List<Panel> panels = new ArrayList<>();
    private Content content; // null until there is one
    private boolean showsOutline = true;

    ComparisonView() {
        super(new GridLayout(1, IMAGE_COUNT, 8, 0));
        setOpaque(false);
        for (int i = 0; i < IMAGE_COUNT; i++) {
            Panel panel = new Panel(i);
            panels.add(panel);
            add(panel);
        }
    }

    /** Replaces the images, or removes them if the content is null. */
    void show(Content content) {
        this.content = content;
        panels.forEach(Panel::update);
        repaint();
    }

    /** Selects whether the unhinted outline is drawn on top of every image. */
    void setOutlineVisible(boolean visible) {
        showsOutline = visible;
        repaint();
    }

    private static IndexColorModel createShades() {
        byte[] red = new byte[256];
        byte[] green = new byte[256];
        byte[] blue = new byte[256];
        for (int i = 0; i < 256; i++) {
            red[i] = blend(Theme.PAPER.getRed(), Theme.INK.getRed(), i);
            green[i] = blend(Theme.PAPER.getGreen(), Theme.INK.getGreen(), i);
            blue[i] = blend(Theme.PAPER.getBlue(), Theme.INK.getBlue(), i);
        }
        return new IndexColorModel(8, 256, red, green, blue);
    }

    private static byte blend(int paper, int ink, int coverage) {
        return (byte) Math.round(paper + (ink - paper) * coverage / 255f);
    }

    /** Returns null for a mask without pixels. */
    private static BufferedImage toImage(CoverageMask mask) {
        if (mask.isEmpty()) {
            return null;
        }
        BufferedImage image = new BufferedImage(
                mask.width(), mask.height(), BufferedImage.TYPE_BYTE_INDEXED, SHADES);
        byte[] pixels = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
        System.arraycopy(mask.coverage(), 0, pixels, 0, pixels.length);
        return image;
    }

    private final class Panel extends JPanel {

        private final int index;
        private final JLabel title = Theme.label(" ", Theme.TEXT);
        private final JTextArea detail = ControlPanel.note(DETAIL_ROWS);

        private Panel(int index) {
            super(new BorderLayout(0, 4));
            this.index = index;
            Canvas canvas = new Canvas(index);
            setOpaque(false);
            title.setFont(Theme.font(Font.BOLD, 1));
            canvas.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
            add(title, BorderLayout.PAGE_START);
            add(canvas);
            // A long message scrolls, so that all images keep the same size.
            JScrollPane scroll = new JScrollPane(detail);
            scroll.setBorder(null);
            scroll.setOpaque(false);
            scroll.getViewport().setOpaque(false);
            scroll.setPreferredSize(new Dimension(
                    0, DETAIL_ROWS * detail.getFontMetrics(detail.getFont()).getHeight()));
            add(scroll, BorderLayout.PAGE_END);
        }

        private void update() {
            HintComparison.Image image = content == null ? null : content.pictures.get(index).source();
            title.setText(image == null ? " " : image.title());
            detail.setForeground(image != null && image.isProblem() ? Theme.WARNING : Theme.MUTED);
            detail.setText(image == null ? "" : image.detail());
            detail.setToolTipText(image == null ? null : image.detail());
            getAccessibleContext().setAccessibleName(title.getText());
        }
    }

    private final class Canvas extends JComponent {

        private final int index;

        private Canvas(int index) {
            this.index = index;
            setPreferredSize(new Dimension(280, 260));
            setMinimumSize(new Dimension(80, 80));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            graphics.setColor(Theme.PAPER);
            graphics.fillRect(0, 0, getWidth(), getHeight());
            if (content == null) {
                return;
            }
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                Insets insets = getInsets();
                copy.clipRect(insets.left, insets.top,
                        getWidth() - insets.left - insets.right, getHeight() - insets.top - insets.bottom);
                paintImage(copy);
            } finally {
                copy.dispose();
            }
        }

        private void paintImage(Graphics2D graphics) {
            OutlineBounds area = content.comparison.area();
            Viewport fitted = Viewport.fit(area, getWidth(), getHeight(), MARGIN);
            // Whole numbers keep all pixels the same size.
            double zoom = fitted.zoom() > 1 ? Math.floor(fitted.zoom()) : fitted.zoom();
            double x = Math.rint(getWidth() / 2.0 - (area.xMin() + area.xMax()) / 2 * zoom);
            double y = Math.rint(getHeight() / 2.0 - (area.yMin() + area.yMax()) / 2 * zoom);
            Viewport view = new Viewport(zoom, x, y);

            Picture picture = content.pictures.get(index);
            if (picture.pixels != null) {
                CoverageMask mask = picture.source.mask();
                AffineTransform transform = new AffineTransform(
                        zoom, 0, 0, zoom, view.toScreenX(mask.left()), view.toScreenY(mask.top()));
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, zoom >= 1
                        ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                        : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(picture.pixels, transform, null);
            }
            if (zoom >= MIN_GRID_ZOOM) {
                graphics.setColor(Theme.BORDER);
                for (double line = Math.floor(view.toCanvasX(0)); view.toScreenX(line) < getWidth(); line++) {
                    graphics.draw(new Line2D.Double(view.toScreenX(line), 0, view.toScreenX(line), getHeight()));
                }
                for (double line = Math.floor(view.toCanvasY(0)); view.toScreenY(line) < getHeight(); line++) {
                    graphics.draw(new Line2D.Double(0, view.toScreenY(line), getWidth(), view.toScreenY(line)));
                }
            }
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            graphics.setStroke(new BasicStroke(1.25f));
            graphics.setColor(Overlay.BASELINE.color);
            graphics.draw(new Line2D.Double(0, y, getWidth(), y));
            graphics.draw(new Line2D.Double(x, 0, x, getHeight()));
            if (picture.source.advance().isPresent()) {
                double advance = view.toScreenX(picture.source.advance().get());
                graphics.setColor(Overlay.ADVANCE.color);
                graphics.draw(new Line2D.Double(advance, 0, advance, getHeight()));
            }
            if (showsOutline && content.comparison.outline().isPresent()) {
                graphics.setColor(Overlay.OUTLINE.color);
                graphics.draw(content.comparison.outline().get().createTransformedShape(
                        new AffineTransform(zoom, 0, 0, zoom, x, y)));
            }
        }
    }
}
