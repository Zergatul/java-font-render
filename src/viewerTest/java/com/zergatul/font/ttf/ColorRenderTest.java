package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Color glyphs in both modes. At 10 pixels per em, "s" has an empty outline of its own and two layers: a square from
 * 0, 0 to 5, 5 in the first color of the palette, and one from 1, -2 to 6, 3 in the second. The plain "p" is the second
 * square. All advances are 6.
 */
class ColorRenderTest {

    private static final int SQUARE = 0;
    private static final int SPACE = 1;
    private static final int PLAIN = 2;
    private static final int MALFORMED = 3;

    private static final int RED = 0xFFFF0000;
    private static final int HALF_BLUE = 0x800000FF;
    private static final int GREEN = 0xFF00FF00;
    private static final int TEXT = 0xFF102030;

    private static ViewerFont font() throws FontFormatException {
        return builder().open();
    }

    private static TestFont builder() {
        TestFont font = new TestFont().map('p', 'p', PLAIN, 's', 's', SPACE).colors(
                new int[][] { { SPACE, 0, 2 } }, new int[][] { { SQUARE, 0 }, { PLAIN, 1 } },
                RED, HALF_BLUE, GREEN, 0xFFFFFFFF);
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) 600));
        return font;
    }

    private static RenderSettings settings(boolean usesLayers, int palette, int fallbackPalette) {
        return settings(10, 4, new Coloring(usesLayers, TEXT, palette, fallbackPalette));
    }

    private static RenderSettings settings(int pixelsPerEm, int samples, Coloring coloring) {
        return new RenderSettings(pixelsPerEm, samples, 4, 1, 0, 0, Kerning.NONE, coloring);
    }

    private static final RenderSettings COLOR = settings(true, 0, 0);
    private static final RenderSettings MONOCHROME = settings(false, 0, 0);

    // Single glyphs

    @Test
    void drawsAGlyphFromItsLayers() throws FontFormatException {
        GlyphRender render = font().render(SPACE, COLOR);
        assertTrue(render.isColored());
        ColorImage image = render.image().orElseThrow();
        assertEquals(RED, image.colorAt(0, -1));
        assertEquals(0xFF7F0080, image.colorAt(1, -1));
        assertEquals(HALF_BLUE, image.colorAt(5, 1));
        assertEquals(OptionalInt.of(255), render.coverageAt(1, -1));
        assertEquals(OptionalInt.of(128), render.coverageAt(5, 1));
        assertEquals(OptionalInt.of(0), render.coverageAt(0, 1));
        assertEquals("#FF0000", render.describePixel(0, -1, false));
        assertEquals("#0000FF alpha 128/255", render.describePixel(5, 1, true));
        assertEquals("transparent", render.describePixel(0, 1, false));

        // The geometry is the one of the layers, although the glyph itself is empty.
        assertEquals(Optional.of(new OutlineBounds(0, -200, 600, 500)), render.bounds());
        assertTrue(render.glyph().bounds().isEmpty());
        assertEquals(new OutlineBounds(-1, -6, 7, 3), render.viewArea());
        assertEquals(8, render.shape().pointCount());
        assertEquals(GREEN, font().render(SPACE, settings(true, 1, 0)).image().orElseThrow().colorAt(0, -1));
    }

    @Test
    void monochromeIgnoresTheLayers() throws FontFormatException {
        GlyphRender render = font().render(SPACE, MONOCHROME);
        assertFalse(render.isColored());
        assertTrue(render.color().isPresent());
        assertEquals(Optional.empty(), render.bounds());
        assertEquals(OptionalInt.of(0), render.coverageAt(0, -1));
        assertEquals("0/255 (0.0%)", render.describePixel(0, -1, false));
    }

    @Test
    void plainGlyphsAreTheSameInBothModes() throws FontFormatException {
        GlyphRender color = font().render(PLAIN, COLOR);
        GlyphRender monochrome = font().render(PLAIN, MONOCHROME);
        assertFalse(color.isColored());
        assertArrayEquals(monochrome.placed().mask().coverage(), color.placed().mask().coverage());
        assertArrayEquals(pixels(paint(monochrome, new Viewport(20, 40, 100), 1, EnumSet.allOf(Overlay.class))),
                pixels(paint(color, new Viewport(20, 40, 100), 1, EnumSet.allOf(Overlay.class))));
    }

    /** Points and declared bounds describe an outline that is not drawn. */
    @Test
    void overlaysShowTheLayers() throws FontFormatException {
        TestFont builder = builder().colors(new int[][] { { SQUARE, 0, 1 } }, new int[][] { { PLAIN, 0 } }, RED, RED);
        GlyphRender render = builder.open().render(SQUARE, COLOR);
        Viewport viewport = new Viewport(20, 40, 120);
        BufferedImage none = paint(render, viewport, 1, EnumSet.noneOf(Overlay.class));
        for (Overlay overlay : List.of(Overlay.POINTS, Overlay.POINT_INDICES, Overlay.DECLARED_BOUNDS)) {
            assertArrayEquals(pixels(none), pixels(paint(render, viewport, 1, EnumSet.of(overlay))), overlay.name());
        }
        for (Overlay overlay : List.of(Overlay.OUTLINE, Overlay.COMPUTED_BOUNDS)) {
            BufferedImage image = paint(render, viewport, 1, EnumSet.of(overlay));
            assertEquals(none.getRGB(100, 20), image.getRGB(100, 20), "the upper side of the glyph itself");
            assertNotEquals(none.getRGB(100, 60), image.getRGB(100, 60), "the upper side of the layer");
        }
    }

    // Lines

    @Test
    void drawsALineInColor() throws FontFormatException {
        TextRender render = font().renderText("ps", COLOR);
        ColorImage image = render.image().orElseThrow();
        assertEquals(TEXT, image.colorAt(1, 0));
        assertEquals(RED, image.colorAt(6, -1));
        assertEquals(0xFF7F0080, image.colorAt(7, -1));
        assertEquals(render.line().colorInkBounds(), render.ink());
        assertEquals(Optional.of(new PixelBounds(1, -5, 12, 2)), render.ink());
        assertEquals(Optional.of(new PixelBounds(6, -5, 12, 2)), render.inkOf(1));
        assertEquals(OptionalInt.of(1), render.glyphAt(11, 1));
        assertEquals(OptionalInt.of(255), TextRenderTest.coverageAt(render, 6, -1));

        TextRender monochrome = font().renderText("ps", MONOCHROME);
        assertTrue(monochrome.image().isEmpty());
        assertEquals(Optional.of(new PixelBounds(1, -3, 6, 2)), monochrome.ink());
        assertEquals(OptionalInt.of(0), TextRenderTest.coverageAt(monochrome, 6, -1));
        assertEquals(monochrome.logical(), render.logical());
        // A line without layers still consists of a mask.
        assertTrue(font().renderText("pp", COLOR).image().isEmpty());
        assertTrue(font().renderText("", COLOR).image().isEmpty());
    }

    @Test
    void fallbackGlyphsHaveTheirOwnColors() throws FontFormatException {
        TestFont builder = new TestFont().map('f', 'f', SPACE).colors(
                new int[][] { { SPACE, 0, 1 } }, new int[][] { { SQUARE, 0 } }, RED, 0, GREEN, 0, TEXT, 0);
        builder.tables.get("head").putShort(18, (short) 2000); // 0, 0 to 2.5, 2.5 pixels
        ViewerFont fallback = builder.open();
        assertEquals(3, fallback.paletteCount());
        assertEquals(2, font().paletteCount());
        assertEquals(0, new TestFont().open().paletteCount());

        TextRender render = font().renderText("sf", settings(true, 1, 1), Optional.of(fallback));
        ColorImage image = render.image().orElseThrow();
        assertEquals(GREEN, image.colorAt(0, -1));
        assertEquals(GREEN, image.colorAt(6, -1));
        assertEquals(GREEN & 0xFFFFFF | 128 << 24, image.colorAt(6, -3));
        // The palettes are independent, and one that does not exist is the default.
        image = font().renderText("sf", settings(true, 0, 1), Optional.of(fallback)).image().orElseThrow();
        assertEquals(RED, image.colorAt(0, -1));
        assertEquals(GREEN, image.colorAt(6, -1));
        image = font().renderText("sf", settings(true, 2, 7), Optional.of(fallback)).image().orElseThrow();
        assertEquals(RED, image.colorAt(0, -1));
        assertEquals(RED, image.colorAt(6, -1));
        // On its own, a glyph of the fallback keeps its palette.
        RenderSettings alone = COLOR.withColoring(new Coloring(true, TEXT, 0, 1).forFallback());
        assertEquals(GREEN, fallback.render(SPACE, alone).image().orElseThrow().colorAt(0, -1));
    }

    // Limits and errors

    @Test
    void malformedLayersOnlyAffectColor() throws FontFormatException {
        ViewerFont font = builder().map('x', 'x', PLAIN).colors(
                new int[][] { { PLAIN, 0, 1 } }, new int[][] { { MALFORMED, 0 } }, RED, RED).open();
        assertTrue(font.render(PLAIN, MONOCHROME).problem().isEmpty());
        assertTrue(font.renderText("x", MONOCHROME).problem().isEmpty());
        for (var e : List.of(
                assertThrows(FontFormatException.class, () -> font.render(PLAIN, COLOR)),
                assertThrows(FontFormatException.class, () -> font.renderText("x", COLOR)))) {
            assertTrue(e.getMessage().contains("color layers"), e.getMessage());
            assertTrue(e.getMessage().contains("Choose Monochrome"), e.getMessage());
        }
    }

    /** Each layer alone would be fine. */
    @Test
    void workLimitsIncludeAllLayers() throws FontFormatException {
        int[][] layers = new int[ColorGlyph.MAX_LAYERS][];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new int[] { SQUARE, i % 2 };
        }
        ViewerFont font = builder().colors(new int[][] { { SPACE, 0, layers.length } }, layers, RED, GREEN).open();
        assertTrue(font.render(SPACE, settings(32, 8, COLOR.coloring())).problem().isEmpty());
        RenderSettings large = settings(200, 8, COLOR.coloring());
        GlyphRender glyph = font.render(SPACE, large);
        assertTrue(glyph.problem().isPresent());
        assertEquals(OptionalInt.empty(), glyph.coverageAt(0, -1));
        assertEquals("not rendered", glyph.describePixel(0, -1, false));
        assertEquals(new OutlineBounds(0, 0, 500, 500), glyph.bounds().orElseThrow());
        assertTrue(font.render(SPACE, settings(200, 8, MONOCHROME.coloring())).problem().isEmpty());

        assertTrue(font.renderText("s", settings(32, 8, COLOR.coloring())).problem().isEmpty());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            TextRender line = font.renderText("s".repeat(TextRender.MAX_LENGTH), settings(32, 8, COLOR.coloring()));
            assertTrue(line.problem().isPresent());
            assertEquals(0, line.image().orElseThrow().pixels().length);
            assertTrue(line.ink().isPresent());
        });
        assertTrue(font.render(SPACE, settings(1024, 64, COLOR.coloring())).problem().isPresent());
    }

    // Texts

    @Test
    void explainsWhereTheColorsComeFrom() throws FontFormatException {
        TestFont builder = builder().colors(new int[][] { { SPACE, 0, 3 } },
                new int[][] { { SQUARE, 0 }, { PLAIN, 1 }, { SQUARE, ColorLayer.FOREGROUND } }, RED, HALF_BLUE);
        ViewerFont font = builder.open();
        List<ColorText.Layer> layers = List.of(
                new ColorText.Layer(RED, "1.  #FF0000  entry 0, glyph 0"),
                new ColorText.Layer(HALF_BLUE, "2.  #0000FF alpha 128/255  entry 1, glyph 2"),
                new ColorText.Layer(TEXT, "3.  #102030  foreground, glyph 0"));
        ColorText colored = ColorText.describe(font.render(SPACE, COLOR));
        assertTrue(colored.summary().endsWith("3 color layers from bottom to top"));
        assertEquals(layers, colored.layers());
        assertEquals(0, colored.remaining());
        ColorText mono = ColorText.describe(font.render(SPACE, MONOCHROME));
        assertTrue(mono.layers().isEmpty());
        assertTrue(mono.summary().contains("3 color layers"));
        assertTrue(ColorText.describe(font.render(PLAIN, COLOR)).summary().contains("foreground"));

        TextRender line = font.renderText("sps", COLOR);
        assertEquals("2 of 3 glyphs use color layers. The rest take the foreground color.",
                ColorText.describe(line, OptionalInt.empty()).summary());
        assertEquals(layers, ColorText.describe(line, OptionalInt.of(2)).layers());
        assertTrue(ColorText.describe(line, OptionalInt.of(1)).layers().isEmpty());
        assertTrue(ColorText.describe(line, OptionalInt.of(1)).summary().contains("foreground"));
        assertEquals("This glyph uses color layers.",
                ColorText.describe(font.renderText("s", COLOR), OptionalInt.empty()).summary());
        assertEquals("2 of 3 glyphs have color layers. Choose Color to see them.",
                ColorText.describe(font.renderText("sps", MONOCHROME), OptionalInt.of(0)).summary());
        assertEquals("All glyphs take the foreground color.",
                ColorText.describe(font.renderText("pp", COLOR), OptionalInt.empty()).summary());
        assertEquals(ColorText.EMPTY, ColorText.describe(font.renderText("", COLOR), OptionalInt.empty()));
    }

    @Test
    void listsOnlyTheFirstLayers() throws FontFormatException {
        int[][] layers = new int[ColorText.MAX_LISTED + 5][];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new int[] { SQUARE, i == layers.length - 1 ? ColorLayer.FOREGROUND : 0 };
        }
        ViewerFont font = builder().colors(new int[][] { { SPACE, 0, layers.length } }, layers, RED, RED).open();
        ColorText text = ColorText.describe(font.render(SPACE, COLOR));
        assertEquals(12, text.layers().size());
        assertEquals(5, text.remaining());
        assertTrue(text.summary().contains("16 palette, 1 foreground"));
    }

    // Pixels

    @ParameterizedTest
    @CsvSource({ "20, 1", "17.3, 1", "11.7, 1.5", "2, 1", "1, 2" })
    void paintsColorsOverTheBackground(double zoom, double displayScale) throws FontFormatException {
        TextRender render = font().renderText("ps", COLOR);
        Viewport viewport = new Viewport(zoom, 10.4, 150.7);
        for (LineBackground background : LineBackground.values()) {
            CanvasContent scene = new TextScene(render, background, OptionalInt.empty());
            assertPixels(scene, viewport, displayScale, background == LineBackground.OFF
                    ? Theme.PAPER : background.color);
        }
        assertPixels(font().render(SPACE, COLOR), viewport, displayScale, Theme.PAPER);
        assertPixels(font().render(PLAIN, COLOR), viewport, displayScale, Theme.PAPER);
    }

    /** Checks an area that is completely inside of the background. */
    private static void assertPixels(CanvasContent content, Viewport viewport, double displayScale, Color background) {
        BufferedImage image = paint(content, viewport, displayScale, EnumSet.noneOf(Overlay.class));
        for (int y = -7; y <= 1; y++) {
            for (int x = 0; x < 12; x++) {
                int color = content.image().map(ColorImage::pixels).isPresent()
                        ? content.image().get().colorAt(x, y)
                        : content.coverageAt(x, y).orElseThrow() << 24 | TEXT & 0xFFFFFF;
                Color expected = new Color(ColorImage.over(background.getRGB(), color, 255));
                Color actual = new Color(image.getRGB((int) (viewport.toScreenX(x + 0.5) * displayScale),
                        (int) (viewport.toScreenY(y + 0.5) * displayScale)));
                assertEquals(expected.getRed(), actual.getRed(), 1.5, x + ", " + y);
                assertEquals(expected.getGreen(), actual.getGreen(), 1.5, x + ", " + y);
                assertEquals(expected.getBlue(), actual.getBlue(), 1.5, x + ", " + y);
            }
        }
    }

    @Test
    void paintsEverythingAtExtremeZoom() throws FontFormatException {
        TextRender line = font().renderText("ps", COLOR);
        for (CanvasContent content : List.of(font().render(SPACE, COLOR),
                new TextScene(line, LineBackground.UNION, OptionalInt.of(1)))) {
            for (double zoom : new double[] { Viewport.MIN_ZOOM, 1, 60, Viewport.MAX_ZOOM }) {
                assertNotNull(paint(content, new Viewport(zoom, 0, 0), 1, EnumSet.allOf(Overlay.class)));
            }
            assertNotNull(paint(content, content.fit(200, 200), 1, EnumSet.allOf(Overlay.class)));
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static BufferedImage paint(
            CanvasContent content, Viewport viewport, double displayScale, Set<Overlay> overlays) {
        int size = (int) Math.ceil(300 * displayScale);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, size, size);
        graphics.scale(displayScale, displayScale);
        content.paint(graphics, 300, 300, viewport, overlays, null);
        graphics.dispose();
        return image;
    }
}
