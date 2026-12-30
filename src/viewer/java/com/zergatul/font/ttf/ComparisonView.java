package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintComparison.Contours;
import com.zergatul.font.ttf.HintComparison.Image;
import com.zergatul.font.ttf.HintComparison.Status;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shows the images of a {@link HintComparison} next to each other, or in two rows if that makes them larger. All of
 * them use the same zoom and position, so the same place in each one is the same pixel.
 */
final class ComparisonView extends JPanel {

    static final int IMAGE_COUNT = 4;
    static final Color UNHINTED = Overlay.OUTLINE.color;
    static final Color HINTED = new Color(0xD9480F);

    private static final int GAP = 10;
    private static final int MARGIN = 6;
    private static final int DETAIL_ROWS = 3;
    private static final int MIN_CANVAS_SIZE = 60;
    private static final double MIN_GRID_ZOOM = 6;
    private static final float LINE_WIDTH = 1.5f;
    private static final BasicStroke SOLID = new BasicStroke(LINE_WIDTH);
    private static final BasicStroke DASHED = new BasicStroke(
            LINE_WIDTH, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10, new float[] { 5, 4 }, 0);
    private static final BasicStroke HALO_STROKE = new BasicStroke(3.5f);
    private static final Color HALO = new Color(255, 255, 255, 170); // separates the outlines from the ink
    /** Upper bound of the length of a dashed outline on the screen, because each dash takes time. */
    private static final double MAX_DASHED_LENGTH = 2e6;
    private static final IndexColorModel SHADES = createShades();

    /** Image that is ready to be painted. It has one byte for every pixel. */
    record Picture(Image source, BufferedImage pixels) {}

    /** Comparison with its pictures, which are created in the background because they can be large. */
    record Content(HintComparison comparison, List<Picture> pictures) {

        static Content of(HintComparison comparison) {
            return new Content(comparison, comparison.images().stream()
                    .map(image -> new Picture(image, toImage(image.mask()))).toList());
        }
    }

    private final List<Panel> panels = new ArrayList<>();
    private Content content; // null until there is one
    private boolean showsUnhinted = true;
    private boolean showsHinted = true;

    ComparisonView() {
        super(new GridLayout(0, IMAGE_COUNT, GAP, GAP));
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

    /** Selects whether the outline of the font is drawn on top of every image. */
    void setUnhintedVisible(boolean visible) {
        showsUnhinted = visible;
        repaint();
    }

    /** Selects whether the outline after hinting by this library is drawn on top of every image. */
    void setHintedVisible(boolean visible) {
        showsHinted = visible;
        repaint();
    }

    /** Uses the number of columns that gives the largest images. */
    @Override
    public void doLayout() {
        int textHeight = panels.getFirst().textHeight();
        int columns = canvasSize(IMAGE_COUNT, textHeight) >= canvasSize(2, textHeight) ? IMAGE_COUNT : 2;
        ((GridLayout) getLayout()).setColumns(columns);
        super.doLayout();
    }

    private int canvasSize(int columns, int textHeight) {
        int rows = IMAGE_COUNT / columns;
        return Math.min((getWidth() - GAP * (columns - 1)) / columns,
                (getHeight() - GAP * (rows - 1)) / rows - textHeight);
    }

    /** The current number of rows must not affect how small the view can become. */
    @Override
    public Dimension getMinimumSize() {
        return new Dimension(IMAGE_COUNT * MIN_CANVAS_SIZE + (IMAGE_COUNT - 1) * GAP,
                MIN_CANVAS_SIZE + panels.getFirst().textHeight());
    }

    /** Returns a sample of how lines look on the images. Dashed ones belong to the unhinted glyph. */
    static Icon lineSample(Color color, boolean isDashed) {
        return new Icon() {
            @Override
            public void paintIcon(Component component, Graphics graphics, int x, int y) {
                Graphics2D copy = (Graphics2D) graphics.create();
                Theme.setHints(copy);
                copy.setColor(color);
                copy.setStroke(isDashed ? DASHED : SOLID);
                double center = y + getIconHeight() / 2.0;
                copy.draw(new Line2D.Double(x, center, x + getIconWidth(), center));
                copy.dispose();
            }

            @Override
            public int getIconWidth() {
                return 23; // three dashes
            }

            @Override
            public int getIconHeight() {
                return 10;
            }
        };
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
        private final JLabel advance = Theme.label(" ", Theme.TEXT);
        private final JTextArea detail = ControlPanel.note(DETAIL_ROWS);
        private final Canvas canvas;

        private Panel(int index) {
            super(new BorderLayout(0, 4));
            this.index = index;
            canvas = new Canvas(index);
            setOpaque(false);
            title.setFont(Theme.font(Font.BOLD, 1));
            canvas.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
            advance.setIcon(lineSample(Overlay.ADVANCE.color, index == 0));
            JPanel header = new JPanel(new BorderLayout(0, 2));
            header.setOpaque(false);
            header.add(title);
            header.add(advance, BorderLayout.PAGE_END);
            add(header, BorderLayout.PAGE_START);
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

        private int textHeight() {
            return getPreferredSize().height - canvas.getPreferredSize().height;
        }

        private void update() {
            Image image = content == null ? null : content.pictures.get(index).source();
            title.setText(image == null ? " " : image.title());
            showAdvance(image);
            detail.setForeground(image != null && image.status() != Status.DRAWN ? Theme.WARNING : Theme.MUTED);
            detail.setText(image == null ? "" : image.detail());
            detail.setToolTipText(image == null ? null : image.detail());
            getAccessibleContext().setAccessibleName(title.getText());
            getAccessibleContext().setAccessibleDescription(
                    image == null ? null : advance.getText() + ". " + image.detail());
        }

        private void showAdvance(Image image) {
            String text = " ";
            String tooltip = null;
            if (image != null && image.advance().isEmpty()) {
                text = "Advance unknown";
            } else if (image != null) {
                text = String.format(Locale.US, "Advance %.2f px", image.advance().get());
                tooltip = "Advance width of this image. A dashed line shows the unhinted one.";
                Optional<Double> change = content.comparison.advanceChange(image);
                if (index > 0 && change.isPresent()) {
                    double rounded = Math.round(change.get() * 100) / 100.0 + 0.0; // The sum is never -0.
                    text += String.format(Locale.US, " (%+.2f)", rounded);
                    tooltip = String.format(Locale.US, "Advance width of this image, and its difference to the"
                                    + " unhinted %.2f px, which the dashed line shows",
                            content.comparison.unhintedAdvance().get());
                }
            }
            advance.setText(text);
            advance.setToolTipText(tooltip);
        }
    }

    private final class Canvas extends JComponent {

        private final int index;

        private Canvas(int index) {
            this.index = index;
            setPreferredSize(new Dimension(240, 240));
            setMinimumSize(new Dimension(MIN_CANVAS_SIZE, MIN_CANVAS_SIZE));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            boolean isFailed = content != null && content.pictures.get(index).source().status() == Status.FAILED;
            graphics.setColor(isFailed ? Theme.PANEL : Theme.PAPER);
            graphics.fillRect(0, 0, getWidth(), getHeight());
            if (content == null) {
                return;
            }
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                Insets insets = getInsets();
                copy.clipRect(insets.left, insets.top,
                        getWidth() - insets.left - insets.right, getHeight() - insets.top - insets.bottom);
                if (isFailed) {
                    paintPlaceholder(copy); // An empty image would look like a glyph without pixels.
                } else {
                    paintImage(copy);
                }
            } finally {
                copy.dispose();
            }
        }

        private void paintPlaceholder(Graphics2D graphics) {
            Theme.setHints(graphics);
            graphics.setFont(Theme.font(Font.PLAIN, 1));
            graphics.setColor(Theme.MUTED);
            String text = "No image";
            var metrics = graphics.getFontMetrics();
            graphics.drawString(text, (getWidth() - metrics.stringWidth(text)) / 2,
                    (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
        }

        private void paintImage(Graphics2D graphics) {
            HintComparison comparison = content.comparison;
            OutlineBounds area = comparison.area();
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
            if (index > 0) {
                paintAdvance(graphics, view, picture.source.advance(), SOLID);
            }
            paintAdvance(graphics, view, comparison.unhintedAdvance(), DASHED);
            paintOutlines(graphics, new AffineTransform(zoom, 0, 0, zoom, x, y));
        }

        private void paintAdvance(Graphics2D graphics, Viewport view, Optional<Double> advance, Stroke stroke) {
            if (advance.isPresent()) {
                double x = view.toScreenX(advance.get());
                graphics.setColor(Overlay.ADVANCE.color);
                graphics.setStroke(stroke);
                graphics.draw(new Line2D.Double(x, 0, x, getHeight()));
            }
        }

        /** Where both outlines are the same, the gaps between the dashes show the hinted one. */
        private void paintOutlines(Graphics2D graphics, AffineTransform transform) {
            Optional<Contours> hinted = content.comparison.hinted().filter(_ -> showsHinted);
            Optional<Contours> unhinted = content.comparison.unhinted().filter(_ -> showsUnhinted);
            Optional<Shape> solid = hinted.map(contours -> transform.createTransformedShape(contours.path()));
            Optional<Shape> dashed = unhinted.map(contours -> transform.createTransformedShape(contours.path()));
            graphics.setColor(HALO);
            graphics.setStroke(HALO_STROKE);
            solid.ifPresent(graphics::draw);
            dashed.ifPresent(graphics::draw);
            graphics.setColor(HINTED);
            graphics.setStroke(SOLID);
            solid.ifPresent(graphics::draw);
            graphics.setColor(UNHINTED);
            graphics.setStroke(unhinted.filter(contours -> canBeDashed(contours, transform.getScaleX())).isPresent()
                    ? DASHED : SOLID);
            dashed.ifPresent(graphics::draw);
        }

        private static boolean canBeDashed(Contours contours, double zoom) {
            OutlineBounds bounds = contours.bounds();
            double diagonal = Math.hypot(bounds.xMax() - bounds.xMin(), bounds.yMax() - bounds.yMin());
            return contours.pointCount() * diagonal * zoom <= MAX_DASHED_LENGTH;
        }
    }
}
