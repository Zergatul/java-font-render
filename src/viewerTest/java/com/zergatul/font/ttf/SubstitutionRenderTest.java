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

    // Expansions. The space becomes two squares here, and the square a space and itself with c2sc.

    private static final RenderSettings EXPANDED = settings(
            Kerning.NONE, Substitutions.NONE.withLowercaseSmallCaps(true));

    private static TestFont expanding() {
        return new TestFont().replace("smcp", EMPTY, SQUARE, 0, SQUARE).replace("c2sc", SQUARE, SQUARE, EMPTY);
    }

    @Test
    void drawsAndExplainsExpandedGlyphs() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, expanding());
        TextRender render = font.renderText("psp", EXPANDED);
        assertEquals(List.of(SQUARE, SQUARE, 0, SQUARE, SQUARE),
                render.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        assertEquals(30, render.logical().right(), 1e-12);
        assertEquals(OptionalInt.of(3), render.glyphAt(20, 0));
        assertEquals("1 character expanded into 3 glyphs (GSUB).", SubstitutionText.summary(render));
        // The other feature expands both squares of each character again.
        assertEquals("2 characters expanded into 10 glyphs (GSUB).",
                summary(font, "ss", Substitutions.NONE.withLowercaseSmallCaps(true).withUppercaseSmallCaps(true)));
        assertEquals("1 single glyph substituted, 1 character expanded into 2 glyphs (GSUB). "
                + "No usable dlig in this font. No effect on this text: liga.",
                summary(TextRenderTest.font(600, new TestFont().replace("c2sc", SQUARE, SQUARE, SQUARE)
                        .replace("smcp", EMPTY, 0).replace("liga", 0, 0)), "ps", Substitutions.STANDARD
                        .withDiscretionaryLigatures(true).withLowercaseSmallCaps(true).withUppercaseSmallCaps(true)));
    }

    @Test
    void aLigatureCanShareOnlyItsSecondCharacter() throws FontFormatException {
        // The first part of s joins p. Only s belongs to both output glyphs.
        ViewerFont font = TextRenderTest.font(600, new TestFont()
                .replace("smcp", EMPTY, EMPTY, SQUARE).ligature(SQUARE, SQUARE, EMPTY));
        TextRender render = font.renderText("ps", settings(Kerning.NONE,
                Substitutions.STANDARD.withLowercaseSmallCaps(true)));
        assertEquals(Optional.empty(), render.part(0));
        assertEquals(Optional.of("2 of 2"), render.part(1));
        assertEquals(OptionalInt.of(1), render.find(render.selectionAt(1)));
        assertEquals("2 glyphs share source characters (GSUB).", SubstitutionText.summary(render));
    }

    @Test
    void sidePanelTellsPartsApart() throws FontFormatException {
        ControlPanel panel = new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ControlPanel.Listener.class }, (_, _, _) -> null));
        TextRender render = TextRenderTest.font(600, expanding()).renderText("ps\uFE0E", EXPANDED);
        for (int part = 1; part <= 3; part++) {
            panel.showLineGlyph(render, OptionalInt.of(part));
            String text = texts(panel).stream().filter(note -> note.contains("Expanded")).findFirst().orElseThrow();
            assertTrue(text.startsWith("s\uFE0E U+0073 U+FE0E  LATIN SMALL LETTER S\n"), text);
            assertTrue(text.endsWith(
                    "\nExpanded from glyph 1.\nGlyph " + part + " of 3 for s\uFE0E U+0073 U+FE0E."), text);
        }
        panel.showLineGlyph(render, OptionalInt.of(0)); // not a part of anything
        assertTrue(texts(panel).stream().noneMatch(note -> note.contains("Expanded") || note.contains("Glyph 1 of")));
    }

    @Test
    void countsMissingCharactersOnce() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().replace("smcp", 0, 0, 0, SQUARE));
        TextRender render = font.renderText("?p!?", EXPANDED);
        assertEquals(10, render.glyphs().size());
        assertEquals(List.of((int) '?', (int) '!'), render.missingCodePoints());
        assertEquals(List.of(true, true, true, false, true, true, true, true, true, true),
                render.glyphs().stream().map(TextRender::isMissing).toList());
        assertEquals(Optional.of("Not in this font: ? U+003F, ! U+0021"), FallbackText.missing(render));
        assertEquals("3 characters expanded into 9 glyphs (GSUB).", SubstitutionText.summary(render));
    }

    @Test
    void selectionReturnsToTheSamePart() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, expanding());
        TextRender on = font.renderText("pssp", EXPANDED);
        TextRender off = font.renderText("pssp", OFF);
        int[] characters = { 0, 1, 1, 1, 2, 2, 2, 3 };
        assertEquals(characters.length, on.glyphs().size());
        for (int i = 0; i < characters.length; i++) {
            TextRender.Selection selected = on.selectionAt(i);
            assertEquals(OptionalInt.of(i), on.find(selected)); // also makes stepping through the line work
            assertEquals(OptionalInt.of(i), font.renderText("pssp", EXPANDED).find(selected));
            assertEquals(OptionalInt.of(characters[i]), off.find(selected));
        }
        assertEquals(OptionalInt.of(4), on.find(off.selectionAt(2))); // the first part
        assertEquals(OptionalInt.empty(), font.renderText("ppp", EXPANDED).find(on.selectionAt(3)));
        // Another font can have fewer parts.
        TextRender fewer = TextRenderTest.font(600, new TestFont().replace("smcp", EMPTY, 0, SQUARE))
                .renderText("pssp", EXPANDED);
        assertEquals(OptionalInt.of(2), fewer.find(on.selectionAt(3)));
    }

    @Test
    void opensExactlyTheSelectedPart() throws FontFormatException {
        // The second part is the original glyph, but the first one is not.
        ViewerFont font = TextRenderTest.font(600, new TestFont().replace("smcp", EMPTY, SQUARE, EMPTY, 0));
        TextRender render = font.renderText("s", EXPANDED);
        assertEquals(List.of(new GlyphSelection(SQUARE, OptionalInt.of('p')),
                new GlyphSelection(EMPTY, OptionalInt.of('s')), new GlyphSelection(0, OptionalInt.empty())),
                render.glyphs().stream().map(glyph -> font.select(glyph.glyph())).toList());
        assertTrue(font.renderText("s\uFE0E", EXPANDED).glyphs().stream()
                .allMatch(glyph -> font.select(glyph.glyph()).isText()));
    }

    @Test
    void kerningPairsNumberTheParts() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().replace("smcp", EMPTY, EMPTY, SQUARE)
                .kern(EMPTY, SQUARE, -200, SQUARE, SQUARE, -100));
        TextRender render = font.renderText("sp", settings(
                Kerning.LEGACY, Substitutions.NONE.withLowercaseSmallCaps(true)));
        assertEquals(List.of("s (1 of 2) + s (2 of 2):  -200 units (-2.00 px)",
                        "s (2 of 2) + p:  -100 units (-1.00 px)"),
                render.pairs().stream().map(pair -> KerningText.summary(render, pair)).toList());
        assertEquals(OptionalInt.of(1), render.find(render.selectionAt(render.pairs().getFirst().right())));
    }

    @Test
    void fallbackFontsExpandTheirOwnGlyphs() throws FontFormatException {
        ViewerFont fallback = new TestFont().map('f', 'f', EMPTY).replace("smcp", EMPTY, SQUARE, SQUARE).open();
        TextRender render = TextRenderTest.font(600).renderText("sfs", EXPANDED, Optional.of(fallback));
        assertEquals(List.of(false, true, true, false), render.glyphs().stream().map(render::isFallback).toList());
        assertEquals(Optional.of("2 glyphs from " + fallback.name()), FallbackText.used(render));
        assertEquals("Primary  ·  This font has no usable smcp for Latin.\n"
                + "Fallback  ·  1 character expanded into 2 glyphs (GSUB).", SubstitutionText.summary(render));
    }

    // Positions of the same features

    @Test
    void positionsAreExplainedSeparatelyFromSubstitutionsAndKerning() throws FontFormatException {
        // The feature also exists in GSUB in the second font, where it replaces the space by the square.
        ViewerFont only = TextRenderTest.font(600, new TestFont().position("smcp", SQUARE, 0, 200, 100));
        ViewerFont both = TextRenderTest.font(600, new TestFont().position("smcp", SQUARE, 0, 200, 100)
                .replace("smcp", EMPTY, SQUARE));
        assertEquals("No glyphs substituted (GSUB). 2 glyphs positioned (GPOS).",
                SubstitutionText.summary(only.renderText("psp", EXPANDED)));
        assertEquals("1 single glyph substituted (GSUB). 3 glyphs positioned (GPOS).",
                SubstitutionText.summary(both.renderText("psp", EXPANDED)));
        assertEquals("No glyphs substituted (GSUB).", SubstitutionText.summary(only.renderText("s", EXPANDED)));
        assertEquals("This font has no usable tnum for Latin.",
                summary(only, "p", Substitutions.NONE.with(FigureSpacing.TABULAR)));
        assertEquals("No glyphs substituted (GSUB). 1 glyph positioned (GPOS). No usable liga in this font.",
                summary(only, "p", Substitutions.STANDARD.withLowercaseSmallCaps(true)));
        ViewerFont two = TextRenderTest.font(600, new TestFont().position("smcp", SQUARE, 0, 200, 0)
                .position("tnum", EMPTY, 0, 0, 50));
        assertEquals("No glyphs substituted (GSUB). 1 glyph positioned (GPOS). No effect on this text: tnum.",
                summary(two, "p", Substitutions.NONE.with(FigureSpacing.TABULAR).withLowercaseSmallCaps(true)));

        TextRender render = only.renderText("pp", EXPANDED);
        assertEquals(new PixelBounds(1, -5, 13, 0), render.ink().orElseThrow()); // 2 pixels higher, 1 further apart
        assertEquals(0, render.adjustedGlyphs());
        assertEquals(0, render.kerning());
        assertEquals(2, render.positioning(), 1e-12);
        assertEquals(List.of(), render.pairs());
        assertEquals("Off. Only the selected features position glyphs.", ControlPanel.describeKerning(render));
        assertEquals("Sum of the advance widths 12.00 px and feature positioning 2.00 px",
                MeasurementBar.describeAdvance(render));
        assertEquals("Sum of the advance widths, without any kerning",
                MeasurementBar.describeAdvance(only.renderText("pp", OFF)));

        RenderSettings settings = settings(Kerning.LEGACY, EXPANDED.substitutions());
        assertEquals("This font has no usable kern table.",
                ControlPanel.describeKerning(only.renderText("p", settings)));
    }

    @Test
    void positionsAndKerningOfTheSameLineAreKeptApart() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().position("smcp", SQUARE, 0, 200, 100)
                .positionPair("smcp", SQUARE, SQUARE, 0, 0, 50)
                .positionPair("kern", SQUARE, EMPTY, 0, 0, -300));
        TextRender render = font.renderText("pps", settings(Kerning.AUTO, EXPANDED.substitutions()));
        assertEquals("1 glyph adjusted, -3.00 px in total (GPOS).", ControlPanel.describeKerning(render));
        assertEquals("No glyphs substituted (GSUB). 2 glyphs positioned (GPOS).", SubstitutionText.summary(render));
        assertEquals("Sum of the advance widths 18.00 px, kerning -3.00 px and feature positioning 2.50 px",
                MeasurementBar.describeAdvance(render));
        assertEquals(1, render.pairs().size()); // the other one belongs to the feature
        KerningPair pair = render.pairs().getFirst();
        assertEquals(List.of(1, 2), List.of(pair.left(), pair.right()));
        assertEquals("p + s:  -300 units (-3.00 px)", KerningText.summary(render, pair));
        assertTrue(KerningText.details(render, pair).endsWith("All kerning before s:  -300 units (-3.00 px)"));

        ControlPanel panel = new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { ControlPanel.Listener.class }, (_, _, _) -> null));
        panel.showLineGlyph(render, OptionalInt.of(1));
        List<String> texts = texts(panel);
        assertTrue(texts.contains("p U+0070  LATIN SMALL LETTER P\nPositioned by features:  advance +100, y +200"),
                texts.toString());
        assertTrue(texts.contains("-3 px  (-300 units)"), texts.toString());
        panel.showLineGlyph(render, OptionalInt.of(2));
        assertTrue(texts(panel).stream().noneMatch(text -> text.contains("Positioned by")));
    }

    /** Neither a feature nor single adjustments of the kerning have pairs, but this is not because of too many. */
    @Test
    void singleAdjustmentsOfTheKerningHaveNoPairs() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().position("kern", SQUARE, 0, 0, -100));
        assertEquals("2 glyphs adjusted, -2.00 px in total (GPOS).",
                ControlPanel.describeKerning(font.renderText("pp", settings(Kerning.GPOS, Substitutions.NONE))));
    }

    @Test
    void fontsAreDescribedSeparately() throws FontFormatException {
        ViewerFont fallback = new TestFont().map('f', 'f', SQUARE).position("smcp", SQUARE, 0, 200, 0).open();
        TextRender render = TextRenderTest.font(600).renderText("pfp", EXPANDED, Optional.of(fallback));
        assertEquals("Primary  ·  This font has no usable smcp for Latin.\n"
                + "Fallback  ·  No glyphs substituted (GSUB). 1 glyph positioned (GPOS).",
                SubstitutionText.summary(render));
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
