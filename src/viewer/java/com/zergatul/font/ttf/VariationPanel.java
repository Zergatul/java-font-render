package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Controls for the axes of a variable font. It is only visible for such a font, and explains why there are no controls
 * if its axes cannot be changed.
 *
 * <p>The controls are only created again for another font or group of axes. Values never change their size.
 * The panel remembers the values of every font as long as it is open, for example while a glyph of the fallback font is
 * shown.
 */
final class VariationPanel extends JPanel {

    /** Space above the panel. It is a part of it, because there should be none if the panel is hidden. */
    static final int GAP = 14;

    /** Build only one group at a time, since a font can declare thousands of axes. */
    static final int AXES_PER_PAGE = 16;

    private final Runnable onChange;
    private final Map<FontAxes, List<Double>> remembered = new WeakHashMap<>(); // unless they are the defaults
    private final JButton resetAll = resetButton("Reset all axes", "Go back to the default value of every axis");
    private FontAxes axes; // null until there is a font
    private List<Double> values = List.of();
    private List<AxisRow> rows = List.of();
    private JComboBox<FontAxes.Instance> instances; // null if the font has none to choose from
    private boolean updating;

    /** @param onChange called once after the user has changed any number of values */
    VariationPanel(Runnable onChange) {
        super(new GridBagLayout());
        this.onChange = onChange;
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(GAP, 0, 0, 0));
        setVisible(false);
        resetAll.addActionListener(_ -> select(axes.defaults()));
    }

    /** Returns the selected value for each axis of the font that is shown. */
    List<Double> values() {
        return values;
    }

    /** Shows the axes of a font with the values that were selected for it before. */
    void show(FontAxes axes) {
        if (this.axes == axes) {
            return;
        }
        this.axes = axes;
        removeAll();
        rows = List.of(); // Controls that are removed while they have the focus can still report a last change.
        instances = null;
        if (axes.isAdjustable()) {
            addControls();
        } else if (axes.isVariable()) {
            add(ControlPanel.header("VARIATIONS", null), 0);
            addNote(axes.explanation(), 3);
        }
        setVisible(axes.isVariable());
        showValues(remembered.getOrDefault(axes, axes.defaults()));
        revalidate();
        repaint();
    }

    /** Selects the default instance of all fonts without reporting it as a change. */
    void reset() {
        remembered.clear();
        if (axes != null) {
            showValues(axes.defaults());
        }
    }

    private void select(List<Double> values) {
        if (!values.equals(this.values)) {
            if (values.equals(axes.defaults())) {
                remembered.remove(axes);
            } else {
                remembered.put(axes, values);
            }
            showValues(values);
            onChange.run();
        }
    }

    private void showValues(List<Double> values) {
        this.values = values;
        updating = true;
        for (AxisRow row : rows) {
            row.control.setValue(FontAxes.shortest(values.get(row.index)));
            row.reset.setEnabled(!values.get(row.index).equals(axes.defaults().get(row.index)));
        }
        resetAll.setEnabled(axes != null && !values.equals(axes.defaults()));
        // Several instances can have the same values. Keep the chosen one.
        if (instances != null && !(instances.getSelectedItem() instanceof FontAxes.Instance selected
                && selected.values().equals(values))) {
            instances.setSelectedItem(axes.instances().stream()
                    .filter(instance -> instance.values().equals(values)).findFirst().orElse(null));
        }
        updating = false;
    }

    // Layout

    private void addControls() {
        add(ControlPanel.header("VARIATIONS", resetAll), 0);
        if (!axes.instances().isEmpty()) {
            instances = new JComboBox<>(
                    new DefaultComboBoxModel<>(axes.instances().toArray(FontAxes.Instance[]::new)));
            Theme.describe(instances, "Named instance", "Design that the font has a name for. It sets all axes");
            instances.setRenderer(new InstanceRenderer());
            // Do not measure all names, which can be long and numerous.
            instances.setPrototypeDisplayValue(new FontAxes.Instance(0, "Default", List.of()));
            JComboBox<FontAxes.Instance> choice = instances;
            instances.addActionListener(_ -> {
                if (!updating && choice == instances
                        && choice.getSelectedItem() instanceof FontAxes.Instance instance) {
                    select(instance.values());
                }
            });
            add(instances, 6);
        }
        JPanel controls = new JPanel(new GridLayout(0, 1, 0, 6));
        controls.setOpaque(false);
        int count = axes.axes().size();
        if (count > AXES_PER_PAGE) {
            JComboBox<String> pages = Theme.describe(new JComboBox<>(), "Axis group", "Choose the axes to adjust");
            for (int first = 0; first < count; first += AXES_PER_PAGE) {
                pages.addItem("Axes " + (first + 1) + "–" + Math.min(count, first + AXES_PER_PAGE) + " of " + count);
            }
            pages.addActionListener(_ -> {
                if (pages.getParent() == this && pages.getSelectedIndex() >= 0) {
                    showRows(controls, pages.getSelectedIndex() * AXES_PER_PAGE);
                    showValues(values);
                }
            });
            add(pages, 6);
        }
        showRows(controls, 0);
        add(controls, 8);
        addNote("Only the outline changes. Metrics and text lines use the default instance.", 2);
    }

    private void showRows(JPanel controls, int first) {
        rows = List.of();
        controls.removeAll();
        List<AxisRow> visible = new ArrayList<>();
        for (int i = first; i < Math.min(axes.axes().size(), first + AXES_PER_PAGE); i++) {
            AxisRow row = new AxisRow(i);
            visible.add(row);
            controls.add(row);
        }
        rows = List.copyOf(visible);
        controls.revalidate();
        controls.repaint();
    }

    private void addNote(String text, int rows) {
        JTextArea note = ControlPanel.note(rows);
        note.setForeground(Theme.MUTED);
        note.setText(text);
        add(note, 6);
    }

    private void add(JComponent component, int gap) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.insets = new Insets(gap, 0, 0, 0);
        add(component, constraints);
    }

    private static JButton resetButton(String name, String tooltip) {
        JButton button = Theme.describe(new JButton("Reset"), name, tooltip);
        button.setMargin(new Insets(0, 6, 0, 6));
        return button;
    }

    /** Name, range and value of a single axis. */
    private final class AxisRow extends JPanel {

        private final int index;
        private final SliderSpinner control;
        private final JButton reset;

        AxisRow(int index) {
            super(new BorderLayout(0, 2));
            this.index = index;
            setOpaque(false);
            VariationAxis axis = axes.axes().get(index);
            boolean isUnique = axes.axes().stream().filter(other -> other.tag().equals(axis.tag())).count() == 1;
            String details = axis.tag() + (isUnique ? "" : ", axis " + (index + 1)) + (axis.hidden() ? ", hidden" : "");
            String name = axis.name().map(text -> text + " (" + details + ")").orElse(details);
            String range = format(axis.minValue()) + " – " + format(axis.maxValue());
            // The name can be any string from the font, so it must not be at the start.
            String tooltip = "Axis: " + name + ", from " + format(axis.minValue()) + " to " + format(axis.maxValue())
                    + ", " + format(axis.defaultValue()) + " by default"
                    + (axis.hidden() ? ". The font asks other applications not to show it" : "");

            JLabel label = Theme.label("", Theme.TEXT);
            label.putClientProperty("html.disable", Boolean.TRUE);
            label.setText(name);
            label.setToolTipText(tooltip);
            // Long names are cut off instead of making the side panel too wide for its layout.
            label.setPreferredSize(new Dimension(60, label.getPreferredSize().height));
            reset = resetButton("Reset " + name, "Go back to the default value " + format(axis.defaultValue()));
            reset.addActionListener(_ -> changed(axis.defaultValue()));
            JPanel actions = new JPanel(new BorderLayout(8, 0));
            actions.setOpaque(false);
            actions.add(Theme.label(range, Theme.MUTED));
            actions.add(reset, BorderLayout.LINE_END);
            JPanel header = new JPanel(new BorderLayout(8, 0));
            header.setOpaque(false);
            header.add(label);
            header.add(actions, BorderLayout.LINE_END);
            add(header, BorderLayout.PAGE_START);

            control = SliderSpinner.ofRange(name, tooltip, FontAxes.shortest(axis.minValue()),
                    FontAxes.shortest(axis.maxValue()), this::moved);
            control.setEnabled(axis.minValue() < axis.maxValue());
            add(control);
        }

        private void moved() {
            changed(control.value());
        }

        private void changed(double value) {
            if (!updating && rows.contains(this)) {
                select(axes.with(values, index, value));
            }
        }

        private static String format(double value) {
            return ControlPanel.formatPixels(FontAxes.shortest(value));
        }
    }

    private static final class InstanceRenderer extends DefaultListCellRenderer {

        InstanceRenderer() {
            putClientProperty("html.disable", Boolean.TRUE); // The name can be any string from the font.
        }

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focused) {
            return super.getListCellRendererComponent(
                    list, value == null ? "Custom" : value.toString(), index, selected, focused);
        }
    }
}
