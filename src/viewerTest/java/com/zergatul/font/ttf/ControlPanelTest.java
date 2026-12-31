package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class ControlPanelTest {

    private final List<String> events = new ArrayList<>();
    private final ControlPanel panel = new ControlPanel(new Listener());

    @Test
    void refreshingANoteAboveTheVisibleControlsDoesNotScrollItIntoView() throws Exception {
        JViewport viewport = new JViewport();
        SwingUtilities.invokeAndWait(() -> {
            JTextArea note = ControlPanel.note(2);
            note.setBounds(0, 0, 300, 60);
            JPanel controls = new JPanel(null);
            controls.setSize(300, 800);
            controls.add(note);
            viewport.setSize(300, 400);
            viewport.setView(controls);
            viewport.setViewPosition(new Point(0, 300));
            note.setText("Click a glyph in the line to inspect it.");
        });
        // Swing schedules the caret's scroll request on the event queue after the text changes.
        SwingUtilities.invokeAndWait(() -> assertEquals(300, viewport.getViewPosition().y));
    }

    @Test
    void startsWithASingleGlyph() {
        assertTrue(isShown("Computed bounds"));
        assertFalse(isShown("Ink bounds"));
        assertFalse(isShown("Logical + ink"));
    }

    @Test
    void parametersAndOverlaysSurviveTheModes() {
        button("Sample locations").doClick();
        RenderSettings settings = panel.settings();
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown("Ink bounds"));
        assertTrue(isShown("Logical + ink"));
        assertFalse(isShown("Computed bounds"));
        assertEquals(settings, panel.settings());
        assertTrue(panel.visibleOverlays().contains(Overlay.SAMPLES));

        panel.setMode(ViewMode.GLYPH);
        assertTrue(isShown("Computed bounds"));
        assertFalse(isShown("Ink bounds"));
        assertEquals(settings, panel.settings());
    }

    @Test
    void selectsBackgrounds() {
        assertEquals(LineBackground.OFF, panel.background());
        events.clear();
        button("Logical + ink").doClick();
        assertEquals(LineBackground.UNION, panel.background());
        assertEquals(List.of("overlays"), events);
        panel.reset();
        assertEquals(LineBackground.OFF, panel.background());
    }

    @Test
    void kerningIsAnOptionOfTextLines() {
        assertFalse(isShown("Legacy"));
        assertEquals(Kerning.NONE, panel.settings().kerning());
        panel.setMode(ViewMode.TEXT);
        for (var entry : Map.of("Auto", Kerning.AUTO, "GPOS", Kerning.GPOS, "Legacy", Kerning.LEGACY).entrySet()) {
            assertTrue(isShown(entry.getKey()));
            events.clear();
            button(entry.getKey()).doClick();
            assertEquals(List.of("settings"), events);
            assertEquals(entry.getValue(), panel.settings().kerning());
        }
        button("Legacy").doClick();

        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown("Legacy"));
        panel.setMode(ViewMode.TEXT);
        assertEquals(Kerning.LEGACY, panel.settings().kerning());
        panel.reset();
        assertEquals(Kerning.NONE, panel.settings().kerning());
    }

    @Test
    void hintingIsAnOptionOfTextLines() {
        assertFalse(isShown("1-bit"));
        assertEquals(TextHinting.OFF, panel.settings().hinting());
        panel.setMode(ViewMode.TEXT);
        for (TextHinting hinting : List.of(TextHinting.SAMPLES, TextHinting.MONOCHROME, TextHinting.OFF)) {
            AbstractButton button = described(hinting.label + " hinting");
            assertTrue(isShown(button));
            events.clear();
            button.doClick();
            assertEquals(List.of("settings"), events);
            assertEquals(hinting, panel.settings().hinting());
        }
        // The shortcut goes through all of them.
        for (TextHinting hinting : List.of(
                TextHinting.SAMPLES, TextHinting.MONOCHROME, TextHinting.OFF, TextHinting.SAMPLES)) {
            events.clear();
            panel.switchTextHinting();
            assertEquals(List.of("settings"), events);
            assertEquals(hinting, panel.settings().hinting());
        }
        panel.setMode(ViewMode.GLYPH);
        panel.setMode(ViewMode.TEXT);
        assertEquals(TextHinting.SAMPLES, panel.settings().hinting());
        panel.reset();
        assertEquals(TextHinting.OFF, panel.settings().hinting());
    }

    @Test
    void explainsHintedAdvancesAndFailures() throws FontFormatException {
        TestFont builder = new TestFont();
        builder.tables.put("prep", ByteBuffer.wrap(HintFontBuilder.bytes(HintAssembler.bytes("PUSHB 1 POP"))));
        ViewerFont font = TextRenderTest.font(640, builder);
        RenderSettings settings = new RenderSettings(10, 4, 4, 1, 0, 0);
        panel.showLineGlyph(font.renderText("p", settings), OptionalInt.of(0));
        assertNotNull(findLabel("6.4 px  (640 units)"));
        panel.showLineGlyph(font.renderText("p", settings.withHinting(TextHinting.SAMPLES)), OptionalInt.of(0));
        JLabel advance = findLabel("6 px  (640 units, hinted)");
        assertTrue(advance.getToolTipText().contains("6.40 px"));

        builder.tables.put("prep", ByteBuffer.wrap(HintFontBuilder.bytes(HintAssembler.bytes("POP"))));
        TextRender broken = TextRenderTest.font(640, builder)
                .renderText("p", settings.withHinting(TextHinting.MONOCHROME));
        panel.showLineGlyph(broken, OptionalInt.of(0));
        assertNotNull(findLabel("6.4 px  (640 units)"));
        Component note = findComponent(panel, component -> component instanceof JTextArea area
                && area.getText().equals(HintingText.summary(broken)));
        assertEquals(Theme.WARNING, note.getForeground());
    }

    private JLabel findLabel(String text) {
        return (JLabel) findComponent(
                panel, component -> component instanceof JLabel label && label.getText().equals(text));
    }

    @Test
    void substitutionsAreAnOptionOfTextLines() {
        AbstractButton toggle = described("Standard ligatures and substitutions");
        assertFalse(isShown(toggle));
        assertEquals(Substitutions.NONE, panel.settings().substitutions());
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(toggle));
        events.clear();
        toggle.doClick();
        assertEquals(List.of("settings"), events);
        assertEquals(Substitutions.STANDARD, panel.settings().substitutions());
        assertEquals(Kerning.NONE, panel.settings().kerning());

        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown(toggle));
        panel.setMode(ViewMode.TEXT);
        assertEquals(Substitutions.STANDARD, panel.settings().substitutions());
        assertEquals(Substitutions.STANDARD,
                panel.settings().withColoring(Coloring.MONOCHROME).substitutions());
        panel.reset();
        assertEquals(Substitutions.NONE, panel.settings().substitutions());
    }

    @Test
    void featuresAreIndependentOptionsOfTextLines() {
        AbstractButton standard = described("Standard ligatures and substitutions");
        AbstractButton discretionary = described("Discretionary ligatures");
        JComboBox<?> width = choice("Digit width");
        JComboBox<?> style = choice("Digit style");
        List<Component> controls = List.of(standard, discretionary, width, style);
        assertTrue(controls.stream().noneMatch(this::isShown));
        panel.setMode(ViewMode.TEXT);
        assertTrue(controls.stream().allMatch(this::isShown));

        events.clear();
        discretionary.doClick();
        assertEquals(Substitutions.NONE.withDiscretionaryLigatures(true), panel.settings().substitutions());
        width.setSelectedItem(FigureSpacing.TABULAR);
        style.setSelectedItem(FigureStyle.LINING);
        assertEquals(List.of("settings", "settings", "settings"), events);
        assertEquals(List.of("dlig", "tnum", "lnum"), panel.settings().substitutions().features());
        standard.doClick();
        discretionary.doClick();
        width.setSelectedItem(FigureSpacing.PROPORTIONAL); // replaces the other choice
        assertEquals(List.of("liga", "pnum", "lnum"), panel.settings().substitutions().features());

        Substitutions selected = panel.settings().substitutions();
        panel.setMode(ViewMode.GLYPH);
        assertTrue(controls.stream().noneMatch(this::isShown));
        panel.setMode(ViewMode.TEXT);
        assertEquals(selected, panel.settings().substitutions());
        events.clear();
        panel.reset();
        assertEquals(Substitutions.NONE, panel.settings().substitutions());
        assertEquals(List.of("settings", "overlays"), events); // once for all controls together
        assertEquals(FigureSpacing.DEFAULT, width.getSelectedItem());
        assertEquals(FigureStyle.DEFAULT, style.getSelectedItem());
    }

    @Test
    void smallCapsAreIndependentOptionsOfTextLines() {
        AbstractButton lowercase = described("Small capitals for lowercase letters");
        AbstractButton uppercase = described("Small capitals for uppercase letters");
        assertFalse(isShown(lowercase) || isShown(uppercase));
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(lowercase) && isShown(uppercase));
        events.clear();
        lowercase.doClick();
        assertEquals(Substitutions.NONE.withLowercaseSmallCaps(true), panel.settings().substitutions());
        uppercase.doClick();
        assertEquals(List.of("smcp", "c2sc"), panel.settings().substitutions().features());
        lowercase.doClick();
        assertEquals(Substitutions.NONE.withUppercaseSmallCaps(true), panel.settings().substitutions());
        assertEquals(List.of("settings", "settings", "settings"), events);

        described("Discretionary ligatures").doClick();
        choice("Digit style").setSelectedItem(FigureStyle.LINING);
        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown(lowercase) || isShown(uppercase));
        panel.setMode(ViewMode.TEXT);
        assertEquals(List.of("dlig", "lnum", "c2sc"), panel.settings().substitutions().features());
        lowercase.doClick();
        events.clear();
        panel.reset();
        assertEquals(Substitutions.NONE, panel.settings().substitutions());
        assertFalse(lowercase.isSelected() || uppercase.isSelected());
        assertEquals(List.of("settings", "overlays"), events);
    }

    @Test
    void letterSpacingKeepsTheSelectedLigatures() throws FontFormatException {
        JSpinner spacing = spinner("Letter spacing");
        AbstractButton reset = described("Reset letter spacing");
        assertFalse(isShown(spacing) || isShown(reset));
        assertEquals(0, panel.settings().letterSpacing());
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(spacing) && isShown(reset));
        AbstractButton standard = described("Standard ligatures and substitutions");
        standard.doClick();
        for (double value : new double[] { 0.35, -1.25, -99.5 }) {
            events.clear();
            spacing.setValue(value);
            assertEquals(List.of("settings"), events);
            assertEquals(value, panel.settings().letterSpacing());
            assertEquals(Substitutions.STANDARD, panel.settings().substitutions());
            assertTrue(standard.isSelected() && standard.isEnabled());
            assertEquals(Theme.MUTED, standard.getForeground());
        }
        // The hinting is independent of it.
        for (TextHinting hinting : TextHinting.values()) {
            described(hinting.label + " hinting").doClick();
            assertEquals(-99.5, panel.settings().letterSpacing());
        }
        ViewerFont font = TextRenderTest.font(600);
        TextRender render = font.renderText("pp", panel.settings().withLetterSpacing(0.35));
        panel.showLineGlyph(render, OptionalInt.of(0));
        assertNotNull(findComponent(panel, component -> component instanceof JTextArea area
                && area.getText().equals(ControlPanel.describeSpacing(render))));
        assertNotNull(findComponent(panel, component -> component instanceof JTextArea area
                && area.getText().contains("Letter spacing after it:  +0.35 px")));

        events.clear();
        reset.doClick();
        assertEquals(List.of("settings"), events);
        assertEquals(0, panel.settings().letterSpacing());
        assertEquals(Substitutions.STANDARD, panel.settings().substitutions());
        assertEquals(Theme.TEXT, standard.getForeground());

        spacing.setValue(2.0);
        events.clear();
        panel.reset();
        assertEquals(0, panel.settings().letterSpacing());
        assertEquals(List.of("settings", "overlays"), events);
    }

    @Test
    void featuresCanBeIdentified() {
        assertTrue(described("Small capitals for lowercase letters").getToolTipText().contains("smcp "));
        assertTrue(described("Small capitals for uppercase letters").getToolTipText().contains("c2sc "));
        assertTrue(described("Standard ligatures and substitutions").getToolTipText().contains("liga "));
        assertTrue(described("Discretionary ligatures").getToolTipText().contains("dlig "));
        assertEquals(List.of("Font default", "Proportional (pnum)", "Tabular (tnum)"), labels(choice("Digit width")));
        assertEquals(List.of("Font default", "Lining (lnum)", "Old-style (onum)"), labels(choice("Digit style")));
    }

    private JComboBox<?> choice(String name) {
        return (JComboBox<?>) findComponent(panel, component -> component instanceof JComboBox<?>
                && name.equals(component.getAccessibleContext().getAccessibleName()));
    }

    private static <T> List<String> labels(JComboBox<T> choice) {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < choice.getItemCount(); i++) {
            Component label = choice.getRenderer().getListCellRendererComponent(
                    new JList<>(), choice.getItemAt(i), i, false, false);
            labels.add(((JLabel) label).getText());
        }
        return labels;
    }

    @Test
    void kerningPairsAppearOnlyWithKerning() throws FontFormatException {
        panel.setMode(ViewMode.TEXT);
        assertFalse(isShown("Zoom to pair"));
        ViewerFont font = TextRenderTest.kernedFont(600, -200);
        TextRender plain = font.renderText("ppp", panel.settings());
        panel.showKerningPair(plain, Optional.empty());
        assertFalse(isShown("Zoom to pair"));

        TextRender kerned = font.renderText("ppp", new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.LEGACY));
        panel.showKerningPair(kerned, Optional.empty());
        AbstractButton next = described("Next kerning pair");
        AbstractButton previous = described("Previous kerning pair");
        assertTrue(isShown(next));
        assertTrue(next.isEnabled() && previous.isEnabled()); // from either end
        assertFalse(isShown("Zoom to pair"));

        panel.showKerningPair(kerned, Optional.of(kerned.pairs().getFirst()));
        assertTrue(isShown("Zoom to pair"));
        assertFalse(previous.isEnabled());
        events.clear();
        next.doClick();
        button("Zoom to pair").doClick();
        assertEquals(List.of("pair 1", "zoom"), events);

        // Neither the mode nor another line shows it again without a reason.
        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown(next));
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(next));
        panel.showKerningPair(null, Optional.empty());
        assertFalse(isShown(next));
        panel.setMode(ViewMode.GLYPH);
        panel.setMode(ViewMode.TEXT);
        assertFalse(isShown(next));
    }

    @Test
    void onlyASelectedGlyphCanBeOpened() throws FontFormatException {
        AbstractButton open = button("Open in single glyph view");
        assertFalse(open.isEnabled());
        TextRender render = TextRenderTest.font(537).renderText("p?", panel.settings());
        panel.showLineGlyph(render, OptionalInt.empty());
        assertFalse(open.isEnabled());
        panel.showLineGlyph(render, OptionalInt.of(1));
        events.clear();
        open.doClick();
        assertEquals(List.of("open"), events);
        panel.showLineGlyph(null, OptionalInt.empty());
        assertFalse(open.isEnabled());
    }

    @Test
    void choosesAndClearsTheFallbackFont() throws FontFormatException {
        assertFalse(isShown("Clear"));
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown("Clear"));
        assertFalse(button("Clear").isEnabled());
        events.clear();
        described("Installed fallback font").doClick();
        described("Fallback font file").doClick();
        assertEquals(List.of("installed fallback", "fallback file"), events);

        ViewerFont fallback = new TestFont().map('f', 'f', 2).open();
        panel.showFallback(Optional.of(fallback));
        panel.reset(); // The fallback belongs to the font, not to the rendering.
        events.clear();
        button("Clear").doClick();
        assertEquals(List.of("clear fallback"), events);
        panel.showFallback(Optional.empty());
        assertFalse(button("Clear").isEnabled());
        panel.showFallback(Optional.of(new TestFont().map('f', 'f', 2).cff("CFF2").open()));
        assertNotNull(findComponent(panel, component -> component instanceof JTextArea area
                && area.getText().equals("test.ttf"))); // nothing about the kind of its outlines
        panel.showFallbackOpening("test.ttf");
        assertTrue(button("Clear").isEnabled()); // cancels it
    }

    @Test
    void comparesFallbackStrategies() throws FontFormatException {
        AbstractButton separate = described("Fallback per character");
        AbstractButton kept = described("Keep marks with fallback");
        assertFalse(isShown(separate) || isShown(kept));
        assertEquals(FallbackStrategy.CHARACTER, panel.settings().fallbackStrategy());
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(separate) && isShown(kept));
        events.clear();
        kept.doClick();
        assertEquals(List.of("settings"), events);
        assertEquals(FallbackStrategy.COMBINING_SEQUENCE, panel.settings().fallbackStrategy());
        assertEquals(FallbackStrategy.COMBINING_SEQUENCE,
                panel.settings().withColoring(Coloring.MONOCHROME).fallbackStrategy());

        // It does not depend on the font, the mode or the selection.
        panel.showFallback(Optional.of(new TestFont().map('f', 'f', 2).open()));
        panel.showFallback(Optional.empty());
        panel.setMode(ViewMode.GLYPH);
        panel.setMode(ViewMode.TEXT);
        assertEquals(FallbackStrategy.COMBINING_SEQUENCE, panel.settings().fallbackStrategy());
        TextRender render = TextRenderTest.font(600).renderText("pp", panel.settings());
        Predicate<Component> note = component -> component instanceof JTextArea area
                && area.getText().equals(FallbackText.strategy(render, OptionalInt.empty()));
        panel.showLineGlyph(render, OptionalInt.empty());
        assertNotNull(findComponent(panel, note));
        panel.showLineGlyph(render, OptionalInt.of(1));
        assertNotNull(findComponent(panel, note));

        separate.doClick();
        assertEquals(FallbackStrategy.CHARACTER, panel.settings().fallbackStrategy());
        kept.doClick();
        panel.reset();
        assertEquals(FallbackStrategy.CHARACTER, panel.settings().fallbackStrategy());
    }

    @Test
    void comparesColorAndMonochrome() {
        assertEquals(new Coloring(true, Theme.INK.getRGB(), 0, 0), panel.settings().coloring());
        for (ViewMode mode : ViewMode.values()) {
            panel.setMode(mode);
            assertTrue(isShown("Color") && isShown("Monochrome"));
        }
        events.clear();
        button("Monochrome").doClick();
        assertFalse(panel.settings().coloring().usesLayers());
        described("Foreground color").doClick();
        assertEquals(List.of("settings", "foreground"), events);
        panel.setInkColor(Color.RED);
        assertEquals(List.of("settings", "foreground", "settings"), events);
        assertEquals(new Coloring(false, 0xFFFF0000, 0, 0), panel.settings().coloring());
        assertEquals("#FF0000", described("Foreground color").getText());
        panel.reset();
        assertEquals(new Coloring(true, Theme.INK.getRGB(), 0, 0), panel.settings().coloring());
    }

    @Test
    void segmentsOfALineHaveTheirOwnColors() {
        List<Integer> defaults = SegmentColorPanel.DEFAULT_COLORS.stream().map(Color::getRGB).toList();
        AbstractButton second = described("Color of segment 2");
        panel.setMode(ViewMode.TEXT);
        assertFalse(isShown(second));
        assertEquals(List.of(), panel.settings().coloring().segments());
        events.clear();
        panel.showSegmentColors(true);
        assertTrue(isShown(second));
        assertFalse(isShown(described("Foreground color")));
        assertEquals(defaults, panel.settings().coloring().segments());
        assertEquals(List.of(), events);

        second.doClick();
        panel.setSegmentColor(1, Color.RED);
        assertEquals(List.of("segment color 1", "settings"), events);
        assertEquals(Color.RED, panel.segmentColor(1));
        described("Shift segment colors").doClick();
        assertEquals(List.of("segment color 1", "settings", "settings"), events);
        assertEquals(Color.RED, panel.segmentColor(0));
        assertEquals(SegmentColorPanel.DEFAULT_COLORS.getFirst(), panel.segmentColor(defaults.size() - 1));

        panel.setMode(ViewMode.GLYPH);
        assertFalse(isShown(second));
        assertTrue(isShown(described("Foreground color")));
        assertTrue(panel.settings().coloring().segments().isEmpty());
        panel.setMode(ViewMode.TEXT);
        assertTrue(isShown(second));
        events.clear();
        panel.reset();
        assertEquals(List.of("settings", "overlays"), events);
        assertEquals(defaults, panel.settings().coloring().segments());
        panel.showSegmentColors(false);
        assertEquals(new Coloring(true, Theme.INK.getRGB(), 0, 0), panel.settings().coloring());
    }

    @Test
    void showsTheSegmentOfAGlyph() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600);
        TextRender render = new RenderCache().line(FontDesign.ofDefault(font), Optional.empty(),
                new SegmentedText(List.of("p", "pp")), new RenderSettings(10, 4, 4, 1, 0, 0));
        panel.showLineGlyph(render, OptionalInt.of(2));
        assertNotNull(findComponent(panel, component -> component instanceof JTextArea area
                && area.getText().endsWith("\nSegment 2 of 2.")));
    }

    @Test
    void offersPalettesOnlyIfThereIsAChoice() {
        JSpinner palette = spinner("Palette");
        JSpinner fallback = spinner("Fallback palette");
        assertFalse(isShown(palette) || isShown(fallback));
        panel.showPalettes(1, 3);
        assertFalse(isShown(palette));
        assertTrue(isShown(fallback));
        panel.showPalettes(4, 3);
        events.clear();
        palette.setValue(3);
        fallback.setValue(2);
        assertEquals(List.of("settings", "settings"), events);
        assertEquals(3, panel.settings().coloring().palette());
        assertEquals(2, panel.settings().coloring().fallbackPalette());

        // The selection is kept while a font is not shown, and changes only as far as necessary.
        panel.showPalettes(0, 2);
        assertFalse(isShown(palette));
        panel.showPalettes(4, 2);
        assertEquals(3, panel.settings().coloring().palette());
        assertEquals(1, panel.settings().coloring().fallbackPalette());
        panel.resetPalette();
        assertEquals(0, panel.settings().coloring().palette());
        assertEquals(1, panel.settings().coloring().fallbackPalette());
        panel.resetFallbackPalette();
        assertEquals(0, panel.settings().coloring().fallbackPalette());
        assertEquals(2, events.size()); // only the user's changes
    }

    @Test
    void replacesLayerSwatchesWhenTheSelectionChanges() {
        Predicate<Component> swatch = component -> component instanceof JLabel label && label.getIcon() != null;
        Predicate<Component> entry = component -> component instanceof JTextArea area && area.getText().equals("entry 2");
        panel.showColorNote(new ColorText("Layers", List.of(new ColorText.Layer(0x80804020, "entry 2")), 0));
        Component text = findComponent(panel, entry);
        assertNotNull(text);
        assertTrue(isShown(text));
        assertNotNull(findComponent(text.getParent(), swatch));
        panel.showColorNote(ColorText.EMPTY);
        assertNull(findComponent(panel, entry));
    }

    private JSpinner spinner(String name) {
        return (JSpinner) findComponent(panel, component -> component instanceof JSpinner
                && name.equals(component.getAccessibleContext().getAccessibleName()));
    }

    private boolean isShown(String text) {
        return isShown(button(text));
    }

    private boolean isShown(Component button) {
        for (Component component = button; component != panel; component = component.getParent()) {
            if (!component.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private AbstractButton button(String text) {
        return find(panel, button -> button.getText().equals(text));
    }

    private AbstractButton described(String name) {
        return find(panel, button -> name.equals(button.getAccessibleContext().getAccessibleName()));
    }

    private static AbstractButton find(Container container, Predicate<AbstractButton> condition) {
        return (AbstractButton) findComponent(
                container, component -> component instanceof AbstractButton button && condition.test(button));
    }

    private static Component findComponent(Container container, Predicate<Component> condition) {
        for (Component component : container.getComponents()) {
            if (condition.test(component)) {
                return component;
            }
            if (component instanceof Container child && findComponent(child, condition) instanceof Component found) {
                return found;
            }
        }
        return null;
    }

    final class Listener implements ControlPanel.Listener {

        @Override
        public void characterEntered(String text) {}

        @Override
        public void glyphIdEntered(String text) {}

        @Override
        public void characterStepped(int direction) {}

        @Override
        public void glyphStepped(int direction) {}

        @Override
        public void hintingRequested() {
            events.add("hinting");
        }

        @Override
        public void lineGlyphOpened() {
            events.add("open");
        }

        @Override
        public void kerningPairStepped(int direction) {
            events.add("pair " + direction);
        }

        @Override
        public void kerningPairZoomed() {
            events.add("zoom");
        }

        @Override
        public void installedFallbackRequested() {
            events.add("installed fallback");
        }

        @Override
        public void fallbackFileRequested() {
            events.add("fallback file");
        }

        @Override
        public void fallbackCleared() {
            events.add("clear fallback");
        }

        @Override
        public void foregroundRequested() {
            events.add("foreground");
        }

        @Override
        public void segmentColorRequested(int index) {
            events.add("segment color " + index);
        }

        @Override
        public void settingsChanged() {
            events.add("settings");
        }

        @Override
        public void overlaysChanged() {
            events.add("overlays");
        }
    }
}
