package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Color glyphs on their own and in lines. The font has the glyphs of {@link TextLineTest} at one pixel per unit: the
 * box "b" from 1, 0 to 5, 8 with an advance of 6, the hook "j" from -2, -3 to 2, 6 with an advance of 3, the space, and
 * the emoji from 0, 0 to 10, 10 with an advance of 12. Glyph 6 is a box from 0, 0 to 9, 8, and glyph 8 is malformed.
 */
class ColorGlyphTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int EMPTY = 3;
    private static final int WIDE = 6;
    private static final int DOT = 7;
    private static final int MALFORMED = 8;
    private static final int EMOJI = 9;

    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFF0000FF;
    private static final int HALF_WHITE = 0x80FFFFFF;
    private static final int TEXT = 0xFF102030;

    /** Two palettes with three entries, which share the last color. */
    private static final byte[] CPAL = CpalTableTest.table(
            0, 3, new int[] { 0, 3 }, RED, HALF_WHITE, BLUE, GREEN, 0x00FFFFFF, BLUE);

    private static final Rasterizer RASTERIZER = new ReferenceSupersamplingRasterizer(4);

    // Glyphs

    @Test
    void everyGlyphHasLayers() throws FontFormatException {
        FontFace face = face(new int[][] { { EMPTY, 0, 1 }, { EMOJI, 0, 2 } }, new int[][] { { WIDE, 0 }, { BOX, 2 } });
        assertTrue(face.hasColorGlyphs());
        assertEquals(2, face.palettes().orElseThrow().paletteCount());

        ColorGlyph emoji = face.colorGlyph(EMOJI);
        assertTrue(emoji.isColored());
        assertEquals(List.of(new ColorLayer(WIDE, 0), new ColorLayer(BOX, 2)), emoji.layers());

        // The box is a layer of others, but has none itself.
        ColorGlyph box = face.colorGlyph(BOX);
        assertFalse(box.isColored());
        assertEquals(List.of(new ColorLayer(BOX, FOREGROUND)), box.layers());
        assertEquals(face.outline(BOX).bounds(), box.bounds());

        assertThrows(IndexOutOfBoundsException.class, () -> face.colorGlyph(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> face.colorGlyph(face.numGlyphs()));
    }

    @Test
    void layersDoNotUseTheLayersOfTheirGlyphs() throws FontFormatException {
        // The emoji contains itself and another color glyph.
        FontFace face = face(new int[][] { { BOX, 2, 1 }, { EMOJI, 0, 2 } },
                new int[][] { { EMOJI, 0 }, { BOX, 2 }, { WIDE, 0 } });
        List<LayerMask> masks = draw(face.colorGlyph(EMOJI), new GlyphColors(TEXT));
        assertEquals(List.of(RED, BLUE), masks.stream().map(LayerMask::color).toList());
        assertPlace(masks.get(0).placed(), 0, -10, 10, 10);
        assertPlace(masks.get(1).placed(), 1, -8, 4, 8);
    }

    @Test
    void resolvesColors() throws FontFormatException {
        FontFace face = face(new int[][] { { EMOJI, 0, 4 } },
                new int[][] { { WIDE, 0 }, { WIDE, FOREGROUND }, { WIDE, 1 }, { WIDE, 2 } });
        ColorGlyph glyph = face.colorGlyph(EMOJI);
        assertEquals(List.of(RED, TEXT, HALF_WHITE, BLUE), colors(glyph, new GlyphColors(TEXT)));
        assertEquals(List.of(GREEN, TEXT, 0x00FFFFFF, BLUE), colors(glyph, new GlyphColors(TEXT, _ -> 1)));
        assertEquals(List.of(0x40102030), colors(face.colorGlyph(BOX), new GlyphColors(0x40102030, _ -> 1)));

        for (int palette : new int[] { -1, 2 }) {
            GlyphColors missing = new GlyphColors(TEXT, _ -> palette);
            assertThrows(IllegalArgumentException.class, () -> colors(glyph, missing));
            assertEquals(List.of(TEXT), colors(face.colorGlyph(BOX), missing)); // does not need any
        }
        assertThrows(NullPointerException.class, () -> new GlyphColors(TEXT, null));
    }

    private static List<Integer> colors(ColorGlyph glyph, GlyphColors colors) throws FontFormatException {
        return draw(glyph, colors).stream().map(LayerMask::color).toList();
    }

    @Test
    void combinesTheBoundsOfAllLayers() throws FontFormatException {
        FontFace face = face(new int[][] { { EMPTY, 0, 4 }, { EMOJI, 2, 2 } },
                new int[][] { { BOX, 1 }, { HOOK, 0 }, { EMPTY, 0 }, { DOT, 0 } });
        // Layers without an area do not count, although the point is at 50, 50.
        assertEquals(Optional.of(new OutlineBounds(-2, -3, 5, 8)), face.colorGlyph(EMPTY).bounds());
        assertEquals(Optional.empty(), face.colorGlyph(EMOJI).bounds());
        assertEquals(List.of(), draw(face.colorGlyph(EMOJI), new GlyphColors(TEXT)));
    }

    @Test
    void layersShareTheFractionalOrigin() throws FontFormatException {
        FontFace face = face(new int[][] { { EMOJI, 0, 2 } }, new int[][] { { BOX, 0 }, { HOOK, 2 } });
        GlyphPosition position = GlyphPosition.unrestricted(-7.75, 3.5);
        List<LayerMask> masks = new ArrayList<>();
        face.colorGlyph(EMOJI).draw(RASTERIZER, 0.5, position, new GlyphColors(TEXT), masks::add);
        for (int i = 0; i < 2; i++) {
            PlacedMask expected = RASTERIZER.rasterizeAt(face.outline(i == 0 ? BOX : HOOK), 0.5, position);
            PlacedMask actual = masks.get(i).placed();
            assertPlace(actual, expected.left(), expected.top(), expected.mask().width(), expected.mask().height());
            assertArrayEquals(expected.mask().coverage(), actual.mask().coverage());
        }
    }

    // Errors

    @Test
    void unusableTablesOnlyRemoveTheColors() throws FontFormatException {
        byte[] colr = ColrTableTest.table(0, new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 0 } });
        byte[] onlyForeground = ColrTableTest.table(
                0, new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, FOREGROUND } });
        byte[] wrongEntry = ColrTableTest.table(0, new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 3 } });
        byte[] unknownGlyph = ColrTableTest.table(0, new int[][] { { EMOJI, 0, 1 } }, new int[][] { { 10, 0 } });
        byte[][][] pairs = {
                { null, CPAL }, { new byte[1], CPAL }, { wrongEntry, CPAL }, { unknownGlyph, CPAL },
                { colr, null }, { colr, new byte[1] }, { onlyForeground, null }, // required by the specification
                { ColrTableTest.table(0, new int[0][], new int[0][]), CPAL } };
        for (byte[][] pair : pairs) {
            FontFace face = face(pair[0], pair[1]);
            assertFalse(face.hasColorGlyphs());
            assertEquals(pair[1] == CPAL, face.palettes().isPresent());
            assertFalse(face.colorGlyph(EMOJI).isColored());
            assertEquals(List.of(TEXT), colors(face.colorGlyph(EMOJI), new GlyphColors(TEXT)));
            PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "\uD83D\uDE00").place(0, 0, UNRESTRICTED);
            assertEquals(Optional.of(new PixelBounds(0, -10, 10, 0)), line.inkBounds());
            assertEquals(line.inkBounds(), line.colorInkBounds());
        }
    }

    @Test
    void malformedLayersDoNotAffectMonochromeText() throws FontFormatException {
        FontFace face = face(new int[][] { { EMOJI, 0, 2 } }, new int[][] { { BOX, 0 }, { MALFORMED, 0 } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "b\uD83D\uDE00b").place(0, 0, UNRESTRICTED);
        List<PlacedMask> plain = new ArrayList<>();
        line.draw(RASTERIZER, (_, mask) -> plain.add(mask));
        assertEquals(3, plain.size());

        assertThrows(FontFormatException.class, line::colorInkBounds);
        assertThrows(FontFormatException.class, face.colorGlyph(EMOJI)::bounds);
        List<LayerMask> masks = new ArrayList<>();
        assertThrows(FontFormatException.class,
                () -> line.draw(RASTERIZER, new GlyphColors(TEXT), (_, mask) -> masks.add(mask)));
        assertEquals(List.of(TEXT, RED), masks.stream().map(LayerMask::color).toList()); // everything below
    }

    @Test
    void cffGlyphsHaveNoLayers() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 1, 0, 1 } }, new int[][] { { 2, 0 } }));
        tables.put("CPAL", CPAL);
        FontFace face = FontFaceTest.face(tables);
        assertFalse(face.hasColorGlyphs());
        assertFalse(face.colorGlyph(1).isColored());
        assertThrows(FontFormatException.class, () -> face.colorGlyph(1).bounds());
    }

    @Test
    void refusesTooManyLayers() throws FontFormatException {
        int limit = ColorGlyph.MAX_LAYERS;
        int[][] layers = new int[0xFFFF][];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new int[] { BOX, 0 };
        }
        FontFace face = face(new int[][] { { EMPTY, 0, limit }, { WIDE, 0, limit + 1 }, { EMOJI, 0, 0xFFFF } }, layers);
        assertEquals(limit, draw(face.colorGlyph(EMPTY), new GlyphColors(TEXT)).size());
        for (int glyphId : new int[] { WIDE, EMOJI }) {
            ColorGlyph glyph = face.colorGlyph(glyphId);
            assertTrue(glyph.layers().size() > limit); // still available for inspection
            assertThrows(FontFormatException.class, glyph::bounds);
            assertThrows(FontFormatException.class, () -> draw(glyph, new GlyphColors(TEXT)));
        }
    }

    /** A composite of many empty components has no points, but still takes time for every layer. */
    @Test
    void refusesTooComplexLayers() throws FontFormatException {
        int components = 5000;
        GlyfTableTest.Data composite = new GlyfTableTest.Data().header(-1);
        for (int i = 0; i < components; i++) {
            composite.int16(i < components - 1 ? 0x0022 : 0x0002).int16(0).int8(0, 0); // byte offsets, more to come
        }
        byte[] glyf = composite.toArray();
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("glyf", glyf);
        ByteBuffer loca = ByteBuffer.allocate(24);
        for (int i = 2; i < 6; i++) {
            loca.putInt(4 * i, glyf.length); // glyph 0 is empty, and glyph 1 the composite
        }
        tables.put("loca", loca.array());
        int count = ColorGlyph.MAX_COMPLEXITY / (components + 1);
        int[][] layers = new int[count + 1][];
        for (int i = 0; i <= count; i++) {
            layers[i] = new int[] { 1, 0 };
        }
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 2, 0, count }, { 3, 0, count + 1 } }, layers));
        tables.put("CPAL", CPAL);
        FontFace face = FontFaceTest.face(tables);
        assertEquals(components, assertInstanceOf(GlyphOutline.class, face.outline(1)).componentCount());
        assertEquals(Optional.empty(), face.colorGlyph(2).bounds());
        assertThrows(FontFormatException.class, () -> face.colorGlyph(3).bounds());
    }

    // Lines

    @Test
    void colorsDoNotAffectTheLayout() throws FontFormatException {
        FontFace plain = face((byte[]) null, null);
        // The layer has an advance of 4 instead of 12.
        FontFace colored = face(new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 0 } });
        String text = "b\uD83D\uDE00j";
        TextLine expected = TextLine.layOut(new ScaledFont(plain, 16), text);
        TextLine actual = TextLine.layOut(new ScaledFont(colored, 16), text);
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertEquals(expected.glyphs().stream().map(TextLine.LineGlyph::x).toList(),
                actual.glyphs().stream().map(TextLine.LineGlyph::x).toList());
        assertEquals(expected.place(1, 2, UNRESTRICTED).logicalBounds(),
                actual.place(1, 2, UNRESTRICTED).logicalBounds());
        assertEquals(expected.place(1, 2, UNRESTRICTED).inkBounds(), actual.place(1, 2, UNRESTRICTED).inkBounds());
    }

    @Test
    void inkBoundsCoverLayersInsteadOfTheBaseGlyph() throws FontFormatException {
        // The emoji becomes narrower but extends below, and the space gets ink.
        FontFace face = face(
                new int[][] { { EMPTY, 1, 1 }, { EMOJI, 0, 1 } }, new int[][] { { HOOK, 0 }, { WIDE, 1 } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "\uD83D\uDE00").place(10, 20, UNRESTRICTED);
        assertEquals(Optional.of(new PixelBounds(10, 10, 20, 20)), line.inkBounds());
        assertEquals(Optional.of(new PixelBounds(8, 14, 12, 23)), line.colorInkBounds());

        PlacedTextLine space = TextLine.layOut(new ScaledFont(face, 16), " ").place(10.25, 20.5, UNRESTRICTED);
        assertEquals(Optional.empty(), space.inkBounds());
        assertEquals(Optional.of(new PixelBounds(10.25, 12.5, 19.25, 20.5)), space.colorInkBounds());
        // Its only layer is invisible in the second palette, which does not change the geometry.
        assertEquals(List.of(0x00FFFFFF), draw(space, new GlyphColors(TEXT, _ -> 1)).stream()
                .map(drawn -> drawn.mask().color()).toList());
    }

    @Test
    void drawsCompleteGlyphsInTheOrderOfTheText() throws FontFormatException {
        FontFace face = face(new int[][] { { EMOJI, 0, 2 } }, new int[][] { { WIDE, 0 }, { BOX, FOREGROUND } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "b \uD83D\uDE00j").place(0, 0, UNRESTRICTED);
        List<Drawn> drawn = draw(line, new GlyphColors(TEXT));
        assertEquals(List.of(BOX, WIDE, BOX, HOOK), drawn.stream().map(d -> d.mask().layer().glyphId()).toList());
        assertEquals(List.of(TEXT, RED, TEXT, TEXT), drawn.stream().map(d -> d.mask().color()).toList());
        assertSame(line.glyphs().get(2), drawn.get(1).glyph());
        assertSame(line.glyphs().get(2), drawn.get(2).glyph());
        assertPlace(drawn.get(1).mask().placed(), 10, -8, 9, 8); // after 6 and 4 pixels
        assertPlace(drawn.get(2).mask().placed(), 11, -8, 4, 8);
    }

    /** Text without color glyphs has to look the same with both methods. */
    @Test
    void plainTextMatchesTheMonochromeMasks() throws FontFormatException {
        FontFace face = face(new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 0 } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 13), "bjb.c f")
                .place(0.3, -0.7, new SubpixelPositioning(4, 2));
        List<PlacedMask> masks = new ArrayList<>();
        line.draw(RASTERIZER, (_, mask) -> masks.add(mask));
        List<Drawn> drawn = draw(line, new GlyphColors(TEXT));
        assertEquals(line.inkBounds(), line.colorInkBounds());
        assertEquals(masks.size(), drawn.size());
        for (int i = 0; i < masks.size(); i++) {
            assertEquals(TEXT, drawn.get(i).mask().color());
            assertEquals(masks.get(i).left(), drawn.get(i).mask().placed().left());
            assertEquals(masks.get(i).top(), drawn.get(i).mask().placed().top());
            assertArrayEquals(masks.get(i).mask().coverage(), drawn.get(i).mask().placed().mask().coverage());
        }
    }

    /** The same glyph IDs stand for other shapes and colors in the fallback font, which is four times smaller. */
    @Test
    void everyFontHasItsOwnLayersAndPalettes() throws FontFormatException {
        FontFace primary = face(new int[][] { { BOX, 0, 1 } }, new int[][] { { BOX, 0 } });
        Map<String, byte[]> tables = tables(
                ColrTableTest.table(
                        1, new int[][] { { BOX, 0, 2 } }, new int[][] { { EMOJI, 0 }, { BOX, FOREGROUND } }),
                CpalTableTest.table(1, 1, new int[] { 0, 1, 2 }, BLUE, HALF_WHITE, GREEN));
        ByteBuffer.wrap(tables.get("head")).putShort(18, (short) 64);
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', BOX } }));
        FontFace fallback = FontFaceTest.face(tables);

        // The fallback starts at 6.4, which is rounded to 6.5.
        PlacedTextLine line = TextLine.layOut(
                new ScaledFont(primary, 16), FontFallback.of(fallback), "bhb", Kerning.NONE)
                .place(0.4, 0, new SubpixelPositioning(2, 1));
        assertEquals(6.5, line.glyphs().get(1).position().x() + line.glyphs().get(1).position().fractionX());
        List<FontFace> asked = new ArrayList<>();
        List<Drawn> drawn = draw(line, new GlyphColors(TEXT, face -> {
            asked.add(face);
            return face == fallback ? 2 : 0; // The primary font has only two.
        }));
        assertEquals(List.of(RED, GREEN, TEXT, RED), drawn.stream().map(d -> d.mask().color()).toList());
        assertEquals(List.of(primary, fallback, primary), asked);
        PlacedMask emoji = drawn.get(1).mask().placed(); // from 6.5, -2.5 to 9, 0
        assertPlace(emoji, 6, -3, 3, 3);
        assertEquals(64, Byte.toUnsignedInt(emoji.mask().coverage()[0]));
        assertEquals(128, Byte.toUnsignedInt(emoji.mask().coverage()[3]));
        assertEquals(255, Byte.toUnsignedInt(emoji.mask().coverage()[4]));
        assertPlace(drawn.get(2).mask().placed(), 6, -2, 2, 2); // from 6.75, -2 to 7.75, 0
        assertEquals(Optional.of(new PixelBounds(1.5, -8, 13, 0)), line.colorInkBounds());
    }

    @Test
    void compositesTranslucentLayersInOrder() throws FontFormatException {
        // Opaque red up to column 9, then half-transparent white from 1 to 5, and the text color from -2 to 2.
        FontFace face = face(new int[][] { { EMOJI, 0, 3 } },
                new int[][] { { WIDE, 0 }, { BOX, 1 }, { HOOK, FOREGROUND } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "\uD83D\uDE00").place(0, 0, UNRESTRICTED);
        ColorImage image = ColorImage.covering(line.colorInkBounds().orElseThrow());
        line.draw(RASTERIZER, new GlyphColors(0x80000000), (_, mask) -> image.draw(mask));
        int pink = 0xFFFF8080;
        assertEquals(0x80000000, image.colorAt(-1, -1)); // only the foreground
        assertEquals(0x80000000, image.colorAt(1, 2)); // below the baseline
        assertEquals(0xFF7F0000, image.colorAt(0, -1)); // the foreground over red
        assertEquals(0xFF7F4040, image.colorAt(1, -1)); // the foreground over pink
        assertEquals(pink, image.colorAt(1, -8)); // above the hook
        assertEquals(pink, image.colorAt(4, -1));
        assertEquals(RED, image.colorAt(5, -1));
        assertEquals(0, image.colorAt(-1, -7));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 200 })
    void boundsReadEveryDifferentGlyphOnce(int repetitions) throws FontFormatException {
        int[][] layers = new int[ColorGlyph.MAX_LAYERS][];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new int[] { WIDE, 0 };
        }
        FontFace face = face(new int[][] { { EMOJI, 0, layers.length } }, layers);
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "\uD83D\uDE00".repeat(repetitions))
                .place(0, 0, UNRESTRICTED);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertEquals(
                Optional.of(new PixelBounds(0, -8, 12 * (repetitions - 1) + 9, 0)), line.colorInkBounds()));
    }

    private record Drawn(PlacedGlyph glyph, LayerMask mask) {}

    private static List<Drawn> draw(PlacedTextLine line, GlyphColors colors) throws FontFormatException {
        List<Drawn> result = new ArrayList<>();
        line.draw(RASTERIZER, colors, (glyph, mask) -> result.add(new Drawn(glyph, mask)));
        return result;
    }

    private static List<LayerMask> draw(ColorGlyph glyph, GlyphColors colors) throws FontFormatException {
        List<LayerMask> result = new ArrayList<>();
        glyph.draw(RASTERIZER, 1, GlyphPosition.unrestricted(0, 0), colors, result::add);
        return result;
    }

    private static void assertPlace(PlacedMask placed, int left, int top, int width, int height) {
        assertEquals(List.of(left, top, width, height),
                List.of(placed.left(), placed.top(), placed.mask().width(), placed.mask().height()));
    }

    /** Creates a font with a COLR table of version 1 and two palettes. */
    private static FontFace face(int[][] baseGlyphs, int[][] layers) throws FontFormatException {
        return face(ColrTableTest.table(1, baseGlyphs, layers), CPAL);
    }

    private static FontFace face(byte[] colr, byte[] cpal) throws FontFormatException {
        return FontFaceTest.face(tables(colr, cpal));
    }

    private static Map<String, byte[]> tables(byte[] colr, byte[] cpal) {
        Map<String, byte[]> tables = TextLineTest.tables();
        if (colr != null) {
            tables.put("COLR", colr);
        }
        if (cpal != null) {
            tables.put("CPAL", cpal);
        }
        return tables;
    }
}
