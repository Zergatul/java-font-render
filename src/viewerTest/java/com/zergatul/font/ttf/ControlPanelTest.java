package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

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

    private boolean isShown(String text) {
        for (Component component = button(text); component != panel; component = component.getParent()) {
            if (!component.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private AbstractButton button(String text) {
        return find(panel, text);
    }

    private static AbstractButton find(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof AbstractButton button && button.getText().equals(text)) {
                return button;
            }
            if (component instanceof Container child && find(child, text) instanceof AbstractButton button) {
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
        public void settingsChanged() {
            events.add("settings");
        }

        @Override
        public void overlaysChanged() {
            events.add("overlays");
        }
    }
}
