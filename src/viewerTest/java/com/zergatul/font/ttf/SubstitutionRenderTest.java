package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with ligatures. At 10 pixels per em, "p" is a square from 1, -2 to 6, 3 and "s" is a space, see
 * {@link TextRenderTest}. All advances are 6. Most fonts combine two spaces into the square.
 */
class SubstitutionRenderTest {

    private static final int EMPTY = 1;
    private static final int SQUARE = 2;
    private static final int MALFORMED = 3;

    private static final RenderSettings OFF = settings(Kerning.NONE, Substitutions.NONE);
    private static final RenderSettings ON = settings(Kerning.NONE, Substitutions.STANDARD);

    private static RenderSettings settings(Kerning kerning, Substitutions substitutions) {
        return new RenderSettings(10, 4, 4, 1, 0, 0, kerning, substitutions, new Coloring(true, 0xFF102030, 0, 0));
    }

    private static TestFont builder() {
        return new TestFont().ligature(SQUARE, EMPTY, EMPTY);
    }

    @Test
    void drawsTheResult() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, builder());
        TextRender off = font.renderText("pssp", OFF);
        assertEquals(4, off.glyphs().size());
        assertEquals(OptionalInt.of(0), TextRenderTest.coverageAt(off, 8, 0));

        TextRender on = font.renderText("pssp", ON);
        assertEquals(List.of(SQUARE, SQUARE, SQUARE),
                on.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        assertEquals(18, on.logical().right(), 1e-12);
        assertEquals(new PixelBounds(7, -3, 12, 2), on.inkOf(1).orElseThrow());
        assertEquals(OptionalInt.of(255), TextRenderTest.coverageAt(on, 8, 0));
        assertEquals(OptionalInt.of(1), on.glyphAt(8, 0));
        assertTrue(new TextScene(on, LineBackground.OFF, OptionalInt.empty()).describe(8, 0)
                .startsWith("s U+0073 + s U+0073  "));
    }

    @Test
    void explainsTheSubstitutions() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, builder());
        assertEquals("Off. Every character has its own glyph.", SubstitutionText.summary(font.renderText("ss", OFF)));
        assertEquals("No glyphs substituted (GSUB).", SubstitutionText.summary(font.renderText("sps", ON)));
        assertEquals("No glyphs substituted (GSUB).", SubstitutionText.summary(font.renderText("", ON)));
        assertEquals("1 ligature substituted (GSUB).", SubstitutionText.summary(font.renderText("sss", ON)));
        assertEquals("2 ligatures substituted (GSUB).", SubstitutionText.summary(font.renderText("ssss", ON)));
        assertEquals("1 single glyph substituted (GSUB).", SubstitutionText.summary(
                TextRenderTest.font(600, new TestFont().ligature(SQUARE, EMPTY)).renderText("ps", ON)));
        ViewerFont plain = TextRenderTest.font(600);
        assertEquals("This font has no usable standard substitutions for Latin.",
                SubstitutionText.summary(plain.renderText("ss", ON)));

        ViewerFont fallback = builder().map('f', 'f', EMPTY).open();
        assertEquals("Primary  ·  This font has no usable standard substitutions for Latin.\n"
                + "Fallback  ·  1 ligature substituted (GSUB).",
                SubstitutionText.summary(plain.renderText("sff", ON, Optional.of(fallback))));
        assertEquals("Fallback  ·  1 ligature substituted (GSUB).",
                SubstitutionText.summary(plain.renderText("ff", ON, Optional.of(fallback))));
    }

    /** Here the space and the square stand for digits. */
    @Test
    void distinguishesMissingFeaturesFromThoseWithoutEffect() throws FontFormatException {
        TestFont builder = new TestFont().replace("tnum", EMPTY, SQUARE).replace("liga", SQUARE, 0);
        ViewerFont font = TextRenderTest.font(600, builder);
        Substitutions tabular = Substitutions.NONE.with(FigureSpacing.TABULAR);
        assertEquals("1 single glyph substituted (GSUB).", summary(font, "sp", tabular));
        assertEquals("No glyphs substituted (GSUB).", summary(font, "pp", tabular));
        assertEquals("1 single glyph substituted (GSUB). No usable onum in this font.",
                summary(font, "sp", tabular.with(FigureStyle.OLD_STYLE)));
        assertEquals("No glyphs substituted (GSUB). No usable dlig, lnum in this font.",
                summary(font, "??", tabular.with(FigureStyle.LINING).withDiscretionaryLigatures(true)));
        assertEquals("1 single glyph substituted (GSUB). No usable onum in this font. No effect on this text: tnum.",
                summary(font, "p", tabular.with(FigureStyle.OLD_STYLE).withStandardLigatures(true)));
        assertEquals("This font has no usable pnum, onum for Latin.", summary(font, "sp",
                Substitutions.NONE.with(FigureSpacing.PROPORTIONAL).with(FigureStyle.OLD_STYLE)));

        // Each font has its own features, and only its own part of the text counts.
        ViewerFont fallback = new TestFont().map('f', 'g', EMPTY).replace("onum", EMPTY, 0).open();
        RenderSettings settings = settings(Kerning.NONE, tabular.with(FigureStyle.OLD_STYLE));
        assertEquals("Primary  ·  1 single glyph substituted (GSUB). No usable onum in this font.\n"
                + "Fallback  ·  1 single glyph substituted (GSUB). No usable tnum in this font.",
                SubstitutionText.summary(font.renderText("fsg", settings, Optional.of(fallback))));
        assertEquals("Fallback  ·  No glyphs substituted (GSUB). No usable tnum in this font.",
                SubstitutionText.summary(font.renderText("g", settings, Optional.of(fallback))));
    }

    /** A feature that works in one run of a font is not reported because of another run. */
    @Test
    void effectsAreCombinedForAllRunsOfAFont() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().replace("tnum", EMPTY, 0).replace("lnum", SQUARE, 0));
        ViewerFont fallback = new TestFont().map('f', 'f', EMPTY).open();
        RenderSettings settings = settings(
                Kerning.NONE, Substitutions.NONE.with(FigureSpacing.TABULAR).with(FigureStyle.LINING));
        TextRender render = font.renderText("sfp", settings, Optional.of(fallback));
        assertEquals(List.of(Set.of("tnum"), Set.of(), Set.of("lnum")),
                render.runs().stream().map(ResolvedRun::effectiveFeatures).toList());
        assertEquals("Primary  ·  2 single glyphs substituted (GSUB).\n"
                + "Fallback  ·  This font has no usable tnum, lnum for Latin.", SubstitutionText.summary(render));
    }

    private static String summary(ViewerFont font, String text, Substitutions substitutions)
            throws FontFormatException {
        return SubstitutionText.summary(font.renderText(text, settings(Kerning.NONE, substitutions)));
    }

    @Test
    void reportsTheMatchingLimitSeparatelyFromMissingFeatures() throws FontFormatException {
        TestFont builder = builder();
        // Repeat the reference to the same ligature. A lone s will try every one and exhaust the budget.
        int count = GsubSubstitution.MAX_STEPS_PER_GLYPH;
        ByteBuffer original = builder.tables.get("GSUB");
        int set = original.limit() - 10; // count, offset, result, component count and second component
        ByteBuffer table = ByteBuffer.allocate(original.limit() + 2 * (count - 1));
        table.put(original.slice(0, set)).putShort((short) count);
        for (int i = 0; i < count; i++) {
            table.putShort((short) (2 + 2 * count));
        }
        builder.tables.put("GSUB", table.put(original.position(set + 4)).flip());
        ViewerFont font = TextRenderTest.font(600, builder);
        assertTrue(SubstitutionText.summary(font.renderText("s", ON)).contains("matching limit"));
        assertEquals("1 ligature substituted (GSUB).", SubstitutionText.summary(font.renderText("ss", ON)));
    }

    @Test
    void sidePanelShowsInputAndResult() throws FontFormatException {
        ControlPanel panel = new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ControlPanel.Listener.class }, (_, _, _) -> null));
        panel.showLineGlyph(TextRenderTest.font(600, builder()).renderText("pss\uFE0E", ON), OptionalInt.of(1));
        List<String> texts = texts(panel);
        assertTrue(texts.contains("Ligature of 2 characters:\n"
                + "s U+0073  (glyph 1)\ns\uFE0E U+0073 U+FE0E  (glyph 1)"), texts.toString());
        assertTrue(texts.contains("2  (2 of 2)"), texts.toString()); // the resulting glyph
        assertTrue(texts.contains("1 ligature substituted (GSUB)."), texts.toString());

        ViewerFont single = TextRenderTest.font(600, new TestFont().ligature(SQUARE, EMPTY));
        panel.showLineGlyph(single.renderText("s", ON), OptionalInt.of(0));
        assertTrue(texts(panel).contains("s U+0073  LATIN SMALL LETTER S\nSubstituted for glyph 1."),
                texts(panel).toString());

        ViewerFont long14 = TextRenderTest.font(600, new TestFont().ligature(
                SQUARE, EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, EMPTY,
                EMPTY, EMPTY, EMPTY, EMPTY, EMPTY, EMPTY));
        TextRender render = long14.renderText("s".repeat(14), ON);
        assertEquals(1, render.glyphs().size());
        assertTrue(SubstitutionText.ligature(render.glyphs().getFirst().glyph()).endsWith("(glyph 1)\n… and 2 more"));
        assertTrue(GlyphInput.describe(render.glyphs().getFirst().glyph()).endsWith("s U+0073 + 8 more"));
    }

    private static List<String> texts(Container container) {
        List<String> texts = new ArrayList<>();
        for (Component component : container.getComponents()) {
            switch (component) {
                case JTextComponent text -> texts.add(text.getText());
                case JLabel label -> texts.add(label.getText());
                case Container child -> texts.addAll(texts(child));
                default -> {}
            }
        }
        return texts;
    }

    @Test
    void contextualReplacementsAreSingleGlyphs() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().replaceBefore(EMPTY, SQUARE, SQUARE));
        TextRender render = font.renderText("ssps", ON);
        assertEquals(List.of(EMPTY, SQUARE, SQUARE, EMPTY),
                render.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        assertEquals("1 single glyph substituted (GSUB).", SubstitutionText.summary(render));
        ControlPanel panel = new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ControlPanel.Listener.class }, (_, _, _) -> null));
        panel.showLineGlyph(render, OptionalInt.of(1));
        assertTrue(texts(panel).contains("s U+0073  LATIN SMALL LETTER S\nSubstituted for glyph 1."),
                texts(panel).toString());
        assertEquals(new GlyphSelection(SQUARE, OptionalInt.of('p')), font.select(render.glyphs().get(1).glyph()));
    }

    @Test
    void selectionFollowsTheCharacters() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, builder());
        TextRender off = font.renderText("pssp", OFF);
        TextRender on = font.renderText("pssp", ON);
        int[] expected = { 0, 1, 1, 2 };
        for (int i = 0; i < expected.length; i++) {
            TextRender.Selection selected = off.selectionAt(i);
            assertEquals(OptionalInt.of(expected[i]), on.find(selected));
            assertEquals(OptionalInt.of(i), off.find(selected)); // the same character again after switching back
        }
        assertEquals(OptionalInt.of(1), off.find(on.selectionAt(1)));
        assertEquals(OptionalInt.empty(), on.find(font.renderText("ppp", OFF).selectionAt(2)));
    }

    @Test
    void opensTheResultInTheSingleGlyphView() throws FontFormatException {
        TestFont builder = builder().colors(new int[][] { { SQUARE, 0, 1 } }, new int[][] { { 0, 0 } }, -1, -1);
        ViewerFont font = TextRenderTest.font(600, builder);
        GlyphSelection selection = font.select(font.renderText("ss", ON).glyphs().getFirst().glyph());
        assertEquals(new GlyphSelection(SQUARE, OptionalInt.of('p')), selection); // not "s", which has another glyph
        assertTrue(font.render(selection, ON).isColored());

        // The selector belongs to a character of the ligature, but the glyph still has no color.
        TextRender text = font.renderText("ss\uFE0E", ON);
        assertTrue(text.image().isEmpty());
        GlyphSelection withoutColor = font.select(text.glyphs().getFirst().glyph());
        assertEquals(new GlyphSelection(SQUARE, OptionalInt.of('p'), Optional.empty(), true), withoutColor);
        assertFalse(font.render(withoutColor, ON).isColored());

        // Glyph 0 is the result here, and not a sign of a missing character.
        TestFont unmapped = new TestFont().ligature(0, EMPTY, EMPTY);
        TextRender notdef = TextRenderTest.font(600, unmapped).renderText("ss", ON);
        assertEquals(new GlyphSelection(0, OptionalInt.empty()), font.select(notdef.glyphs().getFirst().glyph()));
        assertEquals(Optional.empty(), FallbackText.missing(notdef));
    }

    @Test
    void missingCharactersAreReportedEvenIfTheyAreSubstituted() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().ligature(SQUARE, EMPTY, 0));
        TextRender render = font.renderText("s?", ON);
        assertEquals(1, render.glyphs().size());
        assertTrue(TextRender.isMissing(render.glyphs().getFirst()));
        assertEquals(Optional.of("Not in this font: ? U+003F"), FallbackText.missing(render));
        assertEquals(Optional.of("Not in this font, shown as .notdef (glyph 0): ? U+003F"),
                FallbackText.missing(font.renderText("s?", OFF)));
        assertTrue(SubstitutionText.ligature(render.glyphs().getFirst().glyph()).endsWith("? U+003F  (missing)"));
    }

    @Test
    void kerningPairsNameAllCharacters() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, builder().kern(SQUARE, SQUARE, -200));
        TextRender render = font.renderText("pss", settings(Kerning.LEGACY, Substitutions.STANDARD));
        assertEquals(List.of(0, 1), List.of(render.pairs().getFirst().left(), render.pairs().getFirst().right()));
        assertEquals("p + ss:  -200 units (-2.00 px)", KerningText.summary(render, render.pairs().getFirst()));
    }

    /** What counts is the glyph that is kept, whether it is simpler or more complex than those of the characters. */
    @Test
    void pointLimitAppliesToTheResult() throws FontFormatException {
        int points = 1100;
        ByteBuffer glyph = ByteBuffer.allocate(14 + points * 5);
        glyph.putShort((short) 1).position(10);
        glyph.putShort((short) (points - 1)).putShort((short) 0).put(new byte[points]);
        short end = (short) (glyph.capacity() / 2);
        ByteBuffer loca = ByteBuffer.allocate(10).putShort(6, end).putShort(8, end); // all in glyph 2
        int count = TextRender.MAX_LENGTH / 2;
        assertTrue(count * points > TextRender.MAX_POINTS);

        TestFont complexResult = new TestFont().ligature(SQUARE, EMPTY, EMPTY);
        TestFont simpleResult = new TestFont().ligature(EMPTY, SQUARE, SQUARE);
        for (TestFont builder : List.of(complexResult, simpleResult)) {
            builder.tables.put("glyf", glyph);
            builder.tables.put("loca", loca);
        }
        ViewerFont complex = TextRenderTest.font(600, complexResult);
        assertEquals(2 * count, complex.renderText("ss".repeat(count), OFF).glyphs().size());
        assertThrows(IllegalArgumentException.class, () -> complex.renderText("ss".repeat(count), ON));
        ViewerFont simple = TextRenderTest.font(600, simpleResult);
        assertEquals(count, simple.renderText("pp".repeat(count), ON).glyphs().size());
        assertThrows(IllegalArgumentException.class, () -> simple.renderText("pp".repeat(count), OFF));
    }

    @Test
    void reportsMalformedResults() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().ligature(MALFORMED, EMPTY, EMPTY));
        FontFormatException e = assertThrows(FontFormatException.class, () -> font.renderText("pss", ON));
        assertTrue(e.getMessage().startsWith("s U+0073 + s U+0073 uses "), e.getMessage());
        assertDoesNotThrow(() -> font.renderText("pss", OFF));
    }
}
