package com.zergatul.font.api;

import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.DeferredGlyph;
import com.zergatul.font.ttf.DeferredLayer;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.ObjectGraph;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.SegmentedText;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deferred drawing, layout caches and sharing between threads, only with the public API. {@link GlyphAtlasTest} draws
 * with them. At 16 pixels per em, all units of {@link FontData#text()} are pixels.
 */
class DeferredTextTest {

    private static final String ACCENT = "\u0301";
    private static final String GRIN = "\uD83D\uDE00";
    private static final int RED = 0xFFFF0000;
    private static final int TEXT = 0x80102030;

    private final FontFace face = face(FontData.text());
    private final ScaledFont font = new ScaledFont(face, 16);

    // Glyphs and layers

    @Test
    void glyphsHaveTheirPlaceInTheText() throws FontFormatException {
        TextLine line = font.layout(new SegmentedText(List.of("b", "", GRIN + "fj", " ")), TextOptions.DEFAULT);
        List<List<Integer>> glyphs = new ArrayList<>(); // segment, index in the text and number of layers
        line.drawDeferred(0, 0, glyph -> glyphs.add(
                List.of(glyph.segmentIndex(), glyph.textIndex(), glyph.layers().size())));
        assertEquals(List.of(List.of(0, 0, 1), List.of(2, 1, 2), List.of(2, 3, 1), List.of(3, 5, 1)), glyphs);
    }

    @Test
    void layersKnowWhichColorsAreFixed() throws FontFormatException {
        List<DeferredGlyph> glyphs = glyphs(font.layout("b" + GRIN + GRIN + "\uFE0E"), 0, 0);
        for (int color : new int[] { 0, TEXT, 0xFF00FF00 }) {
            assertEquals(List.of(List.of(color), List.of(RED, color), List.of(color)),
                    glyphs.stream().map(glyph -> glyph.layers().stream().map(layer -> layer.color(color)).toList())
                            .toList());
        }
        assertThrows(UnsupportedOperationException.class, () -> glyphs.getFirst().layers().clear());
        assertThrows(UnsupportedOperationException.class, () -> glyphs.get(1).layers().clear());
    }

    @Test
    void masksAreRelativeToWholePixels() throws FontFormatException {
        DeferredLayer layer = glyphs(font.layout("b"), -3.3, 7.4).getFirst().layers().getFirst(); // at -3.25, 7
        assertEquals(List.of(-4, 7), List.of(layer.x(), layer.y()));
        CoverageMask mask = layer.request().rasterize();
        assertEquals(List.of(1, -8, 5, 8), List.of(mask.left(), mask.top(), mask.width(), mask.height()));
        assertFalse(mask.isEmpty());
        assertEquals(5 * 8, mask.coverage().length);
        assertEquals(64, Byte.toUnsignedInt(mask.coverage()[0]));
        assertEquals(255, Byte.toUnsignedInt(mask.coverage()[1]));
        assertEquals(191, Byte.toUnsignedInt(mask.coverage()[4]));

        CoverageMask space = glyphs(font.layout(" "), 0, 0).getFirst().layers().getFirst().request().rasterize();
        assertTrue(space.isEmpty());
        assertEquals(0, space.coverage().length);
    }

    // Keys

    @Test
    void equalKeysStandForEqualMasks() throws FontFormatException {
        TextOptions whole = TextOptions.DEFAULT.withSubpixelSteps(1);
        GlyphKey key = key("b", whole, 0);
        assertEquals(key, key("b", whole, 100.4)); // another place
        assertEquals(key.hashCode(), key("b", whole, 100.4).hashCode());
        assertEquals(key, key("b", whole.withLetterSpacing(3).withKerning(false).withLigatures(false), 0));
        assertEquals(key, key("fj", whole, 0)); // a ligature with the same glyph
        assertEquals(key, key("b", TextOptions.DEFAULT, 1)); // at the same fraction
        assertEquals(key, glyphs(new ScaledFont(face, 16).layout("b", whole), 0, 0)
                .getFirst().layers().getFirst().request().key());

        assertNotEquals(key, key("b", TextOptions.DEFAULT, 0.25));
        assertNotEquals(key, key("b", whole.withSamples(4), 0));
        assertNotEquals(key, key("f", whole, 0));
        assertNotEquals(key, glyphs(new ScaledFont(face, 17).layout("b", whole), 0, 0)
                .getFirst().layers().getFirst().key());
        assertNotEquals(key, glyphs(new ScaledFont(face(FontData.text()), 16).layout("b", whole), 0, 0)
                .getFirst().layers().getFirst().key()); // the same data, but another font

        // Layers of the emoji are "f" and "j".
        List<DeferredLayer> layers = glyphs(font.layout(GRIN, whole), 0, 0).getFirst().layers();
        assertEquals(List.of(key("f", whole, 0), key("j", whole, 0)),
                layers.stream().map(DeferredLayer::key).toList());
    }

    private GlyphKey key(String text, TextOptions options, double x) throws FontFormatException {
        return glyphs(font.layout(text, options), x, 0).getFirst().layers().getFirst().key();
    }

    @Test
    void keysTellWhichFaceTheyAreFrom() throws FontFormatException {
        FontFace small = face(FontData.characters("h", 32));
        TextOptions options = TextOptions.DEFAULT.withFallback(List.of(small));
        Set<GlyphKey> cache = new HashSet<>();
        for (double size : new double[] { 16, 20 }) {
            requests(new ScaledFont(face, size).layout("bh" + GRIN + "?", options), 0, 0)
                    .forEach(request -> cache.add(request.key()));
        }
        assertEquals(2 * 5, cache.size()); // "b", "h", two layers and the glyph for missing characters
        assertEquals(2, cache.stream().filter(key -> key.isFrom(small)).count());
        assertTrue(cache.stream().allMatch(key -> key.isFrom(small) != key.isFrom(face)));
        assertTrue(cache.stream().noneMatch(key -> key.isFrom(face(FontData.text()))));
        cache.removeIf(key -> key.isFrom(face));
        assertEquals(2, cache.size());
        assertThrows(NullPointerException.class, () -> cache.iterator().next().isFrom(null));
    }

    /** An atlas and pending tasks keep these objects. They must not keep a font in memory as well. */
    @Test
    void keysRequestsAndMasksDoNotReferToFonts() throws FontFormatException {
        FontFace small = face(FontData.characters("h", 32));
        LayoutCache cache = new LayoutCache();
        List<TextLine> lines = List.of(
                font.layout("b" + ACCENT + "h" + GRIN + " ", TextOptions.DEFAULT.withFallback(List.of(small)), cache),
                new ScaledFont(face(FontData.cff2()), 40).layout("abc", TextOptions.DEFAULT, cache));
        List<Object> kept = new ArrayList<>();
        for (TextLine line : lines) {
            for (int pass = 0; pass < 2; pass++) { // Only the first one checks the layers.
                for (GlyphRequest request : requests(line, 0.3, 0)) {
                    kept.addAll(List.of(request, request.key(), request.rasterize()));
                }
            }
        }
        Set<String> types = new HashSet<>();
        for (Object object : ObjectGraph.reachable(kept)) {
            assertFalse(object.getClass().isHidden()); // A lambda can refer to anything.
            types.add(object.getClass().getSimpleName());
        }
        assertTrue(types.containsAll(Set.of("GlyphRequest", "GlyphKey", "CoverageMask")), types.toString());
        for (String type : List.of("FontFace", "FontFile", "FontInstance", "FontReader", "TableDirectory", "ScaledFont",
                "TextLine", "LineGlyph", "TextOptions", "LayoutCache", "DeferredLayer", "DeferredMask")) {
            assertFalse(types.contains(type), type);
        }
        // This test would notice it.
        Set<Object> ofLine = ObjectGraph.reachable(lines.getFirst());
        assertTrue(ofLine.contains(face) && ofLine.contains(small));
        assertFalse(ofLine.contains(cache));
    }

    // Errors

    @Test
    void rejectsUnusableArguments() throws FontFormatException {
        for (String text : List.of("", "b")) {
            TextLine line = font.layout(text);
            assertThrows(NullPointerException.class, () -> line.drawDeferred(0, 0, null));
            for (double value : new double[] { Double.NaN, 1e10, -1e10 }) {
                assertThrows(IllegalArgumentException.class, () -> line.drawDeferred(value, 0, _ -> fail()));
                assertThrows(IllegalArgumentException.class, () -> line.drawDeferred(0, value, _ -> fail()));
            }
        }
        assertThrows(IllegalStateException.class, () -> font.layout("b").drawDeferred(0, 0, _ -> {
            throw new IllegalStateException();
        }));
        assertThrows(IllegalArgumentException.class, () -> new CoverageMask(0, 0, 2, 2, new byte[3]));
        assertThrows(IllegalArgumentException.class, () -> new CoverageMask(0, 0, -1, -1, new byte[1]));
        assertThrows(IllegalArgumentException.class, () -> new CoverageMask(0, 0, 1 << 16, 1 << 16, new byte[0]));

        assertThrows(IllegalArgumentException.class, () -> new LayoutCache(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new LayoutCache(0, -1));
        assertThrows(NullPointerException.class, () -> new LayoutCache().remove(null));
        assertThrows(NullPointerException.class, () -> font.layout("", TextOptions.DEFAULT, null));
        assertThrows(NullPointerException.class,
                () -> font.layout(SegmentedText.of(""), TextOptions.DEFAULT, null));
    }

    // Layout caches

    /** One cache for all kinds of lines at once, compared to layouts without any. */
    @Test
    void cachesDoNotAffectTheResult() throws FontFormatException {
        FontFace small = face(FontData.characters("h" + ACCENT, 32));
        FontFace tiny = face(FontData.characters("h", 64));
        FontFace cff = face(FontData.cff2());
        TextOptions standard = TextOptions.DEFAULT;
        List<TextOptions> options = List.of(standard, standard.withKerning(false), standard.withLigatures(false),
                standard.withLetterSpacing(0.5), standard.withLetterSpacing(-1), standard.withSubpixelSteps(1),
                standard.withSamples(2), standard.withFallback(List.of(small, tiny)),
                standard.withFallback(List.of(tiny, cff)));
        List<SegmentedText> texts = List.of(SegmentedText.of("bbfj" + GRIN + "h" + ACCENT + "a"), SegmentedText.of(""),
                new SegmentedText(List.of("bf", "jb" + ACCENT + ACCENT, "", GRIN + "\uFE0Ec")));
        List<ScaledFont> fonts = List.of(font, new ScaledFont(face, 11.3), new ScaledFont(cff, 30));
        for (LayoutCache cache : List.of(new LayoutCache(), new LayoutCache(0, 0), new LayoutCache(1, 1500),
                new LayoutCache(100, 0), new LayoutCache(0, Long.MAX_VALUE))) {
            for (int round = 0; round < 3; round++) {
                for (ScaledFont font : fonts) {
                    for (TextOptions option : options) {
                        for (SegmentedText text : texts) {
                            assertSameLine(font.layout(text, option), font.layout(text, option, cache));
                            assertSameLine(font.layout(text.text(), option), font.layout(text.text(), option, cache));
                        }
                    }
                }
                if (round == 0) {
                    cache.remove(small);
                    cache.remove(face);
                } else {
                    cache.clear();
                }
            }
        }
    }

    private static void assertSameLine(TextLine expected, TextLine actual) throws FontFormatException {
        assertEquals(expected.font(), actual.font());
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertEquals(describe(expected), describe(actual));
        assertEquals(expected.place(0.4, 0).bounds(), actual.place(0.4, 0).bounds());
    }

    /** Lists everything that a draw passes on. Equal keys stand for equal masks. */
    private static List<List<Object>> describe(TextLine line) throws FontFormatException {
        List<List<Object>> layers = new ArrayList<>();
        line.drawDeferred(0.4, 0, glyph -> glyph.layers().forEach(layer -> layers.add(List.of(
                glyph.segmentIndex(), glyph.textIndex(), layer.x(), layer.y(), layer.key(), layer.color(TEXT)))));
        return layers;
    }

    @Test
    void linesOutliveTheCache() throws FontFormatException {
        LayoutCache cache = new LayoutCache();
        TextLine line = font.layout("bb" + GRIN, TextOptions.DEFAULT, cache);
        cache.remove(face);
        cache.clear();
        assertArrayEquals(font.layout("bb" + GRIN).toImage(TEXT).pixels(), line.toImage(TEXT).pixels());
    }

    @Test
    void cachesDoNotHideProblems() throws FontFormatException {
        LayoutCache cache = new LayoutCache();
        for (int round = 0; round < 3; round++) {
            assertThrows(FontFormatException.class, () -> font.layout("bx", TextOptions.DEFAULT, cache));
            assertThrows(IllegalArgumentException.class, () -> font.layout("b\n", TextOptions.DEFAULT, cache));
            assertEquals(10, font.layout("bb", TextOptions.DEFAULT, cache).advanceWidth());
            assertThrows(FontFormatException.class, () -> new ScaledFont(face(FontData.withoutMetrics("b")), 16)
                    .layout("b", TextOptions.DEFAULT, cache));
        }
    }

    // Threads

    /**
     * Threads share files, faces, options and lines, and have caches and images of their own. Every round has a new
     * font, so that everything happens for the first time on all of them at once.
     */
    @Test
    void threadsCanShareFontsAndLines() throws Exception {
        String[] texts = { "bbfj" + GRIN + "h", "jb" + ACCENT + ACCENT + " " + GRIN + "\uFE0E" + GRIN, "?abcaf", "cab" };
        int threads = 6;
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < 25; round++) {
                FontFile textFile = FontFile.parse(FontData.text());
                FontFace text = textFile.face(0);
                FontFace cff = face(FontData.cff2());
                TextOptions options = TextOptions.DEFAULT.withFallback(
                        List.of(face(FontData.characters("h", 32)), cff, text));
                List<ScaledFont> fonts = List.of(new ScaledFont(text, 19.3), new ScaledFont(cff, 19.3));
                List<TextLine> shared = new ArrayList<>();
                List<int[]> expected = new ArrayList<>();
                for (ScaledFont font : fonts) {
                    for (String string : texts) {
                        shared.add(font.layout(string, options)); // not drawn yet
                        expected.add(font.layout(string, options).toImage(TEXT).pixels());
                    }
                }
                Map<GlyphKey, byte[]> masks = new ConcurrentHashMap<>();
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<?>> results = new ArrayList<>();
                for (int thread = 0; thread < threads; thread++) {
                    int first = thread;
                    results.add(executor.submit(() -> {
                        LayoutCache cache = new LayoutCache();
                        start.await();
                        assertArrayEquals(font.layout("bb").toImage(TEXT).pixels(),
                                new ScaledFont(textFile.face(0), 16).layout("bb").toImage(TEXT).pixels());
                        for (int i = 0; i < 2 * shared.size(); i++) {
                            int index = (first + i) % shared.size();
                            TextLine line = shared.get(index);
                            ScaledFont font = fonts.get(index / texts.length);
                            String string = texts[index % texts.length];
                            TextLine own = font.layout(string, options, cache);
                            assertEquals(describe(line), describe(own));
                            for (int j = 0; j < 10; j++) { // Without a cache, each of them reads the fonts again.
                                assertEquals(line.advanceWidth(), font.layout(string, options).advanceWidth());
                            }
                            for (GlyphRequest request : requests(line, 0, 0)) {
                                byte[] mask = request.rasterize().coverage();
                                byte[] other = masks.putIfAbsent(request.key(), mask);
                                assertArrayEquals(other == null ? mask : other, mask);
                            }
                            assertArrayEquals(expected.get(index), line.toImage(TEXT).pixels());
                            assertArrayEquals(expected.get(index), own.toImage(TEXT).pixels());
                        }
                        return null;
                    }));
                }
                for (Future<?> result : results) {
                    result.get();
                }
            }
        }
    }

    // Helpers

    /** Keeps the glyphs after the draw, which is only acceptable in a test. */
    private static List<DeferredGlyph> glyphs(TextLine line, double x, double y) throws FontFormatException {
        List<DeferredGlyph> glyphs = new ArrayList<>();
        line.drawDeferred(x, y, glyphs::add);
        return glyphs;
    }

    private static List<GlyphRequest> requests(TextLine line, double x, double y) throws FontFormatException {
        List<GlyphRequest> requests = new ArrayList<>();
        line.drawDeferred(x, y, glyph -> glyph.layers().forEach(layer -> requests.add(layer.request())));
        return requests;
    }

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
