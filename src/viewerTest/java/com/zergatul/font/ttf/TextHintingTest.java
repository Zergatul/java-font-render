package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with and without hinting. At 10 pixels per em, the box for "a" is from 1.3 to 5.3 and up to 7.4, or from 1 to 5
 * and up to 7 after hinting. All advance widths are 6.2 pixels, or 6 after hinting.
 */
class TextHintingTest {

    private static final int BOX = 1; // "a"
    private static final int DASH = 2; // "-", without any height after hinting, but with drop-out control
    private static final int BROKEN = 3; // "x"
    private static final int LAYERS = 4; // "c", with the layers "a" and "-"

    private static final String ROUND = "SVTCA[0] PUSHB 0 MDAP[1] PUSHB 2 MDRP[01101] IUP[0] "
            + "SVTCA[1] PUSHB 0 MDAP[1] PUSHB 1 MDRP[01101] IUP[1]";
    private static final RenderSettings SETTINGS = new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.LEGACY);

    /** Has a kerning of -0.8 pixels between two boxes. */
    private static HintFontBuilder builder() {
        int[] box = { 130, 0, 530, 0, 530, 740, 130, 740 };
        HintFontBuilder builder = new HintFontBuilder().box(0, 500, 700)
                .polygon(box, HintAssembler.bytes(ROUND))
                .polygon(new int[] { 130, 310, 530, 310, 530, 340, 130, 340 }, HintAssembler.bytes(
                        "PUSHW 511 SCANCTRL PUSHB 0 SCANTYPE SVTCA[0] PUSHB 0 192 SCFS PUSHB 1 192 SCFS "
                                + "PUSHB 2 192 SCFS PUSHB 3 192 SCFS"))
                .polygon(box, HintAssembler.bytes("POP")).polygon(box);
        TestFont other = new TestFont().map('-', '-', DASH, 'a', 'a', BOX, 'c', 'c', LAYERS, 'x', 'x', BROKEN)
                .kern(BOX, BOX, -80)
                .colors(new int[][] { { LAYERS, 0, 2 } }, new int[][] { { BOX, 0 }, { DASH, 1 } },
                        0xFFFF0000, 0xFF0000FF);
        for (String tag : new String[] { "cmap", "kern", "COLR", "CPAL" }) {
            builder.tables.put(tag, other.tables.get(tag).array());
        }
        byte[] hmtx = new byte[4 * 5];
        for (int i = 0; i < 5; i++) {
            hmtx[4 * i] = 620 >> 8;
            hmtx[4 * i + 1] = (byte) 620;
            hmtx[4 * i + 3] = (byte) (i == 0 ? 0 : 130);
        }
        builder.tables.put("hmtx", hmtx);
        return builder;
    }

    private static ViewerFont open(HintFontBuilder builder) throws FontFormatException {
        return new ViewerFile(Path.of("test.ttf"), builder.build()).openFace(0);
    }

    private static TextRender render(String text, TextHinting hinting) throws FontFormatException {
        return open(builder()).renderText(text, SETTINGS.withHinting(hinting));
    }

    private static int coverageAt(TextRender render, int x, int y) {
        return TextRenderTest.coverageAt(render, x, y).orElseThrow();
    }

    @Test
    void comparesTheSameText() throws FontFormatException {
        TextRender off = render("aa", TextHinting.OFF);
        TextRender samples = render("aa", TextHinting.SAMPLES);
        TextRender monochrome = render("aa", TextHinting.MONOCHROME);
        assertEquals(TextHinting.OFF, SETTINGS.hinting());
        assertEquals(11.6, off.logical().right(), 1e-9);
        assertEquals(List.of(5.4, 5.4), List.of(off.glyphs().get(1).x(), off.glyphs().get(0).advance()));
        for (TextRender render : List.of(samples, monochrome)) {
            assertEquals(11, render.logical().right());
            assertEquals(List.of(5.0, 5.0), List.of(render.glyphs().get(1).x(), render.glyphs().get(0).advance()));
            assertEquals(Optional.of(new PixelBounds(1, -7, 10, 0)), render.ink());
            assertEquals(List.of(1.0, -7.0, 5.0, 0.0), sides(render.inkOf(0).orElseThrow()));
            for (int x = 0; x < 12; x++) { // The second box starts at 6.
                assertEquals(x >= 1 && x < 5 || x >= 6 && x < 10 ? 255 : 0, coverageAt(render, x, -7), "column " + x);
            }
            assertEquals(0, coverageAt(render, 3, -8));
        }
        assertTrue(coverageAt(off, 3, -8) > 0 && coverageAt(off, 3, -8) < 255);
        assertEquals(List.of(4, 4, 1),
                List.of(off.samplesPerAxis(), samples.samplesPerAxis(), monochrome.samplesPerAxis()));
        assertEquals(off.pairs().size(), monochrome.pairs().size());
    }

    private static List<Double> sides(PixelBounds bounds) {
        return List.of(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
    }

    /** The outline has no area, but the drop-out control fills a row of pixels. */
    @Test
    void measuresThePixelsOfThinStrokes() throws FontFormatException {
        TextRender samples = render("-", TextHinting.SAMPLES);
        assertEquals(Optional.empty(), samples.ink());
        assertFalse(samples.shapes().getFirst().contains(3.5, 3.5));
        TextRender render = render("-", TextHinting.MONOCHROME);
        PixelBounds ink = render.ink().orElseThrow();
        assertEquals(1, ink.bottom() - ink.top());
        assertEquals(4, ink.right() - ink.left());
        int row = (int) ink.top();
        for (int y = row - 1; y <= row + 1; y++) {
            for (int x = -1; x < 8; x++) {
                boolean isFilled = y == row && x >= ink.left() && x < ink.right();
                assertEquals(isFilled ? 255 : 0, coverageAt(render, x, y), x + ", " + y);
            }
        }
        GlyphShape shape = render.shapes().getFirst();
        assertTrue(shape.contains(ink.left() + 0.5, -(row + 0.5)));
        assertFalse(shape.contains(ink.left() - 0.5, -(row + 0.5)));
        assertFalse(shape.contains(ink.left() + 0.5, -(row + 1.5)));
        assertEquals(OptionalInt.of(0), render.glyphAt(ink.left() + 0.5, row + 0.5));
    }

    @Test
    void startsAtAWholePixel() throws FontFormatException {
        ViewerFont font = open(builder());
        RenderSettings settings = new RenderSettings(10, 4, 4, 4, 0.7, 5.3);
        TextRender off = font.renderText("a", settings);
        assertEquals(settings.position(), off.origin());
        for (TextHinting hinting : List.of(TextHinting.SAMPLES, TextHinting.MONOCHROME)) {
            TextRender render = font.renderText("a", settings.withHinting(hinting));
            assertEquals(render.glyphs().getFirst().position(), render.origin());
            assertEquals(List.of(1, 5, 0.0, 0.0), List.of(render.origin().x(), render.origin().baselineY(),
                    render.origin().fractionX(), render.origin().fractionY()));
            assertEquals(settings.position(), font.renderText("", settings.withHinting(hinting)).origin());
        }
    }

    // Problems

    @Test
    void explainsWhatIsNotHinted() throws FontFormatException {
        TextRender off = render("ax", TextHinting.OFF);
        assertTrue(HintingText.summary(off).startsWith("Off."));
        assertEquals(Optional.empty(), HintingText.warning(off));
        TextRender good = render("aa", TextHinting.SAMPLES);
        assertEquals("2 of 2 glyphs hinted, at whole pixels.", HintingText.summary(good));
        assertEquals(Optional.empty(), HintingText.warning(good));
        assertEquals("There are no glyphs.", HintingText.summary(render("", TextHinting.SAMPLES)));

        TextRender render = render("axxa", TextHinting.MONOCHROME);
        assertEquals(Optional.empty(), render.problem());
        String warning = HintingText.warning(render).orElseThrow();
        assertTrue(warning.startsWith("2 glyphs without hinting: ") && warning.contains("glyph 3: "), warning);
        assertEquals("2 of 4 glyphs hinted, at whole pixels.\n" + warning, HintingText.summary(render));
        assertTrue(HintingText.problem(render.glyphs().get(1)).isPresent());
        assertEquals(Optional.empty(), HintingText.problem(render.glyphs().get(3)));
        // The broken glyphs have the shades of the unhinted outline, and all others are like before.
        assertEquals(255, coverageAt(render, 3, -7));
        assertEquals(0, coverageAt(render, 3, -8));
        assertTrue(coverageAt(render, 9, -8) > 0 && coverageAt(render, 9, -8) < 255);
        assertEquals(0, coverageAt(render, 21, -8));
        assertEquals(24, render.logical().right());
    }

    @Test
    void brokenFontsLookLikeUnhintedOnes() throws FontFormatException {
        ViewerFont font = open(builder().table("prep", HintAssembler.bytes("POP")));
        TextRender expected = font.renderText("aa-", SETTINGS);
        TextRender render = font.renderText("aa-", SETTINGS.withHinting(TextHinting.MONOCHROME));
        assertEquals(expected.ink(), render.ink());
        assertEquals(expected.logical(), render.logical());
        assertArrayEquals(expected.placed().mask().coverage(), render.placed().mask().coverage());
        assertEquals(4, render.samplesPerAxis());
        String warning = HintingText.warning(render).orElseThrow();
        assertTrue(warning.startsWith("This font is not hinted: ") && warning.contains("prep"), warning);
        assertEquals(warning, HintingText.summary(render));

        ViewerFont cff = new TestFont().map('p', 'p', 2).cff("CFF ").open();
        assertTrue(HintingText.warning(cff.renderText("p", SETTINGS.withHinting(TextHinting.SAMPLES)))
                .orElseThrow().contains("CFF"));
    }

    @Test
    void tellsWhichFontIsNotHinted() throws FontFormatException {
        ViewerFont cff = new TestFont().map('p', 'p', 2).cff("CFF ").open();
        TextRender render = TextRender.create(FontDesign.ofDefault(open(builder())),
                Optional.of(FontDesign.ofDefault(cff)), "apa", SETTINGS.withHinting(TextHinting.MONOCHROME));
        assertEquals(List.of(true, false, true), render.shapes().stream().map(GlyphShape::isHinted).toList());
        String summary = HintingText.summary(render);
        assertTrue(summary.startsWith("2 of 3 glyphs hinted, at whole pixels.\nThe fallback font is not hinted: "),
                summary);
    }

    @Test
    void mentionsDisabledPrograms() throws FontFormatException {
        ViewerFont font = open(builder().table("prep", HintAssembler.bytes("PUSHB 1 1 INSTCTRL")));
        TextRender render = font.renderText("ax", SETTINGS.withHinting(TextHinting.SAMPLES));
        assertEquals("2 of 2 glyphs hinted, at whole pixels.\n"
                + "This font turns off the instructions of glyphs at this size.", HintingText.summary(render));
        assertEquals(Optional.empty(), HintingText.warning(render));
    }

    // Colors

    @ParameterizedTest
    @EnumSource(TextHinting.class)
    void colorLayersStayUnhinted(TextHinting hinting) throws FontFormatException {
        ViewerFont font = open(builder());
        RenderSettings settings = new RenderSettings(10, 4, 1, 1, 0, 0, Kerning.NONE,
                new Coloring(true, 0xFF102030, 0, 0)).withHinting(hinting);
        TextRender render = font.renderText("ca", settings);
        ColorImage image = render.image().orElseThrow();
        assertEquals(new PixelBounds(1.3, -7.4, hinting == TextHinting.OFF ? 11.3 : 11, 0), render.ink().orElseThrow());
        int edge = image.pixels()[(-8 - image.top()) * image.width() + 3 - image.left()];
        assertTrue(edge >>> 24 > 0 && edge >>> 24 < 255); // the top row of the red box
        assertEquals(hinting != TextHinting.OFF,
                HintingText.summary(render).contains("1 of 2 glyphs hinted, at whole pixels.\nColor layers"));
        assertEquals(Optional.empty(), HintingText.warning(render));
    }

    // Limits and caches

    @Test
    void checksTheSizeOfALineMadeVisibleByDropOutControl() throws FontFormatException {
        HintFontBuilder builder = builder();
        // Widely spaced dashes collapse to lines without area. Drop-out control fills one row.
        byte[] metrics = builder.tables.get("hmtx");
        metrics[4 * DASH] = metrics[4 * DASH + 1] = (byte) 0xFF;
        RenderSettings settings = new RenderSettings(64, 4, 1, 1, 0, 0).withHinting(TextHinting.MONOCHROME);
        TextRender render = open(builder).renderText("-".repeat(TextRender.MAX_LENGTH), settings);
        assertTrue(render.ink().isPresent());
        assertTrue(render.problem().orElseThrow().contains("too many pixels"));
        assertTrue(render.placed().mask().isEmpty());
    }

    @Test
    void reusesMeasuredMasksWhenTheCacheKeepsNothing() throws FontFormatException {
        int[] requests = { 0 };
        GlyphCache<CoverageMask> masks = (key, draw) -> {
            requests[0]++;
            return draw.get();
        };
        TextRender render = TextRender.create(FontDesign.ofDefault(open(builder())), Optional.empty(), "aa-a",
                SETTINGS.withHinting(TextHinting.MONOCHROME), masks, new OutlineCache(0), new LayoutPlanCache(0));
        assertTrue(render.problem().isEmpty());
        assertFalse(render.placed().mask().isEmpty());
        assertEquals(2, requests[0]);
    }

    @Test
    void limitsStillApply() throws FontFormatException {
        ViewerFont font = open(builder());
        HintCache hints = new HintCache(4, 1 << 20);
        CoverageMaskCache masks = new CoverageMaskCache(1 << 24);
        for (int pass = 0; pass < 2; pass++) {
            for (TextHinting hinting : TextHinting.values()) {
                RenderSettings large = new RenderSettings(2000, 4, 4, 1, 0, 0).withHinting(hinting);
                TextRender render = TextRender.create(FontDesign.ofDefault(font), Optional.empty(), "a".repeat(200),
                        large, masks, new OutlineCache(0), new LayoutPlanCache(0), hints);
                assertTrue(render.problem().isPresent(), hinting.name());
                assertTrue(render.placed().mask().isEmpty());
                assertEquals(200, render.glyphs().size());
            }
        }
    }

    @Test
    void cachesDoNotChangeTheResult() throws FontFormatException {
        ViewerFont font = open(builder());
        RenderCache cache = new RenderCache().forFonts(Set.of(font.face().key()));
        for (int pass = 0; pass < 2; pass++) {
            for (int size : new int[] { 10, 13 }) {
                for (TextHinting hinting : TextHinting.values()) {
                    RenderSettings settings = new RenderSettings(size, 4, 4, 1, 0.3, 0).withHinting(hinting);
                    TextRender expected = font.renderText("aa-xac", settings);
                    TextRender actual = TextRender.create(FontDesign.ofDefault(font), Optional.empty(), "aa-xac",
                            settings, cache.masks(), cache.outlines(), cache.plans(), cache.hints());
                    assertEquals(expected.ink(), actual.ink());
                    assertEquals(expected.glyphs().stream().map(PlacedGlyph::position).toList(),
                            actual.glyphs().stream().map(PlacedGlyph::position).toList());
                    assertArrayEquals(expected.placed().mask().coverage(), actual.placed().mask().coverage());
                    assertEquals(HintingText.summary(expected), HintingText.summary(actual));
                }
            }
            assertEquals(List.of(1, 2, 8), List.of(
                    cache.hints().faceCount(), cache.hints().sizeCount(), cache.hints().glyphCount()));
        }
        cache.forFonts(Set.of());
        assertEquals(List.of(0, 0, 0, 0L), List.of(cache.hints().faceCount(), cache.hints().sizeCount(),
                cache.hints().glyphCount(), cache.hints().glyphBytes()));
    }

    // Painting

    /** Everything that is drawn above the line uses the hinted outlines and positions as well. */
    @ParameterizedTest
    @EnumSource(TextHinting.class)
    void paintsAllOverlays(TextHinting hinting) throws FontFormatException {
        TextRender render = render("aa-x", hinting);
        for (Optional<KerningPair> pair : List.of(Optional.<KerningPair>empty(),
                Optional.of(render.pairs().getFirst()))) {
            for (double zoom : new double[] { 1, 14 }) {
                Viewport viewport = new Viewport(zoom, 20, 150);
                TextScene scene = new TextScene(render, LineBackground.UNION, OptionalInt.of(1), pair);
                BufferedImage plain = paint(scene, viewport, EnumSet.noneOf(Overlay.class));
                BufferedImage all = paint(scene, viewport, EnumSet.allOf(Overlay.class));
                assertFalse(Arrays.equals(pixels(plain), pixels(all)));
            }
        }
        // The outline is at the edge of the hinted box, 1 pixel from the origin instead of 1.3.
        Viewport viewport = new Viewport(20, 20, 200);
        TextScene scene = new TextScene(render("a", hinting), LineBackground.OFF, OptionalInt.empty());
        BufferedImage plain = paint(scene, viewport, EnumSet.noneOf(Overlay.class));
        BufferedImage outline = paint(scene, viewport, EnumSet.of(Overlay.LINE_OUTLINES));
        int y = (int) viewport.toScreenY(-3.5);
        for (double x : new double[] { 1, 1.3 }) {
            int column = (int) Math.round(viewport.toScreenX(x));
            boolean isPainted = false;
            for (int i = column - 1; i <= column; i++) {
                isPainted |= plain.getRGB(i, y) != outline.getRGB(i, y);
            }
            assertEquals(hinting == TextHinting.OFF ? x == 1.3 : x == 1, isPainted, "outline at " + x);
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static BufferedImage paint(TextScene scene, Viewport viewport, Set<Overlay> overlays) {
        BufferedImage image = new BufferedImage(400, 240, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        scene.paint(graphics, image.getWidth(), image.getHeight(), viewport, overlays, new Point(30, 140));
        graphics.dispose();
        return image;
    }
}
