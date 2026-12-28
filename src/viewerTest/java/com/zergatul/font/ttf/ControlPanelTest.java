package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import java.awt.Component;
import java.awt.Container;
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
        panel.showFallbackOpening("test.ttf");
        assertTrue(button("Clear").isEnabled()); // cancels it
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
        for (Component component : container.getComponents()) {
            if (component instanceof AbstractButton button && condition.test(button)) {
                return button;
            }
            if (component instanceof Container child && find(child, condition) instanceof AbstractButton button) {
                return button;
            }
        }
        return null;
    }

    private final class Listener implements ControlPanel.Listener {

        @Override
        public void characterEntered(String text) {}

        @Override
        public void glyphIdEntered(String text) {}

        @Override
        public void characterStepped(int direction) {}

        @Override
        public void glyphStepped(int direction) {}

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
        public void settingsChanged() {
            events.add("settings");
        }

        @Override
        public void overlaysChanged() {
            events.add("overlays");
        }
    }
}
