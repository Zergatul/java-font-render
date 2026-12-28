package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.Variation.Support;
import org.junit.jupiter.api.Test;

import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Variation selectors in both modes. At 10 pixels per em, the heart is a square from 1, -2 to 6, 3 in both fonts. The
 * emoji font draws it from a red layer instead, which is a square from 0, 0 to 5, 5. It lists the heart with its usual
 * glyph for selector 16, with an empty glyph for selector 1 and with a malformed one for selector 2. All advances are 6.
 */
class VariationRenderTest {

    private static final int SQUARE = 0;
    private static final int EMPTY = 1;
    private static final int HEART_GLYPH = 2;
    private static final int MALFORMED = 3;

    private static final int HEART = 0x2764;
    private static final String TEXT_HEART = "\u2764\uFE0E";
    private static final String EMOJI_HEART = "\u2764\uFE0F";
    private static final String EMPTY_HEART = "\u2764\uFE00";
    private static final String MALFORMED_HEART = "\u2764\uFE01";

    private static final int RED = 0xFFFF0000;
    private static final int TEXT = 0xFF102030;
    private static final RenderSettings COLOR = new RenderSettings(
            10, 4, 4, 1, 0, 0, Kerning.NONE, new Coloring(true, TEXT, 0, 0));

    private static ViewerFont plain() throws FontFormatException {
        return withAdvance(new TestFont().map('p', 'p', HEART_GLYPH, HEART, HEART, HEART_GLYPH));
    }

    private static ViewerFont emoji() throws FontFormatException {
        int[] glyphIds = new int[16];
        Arrays.fill(glyphIds, -1);
        glyphIds[0] = EMPTY;
        glyphIds[1] = MALFORMED;
        glyphIds[15] = 0;
        return withAdvance(new TestFont().map(HEART, HEART, HEART_GLYPH).variations(HEART, glyphIds)
                .colors(new int[][] { { HEART_GLYPH, 0, 1 } }, new int[][] { { SQUARE, 0 } }, RED, RED));
    }

    private static ViewerFont withAdvance(TestFont font) throws FontFormatException {
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) 600));
        return font.open();
    }

    // Lines

    /** Both glyphs have the same ID, so nothing may be shared between them. */
    @Test
    void drawsTextAndEmojiPresentationInOneLine() throws FontFormatException {
        for (boolean isTextFirst : new boolean[] { true, false }) {
            TextRender render = emoji().renderText(
                    isTextFirst ? TEXT_HEART + EMOJI_HEART : EMOJI_HEART + TEXT_HEART, COLOR);
            int text = isTextFirst ? 0 : 1;
            int emoji = 1 - text;
            assertEquals(List.of(HEART_GLYPH, HEART_GLYPH),
                    render.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
            assertEquals(new PixelBounds(6 * text + 1, -3, 6 * text + 6, 2), render.inkOf(text).orElseThrow());
            assertEquals(new PixelBounds(6 * emoji, -5, 6 * emoji + 5, 0), render.inkOf(emoji).orElseThrow());
            assertEquals(render.line().colorInkBounds(), render.ink());
            ColorImage image = render.image().orElseThrow();
            assertEquals(TEXT, image.colorAt(6 * text + 3, 1));
            assertEquals(0, image.colorAt(6 * text + 3, -5));
            assertEquals(RED, image.colorAt(6 * emoji + 3, -5));
            assertEquals(1, ColorText.describe(render, OptionalInt.of(emoji)).layers().size());
            assertEquals(0, ColorText.describe(render, OptionalInt.of(text)).layers().size());
        }
        assertTrue(emoji().renderText(TEXT_HEART, COLOR).image().isEmpty()); // nothing is in color
    }

    @Test
    void takesSupportedSequencesFromTheFallback() throws FontFormatException {
        ViewerFont emoji = emoji();
        TextRender render = plain().renderText("p\u2764" + TEXT_HEART + EMOJI_HEART, COLOR, Optional.of(emoji));
        assertEquals(List.of(false, false, false, true), render.glyphs().stream().map(render::isFallback).toList());
        assertEquals(List.of(), render.missingCodePoints());
        assertEquals(Optional.of("1 glyph from test.ttf"), FallbackText.used(render));
        assertEquals(RED, render.image().orElseThrow().colorAt(18, -1));
        TextScene scene = new TextScene(render, LineBackground.OFF, OptionalInt.empty());
        assertTrue(scene.describe(20, -1).startsWith(EMOJI_HEART + " U+2764 U+FE0F (fallback)"));
        assertTrue(scene.describe(14, 0).startsWith(TEXT_HEART + " U+2764 U+FE0E  "));
    }

    // Single glyphs

    @Test
    void opensTheSameGlyphOnItsOwn() throws FontFormatException {
        ViewerFont plain = plain();
        ViewerFont emoji = emoji();
        TextRender render = plain.renderText(
                TEXT_HEART + EMOJI_HEART + EMPTY_HEART + "\u2764", COLOR, Optional.of(emoji));
        ViewerFont[] fonts = { plain, emoji, emoji, plain };
        GlyphSelection[] selections = {
                selection(HEART_GLYPH, 0xFE0E, Support.UNSUPPORTED), selection(HEART_GLYPH, 0xFE0F, Support.DEFAULT),
                selection(EMPTY, 0xFE00, Support.ALTERNATE), new GlyphSelection(HEART_GLYPH, OptionalInt.of(HEART)) };
        for (int i = 0; i < fonts.length; i++) {
            PlacedGlyph glyph = render.glyphs().get(i);
            assertSame(fonts[i], render.fontOf(glyph, plain));
            assertEquals(selections[i], fonts[i].select(glyph.glyph()));
        }

        // In the emoji font itself, text presentation is not lost either.
        PlacedGlyph text = emoji.renderText(TEXT_HEART, COLOR).glyphs().getFirst();
        GlyphRender single = emoji.render(emoji.select(text.glyph()), COLOR);
        assertFalse(single.isColored());
        assertEquals(Optional.of(new OutlineBounds(100, -200, 600, 300)), single.bounds());
        assertEquals(OptionalInt.of(255), single.coverageAt(3, 1));
        assertEquals("This glyph takes the foreground color.", ColorText.describe(single).summary());
    }

    @Test
    void selectsSequencesInTheSingleGlyphMode() throws FontFormatException {
        ViewerFont emoji = emoji();
        GlyphSelection color = emoji.selectCharacter(HEART, OptionalInt.of(0xFE0F));
        assertEquals(selection(HEART_GLYPH, 0xFE0F, Support.DEFAULT), color);
        assertTrue(emoji.render(color, COLOR).isColored());
        assertFalse(emoji.render(emoji.selectCharacter(HEART, OptionalInt.of(0xFE0E)), COLOR).isColored());
        assertEquals(EMPTY, emoji.selectCharacter(HEART, OptionalInt.of(0xFE00)).glyphId());
        assertEquals(emoji.selectCodePoint(HEART), emoji.selectCharacter(HEART, OptionalInt.empty()));
        assertTrue(emoji.render(emoji.selectCodePoint(HEART), COLOR).isColored());
        assertTrue(emoji.selectCharacter('p', OptionalInt.of(0xFE0F)).isMissing());
        assertFalse(emoji.selectGlyph(HEART_GLYPH).isText()); // stepping through the glyphs drops the selector
    }

    private static GlyphSelection selection(int glyphId, int selector, Support support) {
        return new GlyphSelection(
                glyphId, OptionalInt.of(HEART), Optional.of(new Variation(selector, support)));
    }

    @Test
    void sidePanelExplainsTheSelector() throws FontFormatException {
        ControlPanel panel = new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ControlPanel.Listener.class }, (_, _, _) -> null));
        ViewerFont emoji = emoji();
        panel.showSelection(emoji, emoji.selectCharacter(HEART, OptionalInt.of(0xFE00)));
        assertTrue(notes(panel).stream().anyMatch(note -> note.startsWith("U+2764 U+FE00  HEAVY BLACK HEART\n")
                && note.contains("its own glyph")), notes(panel).toString());
        panel.showLineGlyph(emoji.renderText(TEXT_HEART, COLOR), OptionalInt.of(0));
        assertTrue(notes(panel).stream().anyMatch(note -> note.startsWith(TEXT_HEART + " U+2764 U+FE0E  ")
                && note.contains("does not list") && note.contains("color layers")), notes(panel).toString());
    }

    private static List<String> notes(Container container) {
        List<String> notes = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (component instanceof JTextArea note) {
                notes.add(note.getText());
            } else if (component instanceof Container child) {
                notes.addAll(notes(child));
            }
        }
        return notes;
    }

    // Limits and errors

    @Test
    void reportsMalformedGlyphsOfSequences() throws FontFormatException {
        ViewerFont emoji = emoji();
        FontFormatException e = assertThrows(FontFormatException.class,
                () -> plain().renderText("p" + MALFORMED_HEART, COLOR, Optional.of(emoji)));
        assertTrue(e.getMessage().startsWith(MALFORMED_HEART + " U+2764 U+FE01 from the fallback font uses "),
                e.getMessage());
        assertDoesNotThrow(() -> emoji.renderText("\u2764", COLOR));
    }

    /** Selectors decide which outline counts, whether it is simpler or more complex than the one of the character. */
    @Test
    void pointLimitAppliesToTheChosenGlyphs() throws FontFormatException {
        int points = 1100;
        ByteBuffer glyph = ByteBuffer.allocate(14 + points * 5);
        glyph.putShort((short) 1).position(10);
        glyph.putShort((short) (points - 1)).putShort((short) 0).put(new byte[points]);
        TestFont builder = new TestFont().map('c', 'c', 2, 'e', 'e', 1);
        short end = (short) (glyph.capacity() / 2);
        builder.tables.put("glyf", glyph);
        builder.tables.put("loca", ByteBuffer.allocate(10).putShort(6, end).putShort(8, end)); // all in glyph 2
        int count = TextRender.MAX_LENGTH / 2;
        assertTrue(count * points > TextRender.MAX_POINTS);

        ViewerFont complex = builder.variations('e', 2).open();
        assertEquals(count, complex.renderText("e".repeat(count), COLOR).glyphs().size());
        assertThrows(IllegalArgumentException.class, () -> complex.renderText("e\uFE00".repeat(count), COLOR));
        ViewerFont simple = builder.map('c', 'c', 2).variations('c', 1).open();
        assertEquals(count, simple.renderText("c\uFE00".repeat(count), COLOR).glyphs().size());
        assertThrows(IllegalArgumentException.class, () -> simple.renderText("c".repeat(count), COLOR));
    }
}
