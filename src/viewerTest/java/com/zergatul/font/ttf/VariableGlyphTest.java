package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TestFont.Instance;
import org.junit.jupiter.api.Test;

import javax.swing.JSlider;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Single glyphs of variable fonts at other positions than the default one, from the controls to the canvas. */
class VariableGlyphTest {

    private static final RenderSettings SETTINGS = new RenderSettings(100, 4, 1, 1, 0, 0); // 10 units per pixel
    private static final List<Double> DEFAULT = List.of(400.0, 100.0);
    private static final List<Double> BOLD = List.of(900.0, 100.0);

    private final ControlPanel panel = new ControlPanel(new ControlPanelTest().new Listener());

    // Rendering

    @Test
    void everythingComesFromTheSelectedInstance() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        for (var expected : List.of(new Object[] { DEFAULT, 100 }, new Object[] { BOLD, 200 },
                new Object[] { List.of(100.0, 100.0), 60 }, new Object[] { List.of(650.0, 75.0), 125 })) {
            @SuppressWarnings("unchecked")
            List<Double> values = (List<Double>) expected[0];
            int width = (Integer) expected[1];
            GlyphRender render = font.render(font.selectCodePoint('a'), values, SETTINGS);
            OutlineBounds box = new OutlineBounds(0, 0, width, 200);
            assertEquals(Optional.of(box), render.bounds());
            assertEquals(box.xMax(), render.path().getBounds2D().getMaxX());
            assertArrayEquals(new double[] { 0, width, width, 0 }, render.glyph().points().xs());
            for (int x = 0; x < 25; x++) {
                double coverage = Math.clamp(width / 10.0 - x, 0, 1);
                assertEquals(255 * coverage, render.coverageAt(x, -10).orElseThrow(), 1, "pixel " + x);
            }
            assertEquals(600, render.glyph().metrics().orElseThrow().advanceWidth());
            assertEquals(values.equals(DEFAULT) ? "advance" : "default advance", render.glyph().advanceLabel());
        }
        assertEquals(font.render(1, SETTINGS).bounds(),
                font.render(font.selectGlyph(1), DEFAULT, SETTINGS).bounds());
    }

    // Metrics

    @Test
    void axesCanChangeSpacingAlone() throws FontFormatException {
        for (TestFont builder : List.of(new TestFont(), new TestFont().cff("CFF2"))) {
            ViewerFont font = builder.axes(TestFont.AXES).hvar(true).open();
            assertTrue(font.axes().isAdjustable());
            assertTrue(font.axes().effect().contains("outline stays fixed"));
            GlyphSelection glyph = font.selectGlyph(0);
            GlyphRender regular = font.render(glyph, DEFAULT, SETTINGS);
            GlyphRender bold = font.render(glyph, BOLD, SETTINGS);
            assertEquals(regular.bounds(), bold.bounds());
            assertEquals(600, regular.glyph().metrics().orElseThrow().advanceWidth());
            assertEquals(750, bold.glyph().metrics().orElseThrow().advanceWidth());
        }
    }

    @Test
    void metricsBelongToTheSelectedInstance() throws FontFormatException {
        ViewerFont font = TestFont.variable().hvar(true).open();
        GlyphSelection glyph = font.selectCodePoint('a');
        assertEquals("advance 600 units (60.00 px)  ·  left side bearing 0 units",
                describe(font.render(glyph, SETTINGS)));
        GlyphRender bold = font.render(glyph, BOLD, SETTINGS);
        assertEquals("advance 750 units (75.00 px)  ·  left side bearing 20 units", describe(bold));
        assertEquals("advance", bold.glyph().advanceLabel());
        assertEquals("advance 625 units (62.50 px)  ·  left side bearing 10 units", // 600 + 75 - 50.5
                describe(font.render(glyph, List.of(650.0, 75.0), SETTINGS)));
        assertEquals(76, bold.viewArea().xMax()); // The advance is wider than the outline, and there is a margin of 1.
        assertEquals(600, font.glyph(1).metrics().orElseThrow().advanceWidth());
        // Lines are not affected.
        assertEquals(60, font.renderText("a", SETTINGS).line().line().advanceWidth(), 1e-9);
    }

    @Test
    void defaultMetricsAreExplained() throws FontFormatException {
        TestFont withoutBearings = TestFont.variable().hvar(false);
        GlyphRender render = render(withoutBearings.open(), 'a', BOLD, SETTINGS);
        assertEquals("advance 750 units (75.00 px)  ·  default left side bearing 0 units", describe(render));

        render = render(TestFont.variable().open(), 'a', BOLD, SETTINGS);
        assertEquals("default advance 600 units (60.00 px)  ·  default left side bearing 0 units"
                + "  ·  the font has no 'HVAR' table", describe(render));

        TestFont broken = TestFont.variable().hvar(true);
        broken.tables.put("HVAR", ByteBuffer.allocate(20).putInt(0, 0x00020000));
        render = render(broken.open(), 'a', BOLD, SETTINGS);
        assertEquals("default advance", render.glyph().advanceLabel());
        assertTrue(describe(render).endsWith("unsupported version 2.0"), describe(render));
        assertEquals(200, render.bounds().orElseThrow().xMax()); // The outline is still that of the instance.
        assertEquals("advance 600 units (60.00 px)  ·  left side bearing 0 units",
                describe(render(broken.open(), 'a', DEFAULT, SETTINGS)));

        assertEquals("no supported metrics", describe(render(withoutMetrics().open(), 'a', BOLD, SETTINGS)));
    }

    @Test
    void advanceIsPaintedWhereTheInstanceEnds() throws FontFormatException {
        for (boolean isAdjusted : new boolean[] { true, false }) {
            TestFont font = isAdjusted ? TestFont.variable().hvar(false) : TestFont.variable();
            GlyphRender render = render(font.open(), 'a', BOLD, SETTINGS);
            BufferedImage image = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            graphics.setColor(Theme.PAPER);
            graphics.fillRect(0, 0, 400, 200);
            GlyphPainter.paint(
                    graphics, 400, 200, new Viewport(2, 20, 150), render, EnumSet.of(Overlay.ADVANCE), null);
            graphics.dispose();
            for (int advance : new int[] { 60, 75 }) { // in pixels, which are twice as large on the screen
                int x = 20 + 2 * advance;
                boolean isPainted = IntStream.range(60, 200).anyMatch(y -> IntStream.of(x - 1, x)
                        .anyMatch(column -> image.getRGB(column, y) != Theme.PAPER.getRGB()));
                assertEquals(isAdjusted == (advance == 75), isPainted, "advance " + advance);
            }
        }
    }

    private static String describe(GlyphRender render) {
        return render.glyph().describeMetrics(render.scale());
    }

    // Outlines

    @Test
    void controlPointsMoveWithTheOutline() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        GlyphPoints points = font.render(font.selectCodePoint('b'), BOLD, SETTINGS).glyph().points();
        assertArrayEquals(new double[] { 0, 0, 500, 500 }, points.xs());
        assertArrayEquals(new int[] { -1, 0, 3, -1 }, points.anchors());
        assertArrayEquals(new double[] { 0, 0, 300, 300 }, font.glyph(2).points().xs());
    }

    @Test
    void linesUseTheDefaultInstance() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        PixelBounds before = font.renderText("a", SETTINGS).ink().orElseThrow();
        font.render(font.selectCodePoint('a'), BOLD, SETTINGS);
        assertEquals(before, font.renderText("a", SETTINGS).ink().orElseThrow());
        assertEquals(10, before.right() - before.left(), 1e-9);
    }

    /** The glyph is only malformed at some positions. */
    @Test
    void malformedInstancesDoNotAffectOthers() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        GlyphSelection glyph = font.selectCodePoint('c');
        for (int i = 0; i < 2; i++) {
            assertEquals(1, font.render(glyph, DEFAULT, SETTINGS).glyph().points().count());
            String message = assertThrows(
                    FontFormatException.class, () -> font.render(glyph, BOLD, SETTINGS)).getMessage();
            assertTrue(message.startsWith("glyph 3: "), message);
            assertEquals(200, font.render(font.selectCodePoint('a'), BOLD, SETTINGS).bounds().orElseThrow().xMax());
        }
    }

    // View

    @Test
    void changingTheInstanceKeepsAFittedView() throws FontFormatException {
        ViewerFont font = withoutMetrics().open();
        GlyphCanvas canvas = canvas();
        canvas.show(render(font, 'a', DEFAULT, SETTINGS));
        Viewport fitted = canvas.viewport();
        assertNotEquals(fitted, render(font, 'a', BOLD, SETTINGS).fit(500, 400));
        for (List<Double> values : List.of(BOLD, List.of(100.0, 50.0), DEFAULT)) {
            canvas.show(render(font, 'a', values, SETTINGS));
            assertEquals(fitted, canvas.viewport());
            assertTrue(canvas.isFitting());
            canvas.clear("This glyph cannot be shown"); // An instance in between can be malformed.
        }
        // Other settings that do not affect the size do not matter either.
        canvas.show(render(font, 'a', BOLD, SETTINGS));
        canvas.show(render(font, 'a', BOLD, new RenderSettings(100, 8, 4, 1, 0.5, 0)));
        assertEquals(fitted, canvas.viewport());
    }

    @Test
    void otherContentIsStillFitted() throws FontFormatException {
        ViewerFont font = withoutMetrics().open();
        GlyphCanvas canvas = canvas();
        for (GlyphRender next : List.of(
                render(font, 'b', BOLD, SETTINGS), render(font, 'a', BOLD, SETTINGS), // another glyph
                render(font, 'a', BOLD, new RenderSettings(300, 1, 1, 1, 0, 0)),
                render(TestFont.variable().open(), 'a', BOLD, new RenderSettings(300, 1, 1, 1, 0, 0)))) {
            canvas.show(next);
            assertEquals(next.fit(500, 400), canvas.viewport());
        }
        GlyphRender narrow = render(font, 'b', DEFAULT, SETTINGS);
        GlyphRender bold = render(font, 'b', BOLD, SETTINGS);
        canvas.show(narrow);
        canvas.show(bold);
        assertNotEquals(bold.fit(500, 400), canvas.viewport());
        canvas.fit(); // The user can always ask for it.
        assertEquals(bold.fit(500, 400), canvas.viewport());

        // The size of the canvas can change while there is nothing to show.
        canvas.clear("This glyph cannot be shown");
        canvas.setSize(300, 200);
        canvas.fit();
        canvas.show(narrow);
        assertEquals(narrow.fit(300, 200), canvas.viewport());
    }

    @Test
    void changingTheInstanceKeepsAMovedView() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        GlyphCanvas canvas = canvas();
        canvas.show(render(font, 'a', DEFAULT, SETTINGS));
        canvas.zoomTo(canvas.zoom() * 3);
        canvas.showArea(new PixelBounds(2, -7, 9, 1));
        Viewport moved = canvas.viewport();
        for (List<Double> values : List.of(BOLD, List.of(100.0, 50.0), DEFAULT)) {
            canvas.show(render(font, 'a', values, SETTINGS));
            assertEquals(moved, canvas.viewport());
            assertFalse(canvas.isFitting());
        }
    }

    /** The outline alone determines the area to show. */
    private static TestFont withoutMetrics() {
        TestFont font = TestFont.variable();
        font.tables.remove("hmtx");
        return font;
    }

    private static GlyphRender render(ViewerFont font, char character, List<Double> values, RenderSettings settings)
            throws FontFormatException {
        return font.render(font.selectCodePoint(character), values, settings);
    }

    private static GlyphCanvas canvas() {
        GlyphCanvas canvas = new GlyphCanvas("Canvas", new GlyphCanvas.Listener() {
            @Override
            public void viewChanged() {}

            @Override
            public void hoverChanged() {}

            @Override
            public void clicked(double x, double y) {}
        });
        canvas.setSize(500, 400);
        return canvas;
    }

    // Controls

    @Test
    void valuesSurviveOtherGlyphsAndModes() throws FontFormatException {
        ViewerFont font = TestFont.variable(new Instance("Bold", 900, 100)).open();
        panel.showSelection(font, font.selectCodePoint('a'));
        JSlider weight = VariationPanelTest.slider(panel, "Weight (wght)");
        assertTrue(isShown(weight));
        weight.setValue(900);
        assertEquals(BOLD, panel.axisValues());
        panel.showSelection(font, font.selectCodePoint('b'));
        assertEquals(BOLD, panel.axisValues());

        panel.setMode(ViewMode.TEXT);
        assertFalse(isShown(weight));
        assertTrue(isShown(lineNote()));
        assertTrue(lineNote().getText().contains("only apply to a single glyph"));
        panel.showSelection(font, font.selectCodePoint('b')); // as for the glyph of a line
        panel.setMode(ViewMode.GLYPH);
        assertTrue(isShown(weight));
        assertEquals(BOLD, panel.axisValues());
        assertEquals(900, weight.getValue());

        panel.reset(); // together with all other parameters
        assertEquals(DEFAULT, panel.axisValues());
        assertEquals(400, weight.getValue());
    }

    @Test
    void otherFontsStartWithTheirDefaults() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        panel.showSelection(font, font.initialSelection());
        VariationPanelTest.slider(panel, "Weight (wght)").setValue(900);
        ViewerFont next = TestFont.variable().open();
        panel.showSelection(next, next.initialSelection());
        assertEquals(DEFAULT, panel.axisValues());

        ViewerFont unsupported = new TestFont().axes(TestFont.AXES).open();
        panel.showSelection(unsupported, unsupported.initialSelection());
        assertEquals("Lines always use the default instance.", lineNote().getText());

        ViewerFont fixed = new TestFont().open();
        panel.showSelection(fixed, fixed.initialSelection());
        assertEquals(List.of(), panel.axisValues());
        for (ViewMode mode : ViewMode.values()) {
            panel.setMode(mode);
            assertFalse(isShown(lineNote()));
            assertTrue(VariationPanelTest.all(panel, VariationPanel.class).stream().noneMatch(this::isShown));
        }
        // The controls always fit to the font that they were read for.
        fixed.render(fixed.initialSelection(), panel.axisValues(), SETTINGS);
    }

    private JTextArea lineNote() {
        return VariationPanelTest.all(panel, JTextArea.class).stream()
                .filter(note -> note.getText().startsWith("Lines always use")).findFirst().orElse(null);
    }

    private boolean isShown(Component component) {
        for (Component current = component; current != panel; current = current.getParent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    // Rendering in the background

    @Test
    void fastChangesEndWithTheLatestInstance() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        GlyphSelection glyph = font.selectCodePoint('a');
        panel.showSelection(font, glyph);
        JSlider weight = VariationPanelTest.slider(panel, "Weight (wght)");
        Queue<Runnable> worker = new ArrayDeque<>();
        Queue<Runnable> delivery = new ArrayDeque<>();
        LatestTask tasks = new LatestTask(worker::add, delivery::add);
        List<Double> widths = new ArrayList<>();
        ViewerFont[] shown = { font };
        Runnable request = () -> {
            List<Double> values = panel.axisValues();
            tasks.submit(() -> shown[0] == font, () -> font.render(glyph, values, SETTINGS),
                    render -> widths.add(render.bounds().orElseThrow().xMax()), e -> fail(e));
        };
        for (int value : new int[] { 100, 500, 900, 400, 650 }) {
            weight.setValue(value);
            request.run();
        }
        weight.setValue(900); // A request that is already waiting does not follow the controls.
        worker.remove().run();
        assertTrue(worker.isEmpty());
        delivery.remove().run();
        assertTrue(delivery.isEmpty());
        assertEquals(List.of(150.0), widths);

        // Results of a font that was replaced in the meantime are dropped.
        request.run();
        worker.remove().run();
        shown[0] = null;
        delivery.remove().run();
        assertEquals(List.of(150.0), widths);
    }

    @Test
    void variationsAreIndependentOfCharacterVariations() throws FontFormatException {
        ViewerFont font = TestFont.variable().open();
        GlyphSelection glyph = font.selectCharacter('a', OptionalInt.of(0xFE00));
        assertEquals(200, font.render(glyph, BOLD, SETTINGS).bounds().orElseThrow().xMax());
    }
}
