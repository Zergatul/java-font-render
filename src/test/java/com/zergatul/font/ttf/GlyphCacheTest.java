package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GvarBuilder.Tuple;
import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Drawing with masks from a cache, compared to drawing without one. The fonts have the glyphs of {@link TextLineTest}
 * at one pixel per unit and 16 pixels per em. Glyph 8 is malformed.
 */
class GlyphCacheTest {

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int EMPTY = 3; // " ", advance 4
    private static final int WIDE = 6; // "f", advance 4
    private static final int MALFORMED = 8;
    private static final int EMOJI = 9; // advance 12
    private static final String GRIN = "\uD83D\uDE00";

    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int HALF_WHITE = 0x80FFFFFF;
    private static final int TEXT = 0xFF102030;

    private static final GlyphPositioning QUARTERS = new SubpixelPositioning(4, 1);
    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);

    /** Counts the masks. Its key is that of the actual rasterizer, so all of them with the same samples are equal. */
    private static final class CountingRasterizer implements Rasterizer {

        private final Rasterizer rasterizer;
        private int count;

        CountingRasterizer(int samples) {
            rasterizer = new ReferenceSupersamplingRasterizer(samples);
        }

        @Override
        public CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY) {
            count++;
            return rasterizer.rasterize(outline, scale, fractionX, fractionY);
        }

        @Override
        public Object cacheKey() {
            return rasterizer.cacheKey();
        }
    }

    /**
     * Stands for a texture on a graphics card. Entries only say where a glyph is in the texture and how to place it.
     * After an upload, the mask is overwritten, so nothing can depend on it any longer.
     */
    private static final class Atlas implements GlyphCache<Atlas.Region> {

        private static final int WIDTH = 256;

        record Region(int u, int v, int width, int height, int left, int top) {}

        private final byte[] texture = new byte[WIDTH * 1024];
        private final Map<GlyphKey, Optional<Region>> regions = new HashMap<>(); // empty without any pixels
        private int uploads;
        private int nextU;
        private int nextV;
        private int rowHeight;

        @Override
        public Region getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize) {
            return regions.computeIfAbsent(key, _ -> {
                CoverageMask mask = rasterize.get();
                return mask.isEmpty() ? Optional.empty() : Optional.of(upload(mask));
            }).orElse(null);
        }

        private Region upload(CoverageMask mask) {
            uploads++;
            if (nextU + mask.width() > WIDTH) {
                nextU = 0;
                nextV += rowHeight;
                rowHeight = 0;
            }
            for (int row = 0; row < mask.height(); row++) {
                System.arraycopy(mask.coverage(), row * mask.width(),
                        texture, (nextV + row) * WIDTH + nextU, mask.width());
            }
            Arrays.fill(mask.coverage(), (byte) 77);
            Region region = new Region(nextU, nextV, mask.width(), mask.height(), mask.left(), mask.top());
            nextU += mask.width();
            rowHeight = Math.max(rowHeight, mask.height());
            return region;
        }

        /** Blends a rectangle of the texture into an image, as a shader would do. */
        void draw(ColorImage image, CachedMask<Region> mask, int color) {
            Region region = mask.entry();
            for (int row = 0; row < region.height(); row++) {
                for (int column = 0; column < region.width(); column++) {
                    int x = mask.x() + region.left() + column - image.left();
                    int y = mask.y() + region.top() + row - image.top();
                    assertTrue(x >= 0 && x < image.width() && y >= 0 && y < image.height());
                    int coverage = Byte.toUnsignedInt(
                            texture[(region.v() + row) * WIDTH + region.u() + column]);
                    int pixel = y * image.width() + x;
                    if (coverage > 0) {
                        image.pixels()[pixel] = ColorImage.over(image.pixels()[pixel], color, coverage);
                    }
                }
            }
        }
    }

    // Comparison with drawing without a cache

    @Test
    void textureShowsTheSameText() throws FontFormatException {
        FontFace face = FontFaceTest.face(TextLineTest.tables());
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        for (int pass = 0; pass < 2; pass++) {
            int drawn = 0;
            for (double pixelsPerEm : new double[] { 7, 16, 21.5 }) {
                for (GlyphPositioning positioning : List.of(UNRESTRICTED, QUARTERS, new SubpixelPositioning(1, 2))) {
                    PlacedTextLine line = TextLine.layOut(new ScaledFont(face, pixelsPerEm), "bj f\u0301.b" + GRIN)
                            .place(-9.3, 4.7, positioning);
                    List<PlacedGlyph> glyphs = new ArrayList<>();
                    ColorImage expected = canvas();
                    line.draw(rasterizer.rasterizer, (glyph, mask) -> {
                        glyphs.add(glyph);
                        expected.draw(mask, TEXT);
                    });
                    ColorImage actual = canvas();
                    List<PlacedGlyph> cached = new ArrayList<>();
                    line.draw(rasterizer, atlas, (glyph, mask) -> {
                        cached.add(glyph);
                        atlas.draw(actual, mask, TEXT);
                    });
                    assertEquals(glyphs, cached);
                    assertArrayEquals(expected.pixels(), actual.pixels());
                    drawn += glyphs.size();
                }
            }
            // At exact fractions of the second size, some are the same with different positioning.
            assertTrue(atlas.uploads < drawn);
            assertEquals(atlas.regions.size(), rasterizer.count); // also in the second pass
        }
    }

    @Test
    void textureShowsTheSameColors() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMPTY, 3, 2 }, { EMOJI, 0, 3 } }, new int[][] {
                { WIDE, 0 }, { BOX, 1 }, { HOOK, FOREGROUND }, // red, then translucent, then the text
                { EMPTY, 0 }, { BOX, 1 } });
        ScaledFont font = new ScaledFont(face, 16);
        String text = "b" + GRIN + " j" + GRIN + "\uFE0E" + GRIN;
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        int rasterized = 0;
        for (int foreground : new int[] { TEXT, 0x40FF0000, 0 }) {
            for (int palette = 0; palette < 2; palette++) {
                int index = palette;
                GlyphColors colors = new GlyphColors(foreground, _ -> index);
                PlacedTextLine line = TextLine.layOut(font, text).place(-20, 0.25, UNRESTRICTED);
                List<ColorLayer> layers = new ArrayList<>();
                List<Integer> expectedColors = new ArrayList<>();
                ColorImage expected = canvas();
                line.draw(rasterizer.rasterizer, colors, (_, layer) -> {
                    layers.add(layer.layer());
                    expectedColors.add(layer.color());
                    expected.draw(layer);
                });
                ColorImage actual = canvas();
                List<ColorLayer> cached = new ArrayList<>();
                List<Integer> actualColors = new ArrayList<>();
                line.draw(rasterizer, colors, atlas, (_, layer) -> {
                    cached.add(layer.layer());
                    actualColors.add(layer.color());
                    atlas.draw(actual, layer.mask(), layer.color());
                });
                assertEquals(layers, cached); // from bottom to top, without the empty one
                assertEquals(10, layers.size());
                assertEquals(expectedColors, actualColors);
                assertArrayEquals(expected.pixels(), actual.pixels());
                if (rasterized == 0) {
                    rasterized = rasterizer.count;
                    assertEquals(5, rasterized); // three layers, the empty one and the emoji as text
                    assertEquals(4, atlas.uploads);
                }
                assertEquals(rasterized, rasterizer.count); // The colors are not a part of the masks.
            }
        }
    }

    @Test
    void singleGlyphsUseTheSameEntries() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMOJI, 0, 2 } }, new int[][] { { WIDE, 0 }, { BOX, FOREGROUND } });
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        GlyphPosition position = QUARTERS.resolve(3.25, -2);
        List<CachedLayer<Atlas.Region>> layers = new ArrayList<>();
        face.colorGlyph(EMOJI).draw(rasterizer, 1, position, new GlyphColors(TEXT), atlas, layers::add);
        assertEquals(List.of(RED, TEXT), layers.stream().map(CachedLayer::color).toList());
        assertEquals(new CachedMask<>(3, -2, new Atlas.Region(0, 0, 10, 8, 0, -8)), layers.getFirst().mask());
        assertEquals(2, rasterizer.count);

        // The layers are also glyphs, whose masks do not depend on how they are used.
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), "fb" + GRIN);
        List<Atlas.Region> regions = new ArrayList<>();
        line.place(0.25, 7, UNRESTRICTED).draw(rasterizer, atlas, (_, mask) -> regions.add(mask.entry()));
        assertEquals(layers.get(0).mask().entry(), regions.get(0));
        assertEquals(layers.get(1).mask().entry(), regions.get(1));
        assertEquals(3, rasterizer.count); // The emoji itself is another glyph.
        assertSame(regions.get(0), atlas.getOrCreate(
                GlyphKey.of(face.defaultInstance(), WIDE, 1, position, rasterizer), () -> fail()));
    }

    // Reuse

    @Test
    void layerChecksAreSharedOnlyWithinTheSamePresentation() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 0 } });
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), GRIN + GRIN + "\uFE0E" + GRIN);
        ColorGlyph first = line.colorGlyph(line.glyphs().get(0));
        ColorGlyph text = line.colorGlyph(line.glyphs().get(1));
        assertTrue(first.isColored());
        assertFalse(text.isColored());
        assertSame(first, line.colorGlyph(line.glyphs().get(2)));
    }

    @Test
    void whollyDifferentPlacesShareEntries() throws FontFormatException {
        FontFace face = FontFaceTest.face(TextLineTest.tables());
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        for (double[] origin : new double[][] { { 0.25, 0 }, { 100.25, -7 }, { -3.75, 1 << 29 } }) {
            for (GlyphPositioning positioning : List.of(QUARTERS, UNRESTRICTED, new SubpixelPositioning(8, 8))) {
                // Every line is laid out again, and the box occurs twice.
                PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), "bjb")
                        .place(origin[0], origin[1], positioning);
                List<Integer> lefts = new ArrayList<>();
                List<Integer> tops = new ArrayList<>();
                line.draw(rasterizer, atlas, (_, mask) -> {
                    lefts.add(mask.x() + mask.entry().left());
                    tops.add(mask.y() + mask.entry().top());
                });
                int x = (int) Math.floor(origin[0]);
                int y = (int) origin[1];
                assertEquals(List.of(x + 1, x + 4, x + 10), lefts);
                assertEquals(List.of(y - 8, y - 6, y - 8), tops);
            }
        }
        assertEquals(2, rasterizer.count);
        assertEquals(2, atlas.uploads);
        // Another rasterizer with the same samples is as good as this one.
        TextLine.layOut(new ScaledFont(face, 16), "bj").place(0.25, 0, UNRESTRICTED)
                .draw(new ReferenceSupersamplingRasterizer(4), atlas, (_, _) -> {});
        assertEquals(2, atlas.uploads);
    }

    @Test
    void instancesWithTheSameCoordinatesShareEntries() throws FontFormatException {
        FontFace face = variable();
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        List<Atlas.Region> regions = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) {
                FontInstance instance = face.instance(settings);
                TextLine.layOut(new ScaledFont(instance, 16), "b").place(0, 0, UNRESTRICTED)
                        .draw(rasterizer, atlas, (_, mask) -> regions.add(mask.entry()));
            }
        }
        assertNotSame(face.instance(BOLD), face.instance(BOLD));
        assertEquals(2, rasterizer.count);
        assertEquals(List.of(4, 8, 4, 8), regions.stream().map(Atlas.Region::width).toList());
        assertEquals(regions.subList(0, 2), regions.subList(2, 4));
    }

    // Everything that changes the mask

    @Test
    void everythingElseHasItsOwnEntry() throws FontFormatException {
        FontFace face = variable();
        FontFace same = variable(); // equal data, but read separately
        List<GlyphKey> keys = List.of(
                key(face.defaultInstance(), BOX, 1, 0, 0, 4),
                key(same.defaultInstance(), BOX, 1, 0, 0, 4),
                key(face.instance(BOLD), BOX, 1, 0, 0, 4),
                key(face.instance(VariationSettings.DEFAULT.with("wght", 899)), BOX, 1, 0, 0, 4),
                key(face.defaultInstance(), HOOK, 1, 0, 0, 4),
                key(face.defaultInstance(), BOX, Math.nextUp(1.0), 0, 0, 4),
                key(face.defaultInstance(), BOX, 1, 0.25, 0, 4),
                key(face.defaultInstance(), BOX, 1, 0, 0.25, 4),
                key(face.defaultInstance(), BOX, 1, Math.nextUp(0.25), 0, 4), // exact
                key(face.defaultInstance(), BOX, 1, 0, 0, 5));
        assertEquals(keys.size(), new HashSet<>(keys).size());
        assertEquals(keys.getFirst(), key(face.defaultInstance(), BOX, 1, 0, 0, 4));
        assertEquals(keys.get(2), key(face.instance(BOLD), BOX, 1, 0, 0, 4));

        // In lines, each change results in new masks, which are the same as without a cache.
        Atlas atlas = new Atlas();
        Set<Integer> uploads = new HashSet<>();
        for (int samples : new int[] { 4, 7 }) {
            CountingRasterizer rasterizer = new CountingRasterizer(samples);
            for (FontInstance instance : List.of(
                    face.defaultInstance(), face.instance(BOLD), same.instance(BOLD))) {
                for (double pixelsPerEm : new double[] { 15, 16 }) {
                    for (double y : new double[] { 0.1, 0.6 }) {
                        PlacedTextLine line = TextLine.layOut(new ScaledFont(instance, pixelsPerEm), "bj")
                                .place(0.4, y, UNRESTRICTED);
                        ColorImage expected = canvas();
                        line.draw(rasterizer.rasterizer, (_, mask) -> expected.draw(mask, TEXT));
                        ColorImage actual = canvas();
                        line.draw(rasterizer, atlas, (_, mask) -> atlas.draw(actual, mask, TEXT));
                        assertArrayEquals(expected.pixels(), actual.pixels());
                        uploads.add(atlas.uploads);
                    }
                }
            }
        }
        assertEquals(2 * 3 * 2 * 2, uploads.size());
        assertEquals(2 * uploads.size(), atlas.uploads);
    }

    private static GlyphKey key(
            FontInstance instance, int glyphId, double scale, double fractionX, double fractionY, int samples) {
        return GlyphKey.of(instance, glyphId, scale, new GlyphPosition.Unrestricted(3, -4, fractionX, fractionY),
                new ReferenceSupersamplingRasterizer(samples));
    }

    @Test
    void bothZerosAreTheSamePosition() throws FontFormatException {
        FontInstance instance = FontFaceTest.face(TextLineTest.tables()).defaultInstance();
        assertEquals(key(instance, BOX, 1, 0.0, 0.0, 4), key(instance, BOX, 1, -0.0, -0.0, 4));
        assertEquals(key(instance, BOX, 1, 0.0, 0.0, 4).hashCode(), key(instance, BOX, 1, -0.0, -0.0, 4).hashCode());
    }

    @Test
    void replacedOutlinesHaveTheirOwnEntries() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        FontFace face = FontFaceTest.face(tables);
        FontFace first = face.withOutlines(CffFaceTest::empty);
        FontFace second = face.withOutlines(CffFaceTest::empty);
        assertEquals(3, Set.of(face.key(), first.key(), second.key()).size());
        assertSame(first.key(), first.defaultInstance().face().key());
    }

    /** Otherwise, a cache would keep the data of every font that it has ever seen. */
    @Test
    void keysDoNotReferToTheFont() {
        assertEquals(0, FontFace.Key.class.getDeclaredFields().length);
        Map<Class<?>, Integer> fields = new HashMap<>();
        for (var field : GlyphKey.class.getDeclaredFields()) {
            fields.merge(field.getType(), 1, Integer::sum);
        }
        assertEquals(Map.of(FontFace.Key.class, 1, NormalizedCoordinates.class, 1,
                int.class, 1, double.class, 3, Object.class, 1), fields);
        assertEquals(new ReferenceSupersamplingRasterizer(3), new ReferenceSupersamplingRasterizer(3).cacheKey());
    }

    // Selection of glyphs

    @Test
    void onlyTheResultsOfSubstitutionsCount() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }))));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        List<Integer> glyphIds = new ArrayList<>();
        GlyphCache<String> cache = (key, _) -> {
            glyphIds.add(key.glyphId());
            return "entry";
        };
        List<CachedMask<String>> masks = new ArrayList<>();
        TextLine.layOut(font, "bjf", Kerning.NONE, Substitutions.STANDARD).place(0, 0, UNRESTRICTED)
                .draw(new ReferenceSupersamplingRasterizer(1), cache, (_, mask) -> masks.add(mask));
        assertEquals(List.of(WIDE, WIDE), glyphIds);
        assertEquals(List.of(new CachedMask<>(0, 0, "entry"), new CachedMask<>(4, 0, "entry")), masks);
    }

    /** All characters have the same glyph ID, but not the same mask. */
    @Test
    void fallbackFontsAndVariationSelectorsAreNotMixedUp() throws FontFormatException {
        FontFace primary = colored(new int[][] { { BOX, 0, 1 } }, new int[][] { { HOOK, 0 } });
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', BOX } }));
        tables.put("head", HeadTableTest.validTable().putShort(18, (short) 64).array()); // four times smaller
        FontFace fallback = FontFaceTest.face(tables);
        PlacedTextLine line = TextLine.layOut(new ScaledFont(primary, 16), FontFallback.of(fallback),
                "bhb\uFE0Eh\uFE0Eb", Kerning.NONE).place(0, 0, new SubpixelPositioning(1, 1));
        assertEquals(List.of(BOX, BOX, BOX, BOX, BOX),
                line.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        for (int pass = 0; pass < 2; pass++) {
            ColorImage expected = canvas();
            line.draw(rasterizer.rasterizer, new GlyphColors(TEXT), (_, layer) -> expected.draw(layer));
            ColorImage actual = canvas();
            line.draw(rasterizer, new GlyphColors(TEXT), atlas,
                    (_, layer) -> atlas.draw(actual, layer.mask(), layer.color()));
            assertArrayEquals(expected.pixels(), actual.pixels());
            assertEquals(3, rasterizer.count); // the hook, and both boxes
        }
    }

    // Empty masks

    @Test
    void emptyMasksAreRememberedWithoutStorage() throws FontFormatException {
        ScaledFont font = new ScaledFont(FontFaceTest.face(TextLineTest.tables()), 16);
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        for (int pass = 0; pass < 2; pass++) {
            List<Integer> glyphIds = new ArrayList<>();
            TextLine.layOut(font, " b . b ").place(0, 0, UNRESTRICTED)
                    .draw(rasterizer, atlas, (glyph, _) -> glyphIds.add(glyph.glyph().glyphId()));
            assertEquals(List.of(BOX, BOX), glyphIds);
            assertEquals(3, rasterizer.count);
            assertEquals(1, atlas.uploads);
        }
    }

    // Problems

    /** A cached layer must not hide that another one is malformed, whether the line is new or not. */
    @Test
    void malformedLayersAlwaysFail() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMOJI, 0, 3 } },
                new int[][] { { WIDE, 0 }, { MALFORMED, 0 }, { BOX, 0 } });
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        Atlas atlas = new Atlas();
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), "b" + GRIN + "b");
        for (int pass = 0; pass < 3; pass++) {
            PlacedTextLine placed = line.place(pass, 0, UNRESTRICTED);
            List<Integer> expected = new ArrayList<>();
            String message = assertThrows(FontFormatException.class, () -> placed.draw(
                    rasterizer.rasterizer, new GlyphColors(TEXT),
                    (_, layer) -> expected.add(layer.layer().glyphId()))).getMessage();
            assertEquals(List.of(BOX, WIDE), expected);
            List<Integer> actual = new ArrayList<>();
            assertEquals(message, assertThrows(FontFormatException.class, () -> placed.draw(
                    rasterizer, new GlyphColors(TEXT), atlas,
                    (_, layer) -> actual.add(layer.layer().glyphId()))).getMessage());
            assertEquals(expected, actual);
            assertEquals(2, rasterizer.count);
            // The text can still be shown without colors.
            assertDoesNotThrow(() -> placed.draw(new ReferenceSupersamplingRasterizer(1), atlas, (_, _) -> {}));
        }
    }

    /** Layers that are already in the cache still count, so that the result does not depend on it. */
    @Test
    void tooComplexGlyphsAlwaysFail() throws FontFormatException {
        int points = 1 << 14;
        int limit = ColorGlyph.MAX_COMPLEXITY / (points + 1);
        int[][] layers = new int[ColorGlyph.MAX_LAYERS + 1][];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new int[] { i < ColorGlyph.MAX_LAYERS / 2 ? WIDE : BOX, 0 };
        }
        Map<String, byte[]> tables = TextLineTest.tables();
        // Only the first half of the layers has many points, all of which are the same.
        GlyfTableTest.Data complex = new GlyfTableTest.Data().header(1).int16(points - 1).int16(0);
        for (int i = 0; i < points / 256; i++) {
            complex.int8(0x31 | 0x08, 255); // repeats a point that does not move
        }
        replaceGlyph(tables, WIDE, complex.toArray());
        tables.put("COLR", ColrTableTest.table(0, new int[][] {
                { HOOK, 512, 513 }, { EMPTY, 0, limit }, { EMOJI, 0, limit + 1 } }, layers));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, RED));
        FontFace face = FontFaceTest.face(tables);
        ScaledFont font = new ScaledFont(face, 16);
        CoverageMaskCache cache = new CoverageMaskCache(1 << 20);
        for (int pass = 0; pass < 2; pass++) {
            int[] drawn = new int[2];
            TextLine.layOut(font, " j").place(0, 0, UNRESTRICTED).draw(
                    new ReferenceSupersamplingRasterizer(1), new GlyphColors(TEXT), cache,
                    (glyph, _) -> drawn[glyph.glyph().textIndex()]++);
            assertEquals(0, drawn[0]); // The points have no area.
            assertEquals(513, drawn[1]);
            PlacedTextLine line = TextLine.layOut(font, GRIN).place(0, 0, UNRESTRICTED);
            for (int i = 0; i < 2; i++) {
                assertEquals("layers of color glyph are too complex", assertThrows(FontFormatException.class,
                        () -> line.draw(new ReferenceSupersamplingRasterizer(1), new GlyphColors(TEXT), cache,
                                (_, _) -> fail())).getMessage());
            }
        }
        assertEquals(2, cache.size());
    }

    private static void replaceGlyph(Map<String, byte[]> tables, int glyphId, byte[] glyph) {
        ByteBuffer loca = ByteBuffer.wrap(tables.get("loca"));
        int start = loca.getInt(4 * glyphId);
        int end = loca.getInt(4 * glyphId + 4);
        byte[] glyf = tables.get("glyf");
        tables.put("glyf", new GlyfTableTest.Data().bytes(Arrays.copyOf(glyf, start)).bytes(glyph)
                .bytes(Arrays.copyOfRange(glyf, end, glyf.length)).toArray());
        for (int i = glyphId + 1; i < loca.capacity() / 4; i++) {
            loca.putInt(4 * i, loca.getInt(4 * i) + glyph.length - (end - start));
        }
    }

    @Test
    void missingPalettesAlwaysFail() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMOJI, 0, 1 } }, new int[][] { { WIDE, 0 } });
        Atlas atlas = new Atlas();
        ColorGlyph glyph = face.colorGlyph(EMOJI);
        GlyphPosition position = GlyphPosition.unrestricted(0, 0);
        for (int pass = 0; pass < 2; pass++) {
            assertThrows(IllegalArgumentException.class, () -> glyph.draw(new ReferenceSupersamplingRasterizer(1), 1,
                    position, new GlyphColors(TEXT, _ -> 2), atlas, _ -> fail()));
            glyph.draw(new ReferenceSupersamplingRasterizer(1), 1, position, new GlyphColors(TEXT, _ -> 1), atlas,
                    layer -> assertEquals(GREEN, layer.color()));
        }
        assertEquals(1, atlas.uploads);
    }

    @Test
    void rejectedGlyphsAreNotRemembered() throws FontFormatException {
        // At one sample per pixel, the box fits, but the emoji is too large.
        ScaledFont font = new ScaledFont(FontFaceTest.face(TextLineTest.tables()), 16 * 850);
        PlacedTextLine line = TextLine.layOut(font, "b" + GRIN + "b").place(0, 0, UNRESTRICTED);
        CountingRasterizer rasterizer = new CountingRasterizer(1);
        CoverageMaskCache cache = new CoverageMaskCache(1 << 26);
        for (int pass = 0; pass < 2; pass++) {
            List<PlacedGlyph> drawn = new ArrayList<>();
            assertThrows(IllegalArgumentException.class,
                    () -> line.draw(rasterizer, cache, (glyph, _) -> drawn.add(glyph)));
            assertEquals(line.glyphs().subList(0, 1), drawn);
            assertEquals(2 + pass, rasterizer.count); // tries the second glyph again
            assertEquals(1, cache.size());
        }
    }

    /** Layers that were evicted in the meantime are read again, one at a time. */
    @Test
    void evictedEntriesAreCreatedAgain() throws FontFormatException {
        FontFace face = colored(new int[][] { { EMOJI, 0, 3 } },
                new int[][] { { WIDE, 0 }, { BOX, 1 }, { HOOK, FOREGROUND } });
        PlacedTextLine line = TextLine.layOut(new ScaledFont(face, 16), GRIN + "b").place(0.5, 0.5, UNRESTRICTED);
        ColorImage expected = canvas();
        line.draw(new ReferenceSupersamplingRasterizer(4), new GlyphColors(TEXT), (_, layer) -> expected.draw(layer));
        line.colorInkBounds(); // has already checked the layers
        CountingRasterizer rasterizer = new CountingRasterizer(4);
        CoverageMaskCache cache = new CoverageMaskCache(1 << 20);
        int[] totals = { 3, 3, 4, 7 };
        for (int pass = 0; pass < totals.length; pass++) {
            if (pass == 2) {
                cache.removeIf(key -> key.glyphId() == HOOK);
            } else if (pass == 3) {
                cache.clear();
            }
            ColorImage actual = canvas();
            line.draw(rasterizer, new GlyphColors(TEXT), cache, (glyph, layer) -> actual.draw(
                    glyph.position().place(layer.mask().entry()), layer.color()));
            assertArrayEquals(expected.pixels(), actual.pixels());
            assertEquals(totals[pass], rasterizer.count);
        }
    }

    // Helpers

    private static ColorImage canvas() {
        return new ColorImage(-64, -64, 160, 128);
    }

    /** Creates a font with two palettes. */
    static FontFace colored(int[][] baseGlyphs, int[][] layers) throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("COLR", ColrTableTest.table(0, baseGlyphs, layers));
        tables.put("CPAL", CpalTableTest.table(0, 2, new int[] { 0, 2 }, RED, HALF_WHITE, GREEN, 0));
        return FontFaceTest.face(tables);
    }

    /** Creates a font whose box is twice as wide at the greatest weight, from 1 to 9. */
    static FontFace variable() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("fvar", FvarTableTest.table(
                false, List.of(new FvarTableTest.Axis("wght", 100, 400, 900, 0, 256))));
        byte[][] glyphs = new byte[10][0];
        byte[] deltas = new GlyfTableTest.Data().int8(0, 7, 0, 4, 4, 0, 0, 0, 0, 0, 0x87).toArray();
        glyphs[BOX] = GvarBuilder.glyph(null, new Tuple(GvarOutlineTest.OWN, new double[] { 1 }, deltas));
        tables.put("gvar", GvarBuilder.table(1, true, new double[0][], glyphs));
        return FontFaceTest.face(tables);
    }
}
