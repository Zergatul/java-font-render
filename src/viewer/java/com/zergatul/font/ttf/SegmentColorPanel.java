package com.zergatul.font.ttf;

import javax.swing.JButton;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Colors for the segments of a line. They apply in turn, so that a few of them are enough for any number of segments.
 */
final class SegmentColorPanel extends JPanel {

    static final List<Color> DEFAULT_COLORS = List.of(
            new Color(0xC62828), new Color(0x1D66D6), new Color(0x1E7E34),
            new Color(0xB35C00), new Color(0x7A3FD1), new Color(0x00747A));

    private final Runnable onChange;
    private final List<JButton> buttons = new ArrayList<>();
    private List<Color> colors = DEFAULT_COLORS;

    /**
     * @param onRequest receives the index of a color that the user wants to choose
     * @param onChange  called after any change of the colors
     */
    SegmentColorPanel(IntConsumer onRequest, Runnable onChange) {
        super(new BorderLayout(0, 4));
        this.onChange = onChange;
        setOpaque(false);
        JPanel row = new JPanel(new GridLayout(1, 0, 4, 0));
        row.setOpaque(false);
        for (int i = 0; i < DEFAULT_COLORS.size(); i++) {
            int index = i;
            JButton button = Theme.describe(new JButton(), "Color of segment " + (i + 1),
                    "Color of segment " + (i + 1) + " and of every " + DEFAULT_COLORS.size() + "th one after it");
            button.setMargin(new Insets(4, 0, 4, 0));
            button.addActionListener(_ -> onRequest.accept(index));
            buttons.add(button);
            row.add(button);
        }
        JButton shift = Theme.describe(new JButton("Shift colors"), "Shift segment colors",
                "Give every segment the color of the next one. The line is not laid out again");
        shift.setMargin(new Insets(2, 8, 2, 8));
        shift.addActionListener(_ -> {
            List<Color> shifted = new ArrayList<>(colors.subList(1, colors.size()));
            shifted.add(colors.getFirst());
            setColors(shifted);
        });
        add(row);
        add(shift, BorderLayout.PAGE_END);
        showColors();
    }

    List<Color> colors() {
        return colors;
    }

    void setColor(int index, Color color) {
        List<Color> changed = new ArrayList<>(colors);
        changed.set(index, color);
        setColors(changed);
    }

    void reset() {
        setColors(DEFAULT_COLORS);
    }

    private void setColors(List<Color> colors) {
        this.colors = List.copyOf(colors);
        showColors();
        onChange.run();
    }

    private void showColors() {
        for (int i = 0; i < buttons.size(); i++) {
            buttons.get(i).setIcon(new ControlPanel.Swatch(colors.get(i)));
        }
    }
}
