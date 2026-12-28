package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TestFont.Axis;
import com.zergatul.font.ttf.TestFont.Instance;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.plaf.basic.BasicHTML;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VariationPanelTest {

    private static final Instance[] INSTANCES = {
            new Instance("Regular", 400, 100), new Instance("Bold", 700, 100), new Instance("Bold Narrow", 700, 50),
            new Instance("Strong", 700, 100) };

    private final List<List<Double>> changes = new ArrayList<>();
    private final AxisSelection selection = new AxisSelection();
    private final VariationPanel panel = new VariationPanel(selection, "", () -> changes.add(values()));
    private FontAxes axes;

    private List<Double> values() {
        return selection.values(axes);
    }

    private void show(TestFont font) throws FontFormatException {
        show(font.open().axes());
    }

    private void show(FontAxes axes) {
        this.axes = axes;
        panel.show(axes);
    }

    // Controls

    @Test
    void everyAxisHasItsOwnControls() throws FontFormatException {
        show(TestFont.variable());
        assertTrue(panel.isVisible());
        assertEquals(List.of(400.0, 100.0), values());
        assertEquals(2, all(panel, JSlider.class).size());
        assertNotNull(text("Weight (wght)"));
        assertNotNull(text("100 – 900"));
        assertNotNull(text("Width (wdth)"));
        assertEquals("Axis: Weight (wght), from 100 to 900, 400 by default", slider("Weight (wght)").getToolTipText());
        assertTrue(all(panel, JComboBox.class).isEmpty()); // The font has no names to choose from.

        slider("Weight (wght)").setValue(650);
        assertEquals(650.0, spinner("Weight (wght)").getValue());
        spinner("Width (wdth)").setValue(75.5);
        assertEquals(List.of(List.of(650.0, 100.0), List.of(650.0, 75.5)), changes);
        spinner("Width (wdth)").setValue(75.5); // no change
        assertEquals(2, changes.size());
    }

    @Test
    void valuesStayReadableAndExact() throws FontFormatException {
        show(TestFont.variable().axes(
                List.of(new Axis("wght", 0.1, 0.3, 1, false, null), TestFont.AXES.getLast()), new Instance("A", 0.7, 100)));
        assertNotNull(text("wght"));
        assertNotNull(text("0.1 – 1"));
        JSlider slider = slider("wght");
        slider.setValue(slider.getMinimum() + 1);
        assertEquals(0.101, spinner("wght").getValue());
        assertEquals(Fixed.toDouble(Fixed.of(0.101)), values().getFirst());
        choose(1);
        assertEquals(0.7, spinner("wght").getValue());
        assertEquals("A", instances().getSelectedItem().toString());
        spinner("wght").setValue(0.3);
        assertEquals("Default", instances().getSelectedItem().toString());
        assertFalse(button("Reset all axes").isEnabled());
    }

    @Test
    void resetsSingleAxesAndAllOfThem() throws FontFormatException {
        show(TestFont.variable());
        JButton weight = button("Reset Weight (wght)");
        JButton width = button("Reset Width (wdth)");
        JButton all = button("Reset all axes");
        assertFalse(weight.isEnabled() || width.isEnabled() || all.isEnabled());
        slider("Weight (wght)").setValue(900);
        assertTrue(weight.isEnabled() && !width.isEnabled() && all.isEnabled());
        slider("Width (wdth)").setValue(500);
        weight.doClick();
        assertEquals(List.of(400.0, 50.0), values());
        assertEquals(400, slider("Weight (wght)").getValue());
        assertTrue(!weight.isEnabled() && width.isEnabled() && all.isEnabled());
        slider("Weight (wght)").setValue(100);
        changes.clear();
        all.doClick();
        assertEquals(List.of(List.of(400.0, 100.0)), changes); // once for both axes
        assertFalse(weight.isEnabled() || width.isEnabled() || all.isEnabled());
    }

    @Test
    void namedInstancesSetAllAxesAtOnce() throws FontFormatException {
        show(TestFont.variable(INSTANCES));
        assertEquals("Regular (default)", shownInstance());
        choose(2);
        assertEquals(List.of(List.of(700.0, 50.0)), changes);
        assertEquals(700.0, spinner("Weight (wght)").getValue());
        assertEquals(500, slider("Width (wdth)").getValue()); // in steps of 0.1
        assertEquals("Bold Narrow", shownInstance());

        slider("Weight (wght)").setValue(701);
        assertNull(instances().getSelectedItem());
        assertEquals("Custom", shownInstance());
        slider("Weight (wght)").setValue(700);
        assertEquals("Bold Narrow", shownInstance());
        button("Reset Width (wdth)").doClick();
        assertEquals("Bold", shownInstance()); // the first one with these values

        // The chosen one stays selected, although the values are not different.
        changes.clear();
        choose(3);
        assertEquals("Strong", shownInstance());
        assertEquals(List.of(), changes);
        button("Reset all axes").doClick();
        assertEquals("Regular (default)", shownInstance());
    }

    @Test
    void axesWithoutARangeCannotBeMoved() throws FontFormatException {
        show(TestFont.variable().axes(List.of(TestFont.AXES.getFirst(), new Axis("wdth", 7, 7, 7, false, null))));
        assertTrue(slider("Weight (wght)").isEnabled());
        assertFalse(slider("wdth").isEnabled() || spinner("wdth").isEnabled());
        assertEquals(7.0, spinner("wdth").getValue());
    }

    /** Names come from the font, so they must neither be interpreted nor affect the layout. */
    @Test
    void namesAreShownAsPlainText() throws FontFormatException {
        String name = "<html><b>" + "Long ".repeat(200);
        show(TestFont.variable().axes(List.of(new Axis("wght", 0, 0, 1, true, name),
                new Axis("wght", 0, 0, 1, false, name)), new Instance(name, 1, 1)));
        JLabel first = text(name + " (wght, axis 1, hidden)");
        assertNotNull(first);
        assertNotNull(text(name + " (wght, axis 2)"));
        assertNull(first.getClientProperty(BasicHTML.propertyKey));
        assertFalse(first.getToolTipText().startsWith("<"));
        choose(1);
        JLabel label = renderInstance();
        assertEquals(name, label.getText());
        assertNull(label.getClientProperty(BasicHTML.propertyKey));
        assertTrue(panel.getPreferredSize().width <= 284, "" + panel.getPreferredSize()); // width of the side panel
    }

    @Test
    void thousandsOfAxesDoNotCreateThousandsOfControls() throws FontFormatException {
        int count = 5000;
        TestFont font = TestFont.variable().axes(Collections.nCopies(count, TestFont.AXES.getFirst()));
        font.cff2(new Cff2Builder(CharStrings.encode("")).store(
                Cff2Builder.store(count, new double[][] { new double[3 * count] }, new int[] { 0 })));
        show(font);
        assertEquals(count, values().size());
        assertEquals(VariationPanel.AXES_PER_PAGE, all(panel, JSlider.class).size());
        JComboBox<?> pages = all(panel, JComboBox.class).getFirst();
        JSlider first = all(panel, JSlider.class).getFirst();
        first.setValue(650);
        pages.setSelectedIndex(pages.getItemCount() - 1);
        first.setValue(800); // A change from a removed control must be ignored.
        all(panel, JSlider.class).getLast().setValue(700);
        pages.setSelectedIndex(0);
        assertEquals(650, all(panel, JSlider.class).getFirst().getValue());
        assertEquals(700.0, values().getLast());
        assertEquals(2, changes.size());
        button("Reset all axes").doClick();
        assertEquals(Collections.nCopies(count, 400.0), values());
    }

    // Fonts

    @Test
    void onlyAdjustableFontsHaveControls() throws FontFormatException {
        assertFalse(panel.isVisible());
        show(new TestFont());
        assertFalse(panel.isVisible());
        show(new TestFont().axes(TestFont.AXES, INSTANCES));
        assertTrue(panel.isVisible());
        assertEquals(1, all(panel, JTextArea.class).size());
        assertTrue(all(panel, JTextArea.class).getFirst().getText().startsWith("Only the default instance"));
        assertTrue(all(panel, JButton.class).isEmpty());
        assertTrue(all(panel, JSlider.class).isEmpty());
        assertTrue(all(panel, JComboBox.class).isEmpty());
        assertEquals(List.of(400.0, 100.0), values());
        show(TestFont.variable());
        assertEquals(2, all(panel, JSlider.class).size());
        show(new TestFont().cff("CFF2"));
        assertFalse(panel.isVisible());
        assertEquals(List.of(), values());
        assertEquals(List.of(), changes);
    }

    @Test
    void everyOpenFontKeepsItsValues() throws FontFormatException {
        FontAxes primary = TestFont.variable(INSTANCES).open().axes();
        FontAxes fallback = TestFont.variable(INSTANCES).open().axes();
        show(primary);
        choose(1);
        JSlider slider = slider("Weight (wght)");
        show(primary); // happens for every other glyph
        assertSame(slider, slider("Weight (wght)"));
        changes.clear();
        show(fallback);
        assertEquals(fallback.defaults(), values());
        assertEquals("Regular (default)", shownInstance());
        slider("Width (wdth)").setValue(600);
        show(primary);
        assertEquals(List.of(700.0, 100.0), values());
        assertEquals("Bold", shownInstance());
        assertEquals(700, slider("Weight (wght)").getValue());
        show(fallback);
        assertEquals(List.of(400.0, 60.0), values());
        assertEquals(1, changes.size()); // only the user's

        selection.reset();
        panel.refresh();
        assertEquals(1, changes.size());
        assertEquals(fallback.defaults(), values());
        show(primary);
        assertEquals(primary.defaults(), values());
    }

    /** A spinner commits its text when it loses the focus, which can happen after another font was opened. */
    @Test
    void controlsOfThePreviousFontHaveNoEffect() throws FontFormatException {
        show(TestFont.variable(INSTANCES));
        JSpinner weight = spinner("Weight (wght)");
        JButton reset = button("Reset Weight (wght)");
        JComboBox<?> instances = instances();
        for (TestFont next : List.of(TestFont.variable(INSTANCES), new TestFont())) {
            show(next);
            List<Double> expected = values();
            weight.setValue(weight.getValue().equals(900.0) ? 300.0 : 900.0);
            instances.setSelectedIndex((instances.getSelectedIndex() + 1) % 3);
            reset.setEnabled(true);
            reset.doClick();
            assertEquals(expected, values());
        }
        assertEquals(List.of(), changes);
    }

    // Layout

    @Test
    void changesNeitherResizeNorScrollTheSidePanel() throws Exception {
        ViewerFont font = TestFont.variable(INSTANCES).open();
        ControlPanel[] controls = new ControlPanel[1];
        JScrollPane[] side = new JScrollPane[1];
        SwingUtilities.invokeAndWait(() -> {
            controls[0] = new ControlPanel(new ControlPanelTest().new Listener());
            controls[0].showSelection(font, font.selectGlyph(1));
            side[0] = new JScrollPane(controls[0], ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            side[0].setSize(316, 300);
        });
        for (int i = 0; i < 5; i++) { // Notes need several passes to find their height.
            SwingUtilities.invokeAndWait(() -> layOut(side[0]));
        }
        Point position = new Point(0, 150);
        int[] height = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            side[0].getViewport().setViewPosition(position);
            height[0] = controls[0].getPreferredSize().height;
        });
        List<Runnable> actions = List.of(
                () -> slider(controls[0], "Weight (wght)").setValue(900),
                () -> slider(controls[0], "Width (wdth)").setValue(500),
                () -> all(controls[0], JComboBox.class).getFirst().setSelectedIndex(1),
                () -> button(controls[0], "Reset all axes").doClick(),
                () -> controls[0].showSelection(font, font.selectGlyph(1)));
        for (Runnable action : actions) {
            SwingUtilities.invokeAndWait(() -> {
                action.run();
                layOut(side[0]);
            });
            // Scroll requests are queued.
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(position, side[0].getViewport().getViewPosition());
                assertEquals(height[0], controls[0].getPreferredSize().height);
            });
        }
    }

    /** Without a window, nothing lays out components on its own. */
    static void layOut(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested && child.isVisible()) {
                layOut(nested);
            }
        }
    }

    // Helpers

    private void choose(int index) {
        instances().setSelectedIndex(index);
    }

    private JComboBox<?> instances() {
        return all(panel, JComboBox.class).getFirst();
    }

    private String shownInstance() {
        return renderInstance().getText();
    }

    @SuppressWarnings("unchecked")
    private JLabel renderInstance() {
        JComboBox<Object> box = (JComboBox<Object>) instances();
        return (JLabel) box.getRenderer().getListCellRendererComponent(
                new JList<>(), box.getSelectedItem(), -1, false, false);
    }

    private JLabel text(String text) {
        return all(panel, JLabel.class).stream()
                .filter(label -> text.equals(label.getText())).findFirst().orElse(null);
    }

    private JSlider slider(String name) {
        return slider(panel, name);
    }

    static JSlider slider(Container container, String name) {
        return named(container, JSlider.class, name + " slider");
    }

    private JSpinner spinner(String name) {
        return named(panel, JSpinner.class, name);
    }

    private JButton button(String name) {
        return button(panel, name);
    }

    static JButton button(Container container, String name) {
        return named(container, JButton.class, name);
    }

    private static <T extends Component> T named(Container container, Class<T> type, String name) {
        return all(container, type).stream()
                .filter(component -> name.equals(component.getAccessibleContext().getAccessibleName()))
                .findFirst().orElseThrow();
    }

    /** Returns all components of a type in their order, except for the parts of combo boxes and spinners. */
    static <T extends Component> List<T> all(Container container, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                result.add(type.cast(component));
            } else if (component instanceof Container child
                    && !(component instanceof JComboBox<?> || component instanceof JSpinner)) {
                result.addAll(all(child, type));
            }
        }
        return result;
    }
}
