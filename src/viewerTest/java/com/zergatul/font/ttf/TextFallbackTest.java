package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with a fallback font. At 10 pixels per em, "p" of the primary font is a square from 1, -2 to 6, 3 with an
 * advance of 6, see {@link TextRenderTest}. The fallback font has twice as many units per em and "f" for the same
 * glyph, which is therefore half as large.
 */
class TextFallbackTest {

    private static final RenderSettings SETTINGS = settings(Kerning.NONE);

    private static ViewerFont fallback(TestFont builder) throws FontFormatException {
        builder.map('f', 'f', 2, 'm', 'm', 3); // the malformed glyph
        builder.tables.get("head").putShort(18, (short) 2000);
        builder.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) 600)); // 3 pixels
        return builder.open();
    }

    private static TextRender render(String text, RenderSettings settings) throws FontFormatException {
        return TextRenderTest.kernedFont(600, -200).renderText(
                text, settings, Optional.of(fallback(new TestFont().kern(2, 2, -200))));
    }

    private static RenderSettings settings(Kerning kerning) {
        return new RenderSettings(10, 4, 4, 1, 0, 0, kerning);
    }

    @Test
    void sameGlyphIdsOfDifferentFontsHaveTheirOwnShapes() throws FontFormatException {
        TextRender render = render("pfp", SETTINGS);
        assertEquals(List.of(2, 2, 2), render.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        assertEquals(List.of(false, true, false), render.glyphs().stream().map(render::isFallback).toList());
        assertEquals(new PixelBounds(1, -3, 6, 2), render.inkOf(0).orElseThrow());
        assertEquals(new PixelBounds(6.5, -1.5, 9, 1), render.inkOf(1).orElseThrow());
        assertEquals(new PixelBounds(10, -3, 15, 2), render.inkOf(2).orElseThrow());
        assertEquals(15, render.logical().right(), 1e-12);
        assertEquals(render.line().inkBounds(), render.ink());

        assertEquals(OptionalInt.of(255), TextRenderTest.coverageAt(render, 7, 0));
        assertEquals(OptionalInt.of(0), TextRenderTest.coverageAt(render, 7, -3)); // above the smaller square
        assertEquals(OptionalInt.of(255), TextRenderTest.coverageAt(render, 10, -3));
        assertEquals(OptionalInt.of(1), render.glyphAt(7.5, 0));
        TextScene scene = scene(render);
        assertEquals(new OutlineBounds(-1, -9, 16, 3), scene.viewArea());
        assertTrue(scene.describe(7.5, 0).startsWith("f U+0066 (fallback)"));
        assertFalse(scene.describe(3, 0).contains("fallback"));
    }

    @Test
    void opensAGlyphInTheFontThatItComesFrom() throws FontFormatException {
        ViewerFont primary = TextRenderTest.font(600);
        ViewerFont fallback = fallback(new TestFont());
        TextRender render = primary.renderText("pf?\uD83D", SETTINGS, Optional.of(fallback));
        ViewerFont[] fonts = { primary, fallback, primary, primary };
        GlyphSelection[] selections = {
                new GlyphSelection(2, OptionalInt.of('p')), new GlyphSelection(2, OptionalInt.of('f')),
                new GlyphSelection(0, OptionalInt.of('?')), new GlyphSelection(0, OptionalInt.empty()) };
        for (int i = 0; i < fonts.length; i++) {
            PlacedGlyph glyph = render.glyphs().get(i);
            assertSame(fonts[i], render.fontOf(glyph, primary));
            assertEquals(selections[i], fonts[i].select(glyph.glyph()));
        }
    }

    @Test
    void tellsFallbackAndMissingCharactersApart() throws FontFormatException {
        ViewerFont primary = TextRenderTest.font(600);
        TextRender render = render("pff?", SETTINGS);
        assertEquals(List.of((int) '?'), render.missingCodePoints());
        assertEquals(Optional.of("2 glyphs from test.ttf"), FallbackText.used(render));
        assertEquals(Optional.of("Neither in this font nor in the fallback, shown as .notdef (glyph 0): ? U+003F"
                + "  ·  2 glyphs from test.ttf"), FallbackText.missing(render));
        assertEquals("Primary font", FallbackText.source(render, render.glyphs().get(0)));
        assertEquals("test.ttf (fallback)", FallbackText.source(render, render.glyphs().get(1)));
        assertEquals("Primary font", FallbackText.source(render, render.glyphs().get(3)));

        TextRender without = primary.renderText("pf", SETTINGS);
        assertEquals(Optional.of("Not in this font, shown as .notdef (glyph 0): f U+0066"),
                FallbackText.missing(without));
        assertEquals(Optional.empty(), FallbackText.used(without));
        assertEquals(Optional.empty(), FallbackText.missing(render("pf", SETTINGS)));

        // Without any mapping in the primary font, the fallback still applies.
        TextRender unmapped = new TestFont().open().renderText("f", SETTINGS, Optional.of(fallback(new TestFont())));
        assertEquals(Optional.empty(), FallbackText.missing(unmapped));
        assertTrue(FallbackText.missing(new TestFont().open().renderText("f", SETTINGS)).orElseThrow()
                .startsWith("This font has no supported Unicode mapping"));
    }

    /** The primary font has "s" and "p". The fallback has "s" and an acute accent that can also stack. */
    private static TextRender marked(String text, FallbackStrategy strategy) throws FontFormatException {
        TestFont primary = new TestFont().map('p', 'p', 2, 's', 's', 1);
        TestFont fallback = new TestFont().map('s', 's', 1, 0x301, 0x301, 2).mark(2, 350, -10, 1, 300, 500)
                .stackedMark(2, 350, -10, 2, 350, 490);
        return primary.open().renderText(text, new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.NONE, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED, Coloring.MONOCHROME, strategy), Optional.of(fallback.open()));
    }

    @Test
    void comparesBothStrategies() throws FontFormatException {
        String text = "ss\u0301\u0301p\u0301s\u0302";
        TextRender separate = marked(text, FallbackStrategy.CHARACTER);
        assertEquals(List.of(false, false, true, true, false, true, false, false),
                separate.glyphs().stream().map(separate::isFallback).toList());
        assertEquals("""
                Every character uses the first font that has it.
                3 base characters with marks:  2 split, 1 incomplete.""",
                FallbackText.strategy(separate, OptionalInt.empty()));
        TextRender kept = marked(text, FallbackStrategy.COMBINING_SEQUENCE);
        assertEquals(List.of(false, true, true, true, false, true, false, false),
                kept.glyphs().stream().map(kept::isFallback).toList());
        assertEquals("""
                A base character and its marks use the first font that has all of them.
                3 base characters with marks:  1 fallback, 1 split, 1 incomplete.""",
                FallbackText.strategy(kept, OptionalInt.empty()));
        assertEquals(1, separate.glyphs().stream().filter(glyph -> glyph.glyph().attachment().isPresent()).count());
        assertEquals(List.of(1, 2), kept.glyphs().stream()
                .flatMap(glyph -> glyph.glyph().attachment().stream()).map(MarkAttachment::base).toList());
        // The same character stays selected.
        assertEquals(OptionalInt.of(2), kept.find(separate.selectionAt(2)));
    }

    @Test
    void explainsWhereGlyphsComeFrom() throws FontFormatException {
        String text = "ss\u0301p\u0301\u0301";
        TextRender separate = marked(text, FallbackStrategy.CHARACTER);
        String apart = "uses a different font from s U+0073, so it cannot attach to it.";
        assertEquals(List.of("", "", apart), reasons(separate).subList(0, 3));
        TextRender kept = marked(text, FallbackStrategy.COMBINING_SEQUENCE);
        String moved = "also in the primary font, but kept together with its sequence.";
        apart = apart.replace("s U+0073", "p U+0070");
        assertEquals(List.of("", moved, "", "", apart, apart), reasons(kept));
        // Neither a character that only the fallback has, nor a mark without a base character is special.
        assertEquals(List.of(""), reasons(marked("\u0301", FallbackStrategy.COMBINING_SEQUENCE)));
    }

    /** Returns the explanation of each glyph without the part that is the same for the whole line. */
    private static List<String> reasons(TextRender render) {
        String line = FallbackText.strategy(render, OptionalInt.empty());
        return IntStream.range(0, render.glyphs().size()).mapToObj(i -> {
            String text = FallbackText.strategy(render, OptionalInt.of(i));
            assertTrue(text.startsWith(line));
            return text.substring(line.length()).replace("\nSelected:  ", "");
        }).toList();
    }

    @Test
    void explainsStrategiesWithoutAnEffect() throws FontFormatException {
        assertEquals("Every character uses the first font that has it.\n"
                + "This text has no separate marks after a base character.",
                FallbackText.strategy(marked("\u0301", FallbackStrategy.CHARACTER), OptionalInt.of(0)));
        TextRender alone = TextRenderTest.font(600).renderText("p\u0301", SETTINGS);
        assertEquals("Every character uses the first font that has it.\nNo effect without a fallback font.",
                FallbackText.strategy(alone, OptionalInt.empty()));
        assertEquals(List.of("", ""), reasons(alone));
    }

    @Test
    void explainsTheKerningOfBothFonts() throws FontFormatException {
        // The same adjustment is 2 pixels in the primary font and 1 pixel in the other one.
        TextRender render = render("ppffpp", settings(Kerning.LEGACY));
        assertEquals(-5, render.kerning(), 1e-12);
        assertEquals("Primary  ·  2 glyphs adjusted, -4.00 px in total (kern table).\n"
                + "Fallback  ·  1 glyph adjusted, -1.00 px in total (kern table).", ControlPanel.describeKerning(render));
        assertEquals(List.of(List.of(0, 1), List.of(2, 3), List.of(4, 5)),
                render.pairs().stream().map(pair -> List.of(pair.left(), pair.right())).toList());

        KerningPair pair = render.pairs().get(1);
        assertEquals("f + f:  -200 units (-1.00 px)", KerningText.summary(render, pair));
        assertEquals("""
                Font:  test.ttf (fallback)
                kern table, subtable 0
                Listed glyph pair
                f:  advance -200
                f:  no values

                All kerning before f:  -3.00 px""", KerningText.details(render, pair));
        assertTrue(KerningText.details(render, render.pairs().getFirst())
                .endsWith("All kerning before p:  -200 units (-2.00 px)"));

        TextRender gpos = render("pf", settings(Kerning.GPOS));
        assertEquals("Primary  ·  This font has no supported GPOS kerning for Latin.\n"
                + "Fallback  ·  This font has no supported GPOS kerning for Latin.", ControlPanel.describeKerning(gpos));
    }

    @Test
    void reportsKerningOnlyForFontsInUse() throws FontFormatException {
        String adjusted = "Fallback  ·  1 glyph adjusted, -1.00 px in total (kern table).";
        assertEquals(adjusted, ControlPanel.describeKerning(render("ff", settings(Kerning.AUTO))));
        assertEquals("Primary  ·  No pairs adjusted (kern table).\n" + adjusted,
                ControlPanel.describeKerning(render("pff", settings(Kerning.AUTO))));
    }

    @Test
    void selectionFollowsTheCharacterWhenFallbackIsCleared() throws FontFormatException {
        TextRender.Selection selected = render("pf", SETTINGS).selectionAt(1);
        TextRender cleared = TextRenderTest.font(600).renderText("pf", SETTINGS);
        assertEquals(OptionalInt.of(1), cleared.find(selected));
        assertTrue(TextRender.isMissing(cleared.glyphs().get(1)));
    }

    @Test
    void showsAnUnkernedFallbackGlyphAtItsOwnScale() throws FontFormatException {
        // The second "f" is drawn from 14.5 to 17, and would be from 15.5 to 18 without the pair.
        RenderSettings settings = new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.LEGACY);
        TextRender render = TextRenderTest.font(1200).renderText(
                "pff", settings, Optional.of(fallback(new TestFont().kern(2, 2, -200))));
        assertEquals(new PixelBounds(14.5, -1.5, 17, 1), render.inkOf(2).orElseThrow());
        TextScene scene = new TextScene(
                render, LineBackground.OFF, OptionalInt.empty(), Optional.of(render.pairs().getFirst()));
        Viewport viewport = new Viewport(20, -160, 100);
        BufferedImage hidden = paint(scene, viewport, Set.of());
        BufferedImage shown = paint(scene, viewport, Set.of(Overlay.KERNING_PAIR));
        int y = 90;
        assertEquals(Color.WHITE.getRGB(), hidden.getRGB(190, y)); // at 17.5
        assertNotEquals(shown.getRGB(190, y), shown.getRGB(210, y)); // at 18.5, outside of the dashed square
    }

    @Test
    void highlightsFallbackAndMissingGlyphsDifferently() throws FontFormatException {
        TextRender render = render("pf?", SETTINGS); // advances from 0 to 6, 9 and 15
        Viewport viewport = new Viewport(10, 10, 100);
        BufferedImage plain = paint(scene(render), viewport, Set.of());
        BufferedImage fallback = paint(scene(render), viewport, EnumSet.of(Overlay.FALLBACK_GLYPHS));
        BufferedImage missing = paint(scene(render), viewport, EnumSet.of(Overlay.MISSING_GLYPHS));
        int y = 35; // above all ink
        int[] columns = { 40, 85, 130 };
        for (int i = 0; i < columns.length; i++) {
            assertEquals(i == 1, plain.getRGB(columns[i], y) != fallback.getRGB(columns[i], y));
            assertEquals(i == 2, plain.getRGB(columns[i], y) != missing.getRGB(columns[i], y));
        }
        assertNotEquals(fallback.getRGB(columns[1], y), missing.getRGB(columns[2], y));
        for (double zoom : new double[] { Viewport.MIN_ZOOM, 1, Viewport.MAX_ZOOM }) {
            assertNotNull(paint(scene(render), new Viewport(zoom, 0, 0), EnumSet.allOf(Overlay.class)));
        }
    }

    @Test
    void reportsMalformedGlyphsOfTheFallback() {
        FontFormatException e = assertThrows(FontFormatException.class, () -> render("m", SETTINGS));
        assertTrue(e.getMessage().startsWith("m U+006D from the fallback font uses "), e.getMessage());
    }

    @Test
    void pointsOfTheFallbackCountTowardsTheLimit() throws FontFormatException {
        int points = 1000;
        ByteBuffer glyph = ByteBuffer.allocate(14 + points * 5);
        glyph.putShort((short) 1).position(10);
        glyph.putShort((short) (points - 1)).putShort((short) 0).put(new byte[points]);
        TestFont builder = new TestFont();
        short end = (short) (glyph.capacity() / 2);
        builder.tables.put("glyf", glyph);
        builder.tables.put("loca", ByteBuffer.allocate(10).putShort(6, end).putShort(8, end)); // all in glyph 2
        ViewerFont complex = fallback(builder);
        ViewerFont primary = TextRenderTest.font(600);
        assertEquals(1000, primary.renderText("f".repeat(1000), SETTINGS, Optional.of(complex)).glyphs().size());
        assertThrows(IllegalArgumentException.class,
                () -> primary.renderText("f".repeat(1100), SETTINGS, Optional.of(complex)));
    }

    @Test
    void opensTheFirstSuitableFaceAsFallback() throws FontFormatException {
        TestFont withoutMetrics = new TestFont().map('f', 'f', 2);
        withoutMetrics.tables.remove("hmtx");
        TestFont suitable = new TestFont().map('f', 'f', 2);
        assertEquals(1, ViewerFileTest.collection(withoutMetrics.bytes(), suitable.bytes())
                .firstFallbackFace().faceIndex());
        assertEquals(1, ViewerFileTest.collection(new byte[12], suitable.bytes()).firstFallbackFace().faceIndex());

        ViewerFile unmapped = new ViewerFile(Path.of("test.ttf"), new TestFont().bytes());
        assertEquals("a fallback font needs TrueType outlines, horizontal metrics and a Unicode mapping",
                assertThrows(FontFormatException.class, unmapped::firstFallbackFace).getMessage());
    }

    private static TextScene scene(TextRender render) {
        return new TextScene(render, LineBackground.OFF, OptionalInt.empty());
    }

    private static BufferedImage paint(TextScene scene, Viewport viewport, Set<Overlay> overlays) {
        BufferedImage image = new BufferedImage(240, 160, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        scene.paint(graphics, image.getWidth(), image.getHeight(), viewport, overlays, null);
        graphics.dispose();
        return image;
    }
}
