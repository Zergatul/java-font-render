package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TestFont.Instance;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.Set;

import static com.zergatul.font.ttf.VariationPanelTest.all;
import static com.zergatul.font.ttf.VariationPanelTest.button;
import static com.zergatul.font.ttf.VariationPanelTest.slider;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines of variable fonts, from the controls of both fonts to the canvas. The primary font has "a", "b" and "c", and
 * the fallback has "x", "y" and "z" for the same glyphs, see {@link TestFont#variable}.
 */
class VariableLineTest {

    private static final RenderSettings SETTINGS = new RenderSettings(100, 4, 1, 1, 0, 0); // 10 units per pixel
    private static final List<Double> DEFAULT = List.of(400.0, 100.0);
    private static final List<Double> BOLD = List.of(900.0, 100.0);
    private static final List<Double> LIGHT = List.of(100.0, 100.0);
    private static final String WEIGHT = "Weight (wght)";
    private static final String FALLBACK_WEIGHT = "Fallback: Weight (wght)";

    private final ControlPanel panel = new ControlPanel(new ControlPanelTest().new Listener());
    private final ViewerFont font = TestFont.variable(new Instance("Bold", 900, 100)).hvar(false).open();
    private final ViewerFont fallback =
            TestFont.variable(new Instance("Light", 100, 100)).map('x', 'z', 1).hvar(false).open();

    VariableLineTest() throws FontFormatException {}

    // Rendering

    @Test
    void everyRunUsesTheInstanceOfItsFont() throws FontFormatException {
        for (List<Double> values : List.of(DEFAULT, BOLD)) {
            for (List<Double> other : List.of(DEFAULT, BOLD, LIGHT)) {
                TextRender render = render(values, other, "axax");
                double width = values == BOLD ? 20 : 10;
                double advance = values == BOLD ? 75 : 60;
                double otherWidth = other == BOLD ? 20 : other == LIGHT ? 6 : 10;
                double otherAdvance = other == BOLD ? 75 : 60;
                double pair = advance + otherAdvance;
                double[] starts = { 0, advance, pair, pair + advance };
                for (int i = 0; i < 4; i++) {
                    double size = i % 2 == 0 ? width : otherWidth;
                    assertEquals(new PixelBounds(starts[i], -20, starts[i] + size, 0), render.inkOf(i).orElseThrow());
                    assertEquals(i % 2 != 0, render.isFallback(render.glyphs().get(i)));
                    int end = (int) (starts[i] + size);
                    assertEquals(OptionalInt.of(255), TextRenderTest.coverageAt(render, end - 1, -10));
                    assertNotEquals(OptionalInt.of(255), TextRenderTest.coverageAt(render, end, -10));
                }
                assertEquals(2 * pair, render.logical().right(), 1e-9);
                assertSame(render.shapes().get(0), render.shapes().get(2));
                assertSame(render.shapes().get(1), render.shapes().get(3));
                assertEquals(render.line().inkBounds(), render.ink());
            }
        }
    }

    @Test
    void glyphAndLineHaveTheSameDesign() throws FontFormatException {
        for (List<Double> values : List.of(DEFAULT, BOLD, LIGHT, List.of(650.0, 75.0))) {
            GlyphRender glyph = font.render(font.selectCodePoint('a'), values, SETTINGS);
            TextRender line = render(values, DEFAULT, "a");
            assertArrayEquals(glyph.placed().mask().coverage(), trimmed(line, glyph.placed()));
            assertEquals(glyph.glyph().metrics().orElseThrow().advanceWidth(),
                    line.glyphs().getFirst().glyph().advanceWidth());
        }
    }

    /** Returns the part of the line that the mask of the glyph covers. */
    private static byte[] trimmed(TextRender line, PlacedMask glyph) {
        int width = glyph.mask().width();
        byte[] coverage = new byte[glyph.mask().coverage().length];
        for (int i = 0; i < coverage.length; i++) {
            coverage[i] = (byte) TextRenderTest.coverageAt(
                    line, glyph.left() + i % width, glyph.top() + i / width).orElse(0);
        }
        return coverage;
    }

    /** Glyph 3 is malformed at the greatest weight. */
    @Test
    void malformedInstancesDoNotAffectOthers() throws FontFormatException {
        for (int i = 0; i < 2; i++) {
            assertEquals(4, render(DEFAULT, DEFAULT, "acxz").glyphs().size());
            String message = assertThrows(
                    FontFormatException.class, () -> render(BOLD, DEFAULT, "acxz")).getMessage();
            assertTrue(message.startsWith("c U+0063 uses glyph 3: "), message);
            message = assertThrows(FontFormatException.class, () -> render(DEFAULT, BOLD, "acxz")).getMessage();
            assertTrue(message.startsWith("z U+007A from the fallback font uses glyph 3: "), message);
            assertEquals(2, render(BOLD, BOLD, "ax").glyphs().size());
        }
    }

    // Controls

    @Test
    void bothFontsHaveTheirOwnControls() {
        showBoth();
        assertTrue(isShown(slider(panel, WEIGHT)));
        assertTrue(isShown(slider(panel, FALLBACK_WEIGHT)));
        slider(panel, FALLBACK_WEIGHT).setValue(900);
        assertValues(DEFAULT, BOLD);
        slider(panel, WEIGHT).setValue(100);
        assertValues(LIGHT, BOLD);
        List<JComboBox<?>> instances = instances();
        assertEquals(List.of("Named instance", "Fallback: Named instance"),
                instances.stream().map(box -> box.getAccessibleContext().getAccessibleName()).toList());
        instances.getLast().setSelectedIndex(1);
        assertValues(LIGHT, LIGHT);
        instances.getFirst().setSelectedIndex(1);
        assertValues(BOLD, LIGHT);

        button(panel, "Fallback: Reset " + WEIGHT).doClick();
        assertValues(BOLD, DEFAULT);
        slider(panel, FALLBACK_WEIGHT).setValue(650);
        button(panel, "Reset all axes").doClick();
        assertValues(DEFAULT, List.of(650.0, 100.0));
        slider(panel, WEIGHT).setValue(900);
        button(panel, "Fallback: Reset all axes").doClick();
        assertValues(BOLD, DEFAULT);
        slider(panel, FALLBACK_WEIGHT).setValue(900);
        panel.reset(); // together with all other parameters
        assertValues(DEFAULT, DEFAULT);
    }

    /** Assistive tools and tests have to tell the controls of both fonts apart. */
    @Test
    void namesOfTheControlsAreUnique() {
        showBoth();
        Set<String> names = new HashSet<>();
        for (VariationPanel variations : all(panel, VariationPanel.class)) {
            for (Component component : all(variations, Component.class)) {
                if (component instanceof Container container) {
                    collectNames(container, names);
                }
            }
        }
        assertTrue(names.containsAll(List.of(WEIGHT, FALLBACK_WEIGHT)), names.toString());
    }

    private static void collectNames(Container container, Set<String> names) {
        if (container instanceof JSlider || container instanceof JSpinner || container instanceof JComboBox<?>
                || container instanceof JButton) {
            String name = container.getAccessibleContext().getAccessibleName();
            assertTrue(names.add(name), name);
            return;
        }
        for (Component child : container.getComponents()) {
            if (child instanceof Container nested) {
                collectNames(nested, names);
            }
        }
    }

    /** A glyph of the fallback can be opened on its own. The main controls then belong to the same font. */
    @Test
    void inspectingTheFallbackSharesItsValues() {
        showBoth();
        slider(panel, WEIGHT).setValue(100);
        slider(panel, FALLBACK_WEIGHT).setValue(900);

        panel.showSelection(fallback, fallback.selectCodePoint('x'));
        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown(slider(panel, FALLBACK_WEIGHT)));
        assertEquals(900, slider(panel, WEIGHT).getValue());
        slider(panel, WEIGHT).setValue(650);
        assertEquals(List.of(650.0, 100.0), panel.axisValues(fallback));
        assertEquals(LIGHT, panel.axisValues(font));

        panel.showSelection(font, font.selectCodePoint('a'));
        panel.setMode(ViewMode.TEXT);
        assertValues(LIGHT, List.of(650.0, 100.0));
    }

    @Test
    void controlsFollowTheFallback() throws FontFormatException {
        showBoth();
        slider(panel, FALLBACK_WEIGHT).setValue(900);
        VariationPanel variations = all(panel, VariationPanel.class).getLast();

        panel.showFallbackOpening("other.otf"); // The current one stays in use until then.
        assertTrue(isShown(variations));
        panel.showFallback(Optional.of(fallback));
        assertValues(DEFAULT, BOLD);

        panel.showFallback(Optional.of(new TestFont().open()));
        assertFalse(variations.isVisible());
        panel.showFallback(Optional.of(new TestFont().axes(TestFont.AXES).open()));
        assertTrue(variations.isVisible());
        assertEquals(List.of(), all(variations, JSlider.class));
        assertNotNull(all(variations, JLabel.class).stream()
                .filter(label -> label.getText().equals("FALLBACK VARIATIONS")).findFirst().orElse(null));
        panel.showFallback(Optional.empty());
        assertFalse(variations.isVisible());
        assertEquals(0, variations.getComponentCount());

        ViewerFont next = TestFont.variable().map('x', 'z', 1).open();
        panel.showFallback(Optional.of(next));
        assertEquals(DEFAULT, panel.axisValues(next));
        assertEquals(400, slider(panel, FALLBACK_WEIGHT).getValue());
        assertEquals(DEFAULT, panel.axisValues(font));
    }

    @Test
    void oneFontCanBeStatic() throws FontFormatException {
        ViewerFont fixed = new TestFont().map('p', 'p', 2).open();
        panel.setMode(ViewMode.TEXT);
        panel.showSelection(fixed, fixed.initialSelection());
        panel.showFallback(Optional.of(fallback));
        assertFalse(all(panel, VariationPanel.class).getFirst().isVisible());
        slider(panel, FALLBACK_WEIGHT).setValue(900);
        TextRender render = TextRender.create(design(fixed), Optional.of(design(fallback)), "px", SETTINGS);
        assertEquals(20, width(render, 1));
        assertEquals(50, width(render, 0));
    }

    @Test
    void explainsDefaultAdvances() throws FontFormatException {
        ViewerFont withoutMetrics = TestFont.variable().open();
        for (List<Double> values : List.of(DEFAULT, BOLD)) {
            TextRender render = TextRender.create(
                    new FontDesign(withoutMetrics, values), Optional.empty(), "a", SETTINGS);
            panel.showLineGlyph(render, OptionalInt.of(0));
            JLabel advance = all(panel, JLabel.class).stream()
                    .filter(label -> label.getText().startsWith("60 px")).findFirst().orElseThrow();
            assertEquals(values == BOLD ? "60 px  (600 units, default)" : "60 px  (600 units)",
                    advance.getText());
            assertEquals(values == BOLD, advance.getToolTipText().endsWith(
                    " It does not follow the axes: the font has no 'HVAR' table."), advance.getToolTipText());
        }
        panel.showLineGlyph(render(BOLD, DEFAULT, "a"), OptionalInt.of(0));
        assertTrue(all(panel, JLabel.class).stream()
                .anyMatch(label -> label.getText().equals("75 px  (750 units)")));
    }

    /** The controls must not move under the pointer, in particular those that are below other ones. */
    @Test
    void changesNeitherResizeNorScrollTheSidePanel() throws Exception {
        JScrollPane[] side = new JScrollPane[1];
        SwingUtilities.invokeAndWait(() -> {
            showBoth();
            showLine();
            side[0] = new JScrollPane(panel, ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            side[0].setSize(316, 300);
        });
        for (int i = 0; i < 5; i++) { // Notes need several passes to find their height.
            SwingUtilities.invokeAndWait(() -> VariationPanelTest.layOut(side[0]));
        }
        List<VariationPanel> variations = all(panel, VariationPanel.class);
        for (VariationPanel visible : variations) {
            Point position = new Point(0, visible.getParent().getY());
            int[] height = new int[1];
            SwingUtilities.invokeAndWait(() -> {
                side[0].getViewport().setViewPosition(position);
                height[0] = panel.getPreferredSize().height;
            });
            List<Integer> tops = variations.stream().map(row -> row.getParent().getY()).toList();
            for (Runnable action : List.<Runnable>of(
                    () -> slider(panel, WEIGHT).setValue(900),
                    () -> slider(panel, FALLBACK_WEIGHT).setValue(100),
                    () -> instances().getLast().setSelectedIndex(1),
                    () -> button(panel, "Reset all axes").doClick(),
                    () -> button(panel, "Fallback: Reset all axes").doClick())) {
                SwingUtilities.invokeAndWait(() -> {
                    action.run();
                    showLine();
                    VariationPanelTest.layOut(side[0]);
                });
                // Scroll requests are queued.
                SwingUtilities.invokeAndWait(() -> {
                    assertEquals(position, side[0].getViewport().getViewPosition());
                    assertEquals(tops, variations.stream().map(row -> row.getParent().getY()).toList());
                    assertEquals(height[0], panel.getPreferredSize().height);
                });
            }
        }
    }

    private void showLine() {
        try {
            panel.showLineGlyph(TextRender.create(
                    design(font), Optional.of(design(fallback)), "axb", SETTINGS), OptionalInt.of(1));
        } catch (FontFormatException e) {
            fail(e);
        }
    }

    // View

    @Test
    void fittedViewOnlyChangesIfTheLineDoesNotFitAnymore() throws FontFormatException {
        GlyphCanvas canvas = VariableGlyphTest.canvas();
        String text = "aaaaaaaax";
        canvas.show(scene(DEFAULT, DEFAULT, text));
        Viewport fitted = canvas.viewport();
        for (List<Double> other : List.of(LIGHT, List.of(400.0, 50.0), DEFAULT)) {
            canvas.show(scene(DEFAULT, other, text));
            assertEquals(fitted, canvas.viewport());
            assertTrue(canvas.isFitting());
            canvas.clear("This text cannot be shown"); // An instance in between can be malformed.
        }
        TextScene wide = scene(BOLD, DEFAULT, text);
        canvas.show(wide);
        assertEquals(wide.fit(500, 400), canvas.viewport());
        assertNotEquals(fitted, canvas.viewport());
        assertTrue(canvas.isFitting());
        canvas.show(scene(DEFAULT, DEFAULT, text)); // It is smaller now, but moving the axis back and forth is calm.
        assertEquals(wide.fit(500, 400), canvas.viewport());

        TextScene other = scene(DEFAULT, DEFAULT, "ax");
        canvas.show(other);
        assertEquals(other.fit(500, 400), canvas.viewport());
    }

    @Test
    void movedViewStays() throws FontFormatException {
        GlyphCanvas canvas = VariableGlyphTest.canvas();
        canvas.show(scene(DEFAULT, DEFAULT, "ax"));
        canvas.zoomTo(canvas.zoom() * 3);
        canvas.showArea(new PixelBounds(2, -7, 9, 1));
        Viewport moved = canvas.viewport();
        for (List<Double> values : List.of(BOLD, LIGHT, DEFAULT)) {
            canvas.show(scene(values, BOLD, "ax"));
            assertEquals(moved, canvas.viewport());
            assertFalse(canvas.isFitting());
        }
    }

    // Rendering in the background

    @Test
    void fastChangesEndWithTheLatestInstances() {
        showBoth();
        Queue<Runnable> worker = new ArrayDeque<>();
        Queue<Runnable> delivery = new ArrayDeque<>();
        LatestTask tasks = new LatestTask(worker::add, delivery::add);
        List<List<Double>> widths = new ArrayList<>();
        ViewerFont[] shown = { fallback };
        Runnable request = () -> {
            FontDesign primary = design(font);
            Optional<FontDesign> other = Optional.of(design(fallback));
            tasks.submit(() -> shown[0] == fallback, () -> TextRender.create(primary, other, "ax", SETTINGS),
                    render -> widths.add(List.of(width(render, 0), width(render, 1))), e -> fail(e));
        };
        for (int value : new int[] { 100, 900, 400, 650 }) {
            slider(panel, WEIGHT).setValue(value);
            request.run();
            slider(panel, FALLBACK_WEIGHT).setValue(1000 - value);
            request.run();
        }
        // A request that is already waiting does not follow the controls.
        slider(panel, FALLBACK_WEIGHT).setValue(900);
        worker.remove().run();
        assertTrue(worker.isEmpty());
        delivery.remove().run();
        assertTrue(delivery.isEmpty());
        assertEquals(1, widths.size());
        assertEquals(15, widths.getFirst().getFirst(), 1e-9);
        assertEquals(10 - 4 * 50 / 300.0, widths.getFirst().getLast(), 1e-3); // 350 is between 100 and 400

        // Results with a fallback that was replaced in the meantime are dropped.
        request.run();
        worker.remove().run();
        shown[0] = null;
        delivery.remove().run();
        assertEquals(1, widths.size());
    }

    // Helpers

    private void showBoth() {
        panel.setMode(ViewMode.TEXT);
        panel.showSelection(font, font.selectCodePoint('a'));
        panel.showFallback(Optional.of(fallback));
    }

    private FontDesign design(ViewerFont font) {
        return new FontDesign(font, panel.axisValues(font));
    }

    private void assertValues(List<Double> expected, List<Double> expectedFallback) {
        assertEquals(expected, panel.axisValues(font));
        assertEquals(expectedFallback, panel.axisValues(fallback));
        assertEquals(Math.round(expected.getFirst()), slider(panel, WEIGHT).getValue());
        assertEquals(Math.round(expectedFallback.getFirst()), slider(panel, FALLBACK_WEIGHT).getValue());
    }

    private List<JComboBox<?>> instances() {
        List<JComboBox<?>> result = new ArrayList<>();
        for (VariationPanel variations : all(panel, VariationPanel.class)) {
            result.add(all(variations, JComboBox.class).getFirst());
        }
        return result;
    }

    private boolean isShown(Component component) {
        for (Component current = component; current != panel; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private TextRender render(List<Double> values, List<Double> fallbackValues, String text)
            throws FontFormatException {
        return TextRender.create(new FontDesign(font, values),
                Optional.of(new FontDesign(fallback, fallbackValues)), text, SETTINGS);
    }

    private TextScene scene(List<Double> values, List<Double> fallbackValues, String text)
            throws FontFormatException {
        return new TextScene(render(values, fallbackValues, text), LineBackground.OFF, OptionalInt.empty());
    }

    private static double width(TextRender render, int index) {
        PixelBounds ink = render.inkOf(index).orElseThrow();
        return ink.right() - ink.left();
    }
}
