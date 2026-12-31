package com.zergatul.font.ttf;

import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Measurements of a line of text. They form one row, or two if there is not enough space.
 */
final class MeasurementBar extends JPanel {

    private static final int MIN_WIDTH_FOR_ONE_ROW = 760;

    private final List<JLabel> values = new ArrayList<>();
    private final JLabel advance = add(
            "Advance width",
            "Sum of the advance widths of all glyphs, their kerning, other adjustments and letter spacing");
    private final JLabel lineHeight = add("Line height", "Distance to the baseline of the next line");
    private final JLabel extents = add("Ascender / descender", "Distances from the baseline, positive up");
    private final JLabel logical = add("Logical bounds", "Advance width by the distance from ascender to descender");
    private final JLabel ink = add("Ink bounds", "Smallest box around the outlines where they are drawn");
    private final JLabel overhang = add("Ink beyond logical", "How far ink extends beyond the logical bounds");

    MeasurementBar() {
        setBackground(Theme.PANEL);
        arrange(1);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                arrange(getWidth() < MIN_WIDTH_FOR_ONE_ROW ? 2 : 1);
            }
        });
    }

    private void arrange(int rows) {
        if (!(getLayout() instanceof GridLayout grid) || grid.getRows() != rows) {
            setLayout(new GridLayout(rows, 0, 14, 6));
            revalidate();
        }
    }

    private JLabel add(String name, String description) {
        JLabel caption = Theme.label(name, Theme.MUTED);
        caption.setFont(Theme.font(Font.PLAIN, 0.92f));
        JLabel value = Theme.describe(Theme.label("–", Theme.TEXT), name, description);
        caption.setToolTipText(description);
        JPanel cell = new JPanel(new BorderLayout());
        cell.setOpaque(false);
        cell.add(caption, BorderLayout.PAGE_START);
        cell.add(value);
        add(cell);
        values.add(value);
        return value;
    }

    /** Shows the measurements, or dashes if the line is null. */
    void show(TextRender render) {
        if (render == null) {
            values.forEach(value -> {
                value.setText("–");
                value.setToolTipText(null);
            });
            return;
        }
        var metrics = render.line().line().font().lineMetrics();
        advance.setText(pixels(render.line().line().advanceWidth()));
        advance.setToolTipText(describeAdvance(render));
        lineHeight.setText(pixels(metrics.lineHeight()));
        lineHeight.setToolTipText("Distance to the baseline of the next line. Includes a line gap of "
                + pixels(metrics.lineGap()) + ".");
        extents.setText(String.format(Locale.US, "%.2f / %.2f px", metrics.ascender(), metrics.descender()));
        extents.setToolTipText("Distances from the baseline, positive up. Source: " + source(metrics.source()));
        PixelBounds box = render.logical();
        logical.setText(size(box));
        logical.setToolTipText(corners(box));
        ink.setText(render.ink().map(MeasurementBar::size).orElse("none"));
        ink.setToolTipText(render.ink().map(MeasurementBar::corners).orElse("There is nothing to draw"));
        overhang.setText(overhang(box, render.ink()));
        overhang.setToolTipText(overhang.getText());
    }

    /** Lists the parts of the advance width, where kerning, other features and letter spacing are separate. */
    static String describeAdvance(TextRender render) {
        boolean isKerned = render.adjustedGlyphs() > 0;
        boolean isPositioned = render.glyphs().stream().anyMatch(glyph -> glyph.positioning() != 0);
        double spacing = render.letterSpacing();
        if (!isKerned && !isPositioned && spacing == 0) {
            return "Sum of the advance widths, without any kerning";
        }
        double kerning = render.kerning();
        double positioning = render.positioning();
        List<String> parts = new ArrayList<>();
        parts.add("Sum of the advance widths "
                + pixels(render.line().line().advanceWidth() - kerning - positioning - spacing));
        if (isKerned) {
            parts.add("kerning " + pixels(kerning));
        }
        if (isPositioned) {
            parts.add("feature positioning " + pixels(positioning));
        }
        if (spacing != 0) {
            parts.add("letter spacing " + pixels(spacing));
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.getLast();
    }

    static String source(LineMetrics.Source source) {
        return switch (source) {
            case OS2_TYPOGRAPHIC -> "OS/2 typographic metrics";
            case HHEA -> "hhea";
            case OS2_WINDOWS -> "OS/2 Windows metrics";
            case EM_SQUARE -> "em square, because the font has no usable line metrics";
        };
    }

    /** Lists the sides where ink extends beyond the logical bounds by a visible amount. */
    static String overhang(PixelBounds logical, Optional<PixelBounds> ink) {
        if (ink.isEmpty()) {
            return "none";
        }
        double[] distances = {
                logical.left() - ink.get().left(), logical.top() - ink.get().top(),
                ink.get().right() - logical.right(), ink.get().bottom() - logical.bottom() };
        String[] sides = { "left", "top", "right", "bottom" };
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < sides.length; i++) {
            if (distances[i] >= 0.005) { // anything else would be shown as zero
                parts.add(String.format(Locale.US, "%s %.2f", sides[i], distances[i]));
            }
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    private static String pixels(double value) {
        return String.format(Locale.US, "%.2f px", value);
    }

    private static String size(PixelBounds box) {
        return String.format(Locale.US, "%.2f × %.2f px", box.right() - box.left(), box.bottom() - box.top());
    }

    private static String corners(PixelBounds box) {
        return String.format(Locale.US, "From %.2f, %.2f to %.2f, %.2f",
                box.left(), box.top(), box.right(), box.bottom());
    }
}
