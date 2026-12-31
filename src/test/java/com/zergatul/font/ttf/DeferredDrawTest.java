package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.*;

/** Drawing with masks that are rasterized later, compared to drawing with a {@link GlyphCache}. */
class DeferredDrawTest {

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int EMPTY = 3; // " ", advance 4
    private static final int WIDE = 6; // "f", advance 4
    private static final int MALFORMED = 8;
    private static final int EMOJI = 9; // advance 12
    private static final String GRIN = "\uD83D\uDE00";

    private static final int RED = 0xFFFF0000;
    private static final int HALF_WHITE = 0x80FFFFFF;
    private static final int TEXT = 0xFF102030;
    private static final GlyphColors COLORS = new GlyphColors(TEXT);
    private static final Rasterizer SAMPLES = new ReferenceSupersamplingRasterizer(4);
    private static final Rasterizer MONOCHROME = new HintedMonochromeRasterizer(SAMPLES);
    private static final GlyphPositioning QUARTERS = new SubpixelPositioning(4, 1);

    /** Has the same keys as {@link #SAMPLES}, but must not be used. */
    private static final Rasterizer UNUSED = new Rasterizer() {
        @Override
        public CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY) {
            return fail();
        }

        @Override
        public Object cacheKey() {
            return SAMPLES.cacheKey();
        }
    };

    /** Everything that a draw passes on for one mask. The layer is null in one color. */
    private record Drawn(Object glyph, ColorLayer layer, int color, int x, int y, GlyphKey key) {}

    /** Masks and other data of a draw in the same order, including empty masks. */
    private static final class Output {

        private final List<Drawn> drawn = new ArrayList<>();
        private final List<CoverageMask> masks = new ArrayList<>();
        private final List<GlyphRequest> requests = new ArrayList<>();
        private GlyphKey latest;

        /** Remembers the key of a cached draw, and does not leave out empty masks. */
        private final GlyphCache<CoverageMask> cache = (key, rasterize) -> {
            latest = key;
            return rasterize.get();
        };

        void add(Object glyph, CachedMask<CoverageMask> mask) {
            drawn.add(new Drawn(glyph, null, 0, mask.x(), mask.y(), latest));
            masks.add(mask.entry());
        }

        void add(Object glyph, CachedLayer<CoverageMask> layer) {
            CachedMask<CoverageMask> mask = layer.mask();
            drawn.add(new Drawn(glyph, layer.layer(), layer.color(), mask.x(), mask.y(), latest));
            masks.add(mask.entry());
        }

        void add(Object glyph, DeferredMask mask) {
            drawn.add(new Drawn(glyph, null, 0, mask.x(), mask.y(), mask.key()));
            requests.add(mask.request());
        }

        void add(Object glyph, List<DeferredLayer> layers) {
            assertFalse(layers.isEmpty());
            for (DeferredLayer layer : layers) {
                DeferredMask mask = layer.mask();
                drawn.add(new Drawn(glyph, layer.layer(), layer.color(), mask.x(), mask.y(), mask.key()));
                requests.add(mask.request());
            }
        }
    }

    /**
     * Minimal renderer of an application. Finished masks come back through a queue, and only the thread that draws
     * uses its maps.
     */
    private static final class Renderer {

        private record Finished(GlyphKey key, Optional<CoverageMask> mask) {}

        private final Executor executor;
        private final Map<GlyphKey, Optional<CoverageMask>> ready = new HashMap<>(); // empty without any pixels
        private final Set<GlyphKey> pending = new HashSet<>();
        private final Queue<Finished> finished = new ConcurrentLinkedQueue<>();
        private final List<GlyphKey> requested = new ArrayList<>();

        Renderer(Executor executor) {
            this.executor = executor;
        }

        void collect() {
            for (Finished result = finished.poll(); result != null; result = finished.poll()) {
                assertTrue(pending.remove(result.key));
                assertNull(ready.put(result.key, result.mask));
            }
        }

        /** Draws the glyphs that are complete, and returns their indices in the text. */
        List<Integer> draw(TextLine line, double x, Rasterizer rasterizer, ColorImage image)
                throws FontFormatException {
            collect();
            List<Integer> drawn = new ArrayList<>();
            line.drawDeferred(x, 0, QUARTERS, rasterizer, COLORS, (glyph, layers) -> {
                boolean isReady = true;
                for (DeferredLayer layer : layers) {
                    isReady &= isReady(layer.mask());
                }
                if (isReady) {
                    layers.forEach(layer -> ready.get(layer.mask().key()).ifPresent(mask -> image.draw(new PlacedMask(
                            layer.mask().x() + mask.left(), layer.mask().y() + mask.top(), mask), layer.color())));
                    drawn.add(glyph.textIndex());
                }
            });
            return drawn;
        }

        private boolean isReady(DeferredMask mask) {
            if (ready.containsKey(mask.key())) {
                return true;
            }
            if (pending.add(mask.key())) {
                requested.add(mask.key());
                GlyphRequest request = mask.request();
                executor.execute(() -> finished.add(new Finished(
                        request.key(), Optional.of(request.rasterize()).filter(result -> !result.isEmpty()))));
            }
            return false;
        }
    }

    // Comparison with cached draws

    @Test
    void sameKeysPlacesAndMasksAsACachedDraw() throws Exception {
        HintCache hints = new HintCache(8, 1 << 20);
        FontFace variable = GlyphCacheTest.variable();
        FontFace cff = FontFaceTest.face(VariableTextTest.tables("abc"));
        LayoutSettings spaced = new LayoutSettings(
                Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS).withLetterSpacing(0.7);
        VariationSettings bold = VariationSettings.DEFAULT.with("wght", 800);
        Map<String, TextLine> lines = new LinkedHashMap<>();
        lines.put("fallback, kerning, marks and colors", DirectDrawTest.everything(21.3));
        lines.put("hinted", HintedLineTest.layOut(HintedLineTest.font(16), HintedLineTest.EVERYTHING).hinted(hints));
        lines.put("not hinted", HintedLineTest.layOut(HintedLineTest.font(16.5), HintedLineTest.EVERYTHING)
                .hinted(hints));
        lines.put("TrueType variation", TextLine.layOut(new ScaledFont(variable.instance(bold), 21), "bj b"));
        lines.put("CFF2 variation", TextLine.layOut(new ScaledFont(cff.instance(bold), 30), "abba"));
        lines.put("segments and spacing", TextLine.layOut(
                new ScaledFont(emoji(), 16), new SegmentedText(List.of("b", "j ", GRIN + "b")), spaced));
        lines.put("nothing", TextLine.layOut(new ScaledFont(variable, 16), ""));

        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            for (var entry : lines.entrySet()) {
                TextLine line = entry.getValue();
                for (Rasterizer rasterizer : List.of(SAMPLES, MONOCHROME)) {
                    for (GlyphPositioning positioning : List.of(UNRESTRICTED, QUARTERS)) {
                        PlacedTextLine placed = line.place(-9.3, 4.7, positioning);
                        // In one color
                        Output expected = new Output();
                        Output actual = new Output();
                        line.draw(-9.3, 4.7, positioning, rasterizer, expected.cache, expected::add);
                        line.drawDeferred(-9.3, 4.7, positioning, rasterizer, actual::add);
                        assertSameOutput(entry.getKey(), expected, actual, executor);
                        expected = new Output();
                        actual = new Output();
                        placed.draw(rasterizer, expected.cache, expected::add);
                        placed.drawDeferred(rasterizer, actual::add);
                        assertSameOutput(entry.getKey(), expected, actual, executor);

                        // With layers, which the second pass reads one at a time
                        for (int pass = 0; pass < 2; pass++) {
                            expected = new Output();
                            actual = new Output();
                            line.drawDeferred(-9.3, 4.7, positioning, rasterizer, COLORS, actual::add);
                            line.draw(-9.3, 4.7, positioning, rasterizer, COLORS, expected.cache, expected::add);
                            assertSameOutput(entry.getKey(), expected, actual, executor);
                            expected = new Output();
                            actual = new Output();
                            placed.draw(rasterizer, COLORS, expected.cache, expected::add);
                            placed.drawDeferred(rasterizer, COLORS, actual::add);
                            assertSameOutput(entry.getKey(), expected, actual, executor);
                        }
                    }
                }
            }
        }
    }

    private static void assertSameOutput(String name, Output expected, Output actual, ExecutorService executor)
            throws Exception {
        assertEquals(expected.drawn, actual.drawn, name);
        List<Future<CoverageMask>> masks = new ArrayList<>();
        for (GlyphRequest request : actual.requests) {
            masks.add(executor.submit(request::rasterize));
        }
        for (int i = 0; i < masks.size(); i++) {
            assertEquals(expected.drawn.get(i).key, actual.requests.get(i).key(), name);
            assertMask(expected.masks.get(i), masks.get(i).get());
        }
    }

    private static void assertMask(CoverageMask expected, CoverageMask actual) {
        assertEquals(List.of(expected.left(), expected.top(), expected.width(), expected.height()),
                List.of(actual.left(), actual.top(), actual.width(), actual.height()));
        assertArrayEquals(expected.coverage(), actual.coverage());
    }

    /** Finished masks have the keys that a cached draw asks for, so both can share a cache. */
    @Test
    void finishedMasksFillACache() throws FontFormatException {
        TextLine line = TextLine.layOut(new ScaledFont(emoji(), 16), "b j" + GRIN);
        CoverageMaskCache cache = new CoverageMaskCache(1 << 20);
        line.drawDeferred(0.3, 0, QUARTERS, SAMPLES, COLORS, (_, layers) -> {
            for (DeferredLayer layer : layers) {
                CoverageMask mask = layer.mask().request().rasterize();
                assertTrue(cache.store(layer.mask().key(), mask));
                assertSame(mask, cache.lookup(layer.mask().key()).orElseThrow());
            }
        });
        ColorImage expected = canvas();
        line.place(0.3, 0, QUARTERS).draw(SAMPLES, COLORS, (_, layer) -> expected.draw(layer));
        ColorImage actual = canvas();
        line.place(0.3, 0, QUARTERS).draw(UNUSED, COLORS, cache, (glyph, layer) -> actual.draw(
                glyph.position().place(layer.mask().entry()), layer.color()));
        assertArrayEquals(expected.pixels(), actual.pixels());
    }

    // Drawing while masks are missing

    @Test
    void skipsGlyphsUntilTheyAreComplete() throws FontFormatException {
        TextLine line = TextLine.layOut(new ScaledFont(emoji(), 16), "b " + GRIN + "bj");
        Queue<Runnable> tasks = new ArrayDeque<>();
        Renderer renderer = new Renderer(tasks::add);

        for (int frame = 0; frame < 3; frame++) {
            assertEquals(List.of(), renderer.draw(line, 0, SAMPLES, canvas()));
            // The box is also a layer of the emoji and occurs twice, and the empty layer is also the space.
            assertEquals(List.of(BOX, EMPTY, WIDE, HOOK),
                    renderer.requested.stream().map(GlyphKey::glyphId).toList());
        }
        assertEquals(4, tasks.size());

        // The second box is at its final place, although the glyphs before it are missing.
        tasks.remove().run();
        ColorImage boxes = canvas();
        assertEquals(List.of(0, 4), renderer.draw(line, 0, UNUSED, boxes));
        assertArrayEquals(expected(line, 0, 4).pixels(), boxes.pixels());

        // The space is ready without anything to draw, unlike the ones that are pending.
        tasks.remove().run();
        assertEquals(List.of(0, 1, 4), renderer.draw(line, 0, UNUSED, canvas()));
        assertEquals(Optional.empty(), renderer.ready.get(renderer.requested.get(1)));

        // Only the topmost layer of the emoji is missing, so nothing of it is drawn.
        tasks.remove().run();
        ColorImage partial = canvas();
        assertEquals(List.of(0, 1, 4), renderer.draw(line, 0, UNUSED, partial));
        assertArrayEquals(boxes.pixels(), partial.pixels());

        tasks.remove().run();
        ColorImage complete = canvas();
        assertEquals(List.of(0, 1, 2, 4, 5), renderer.draw(line, 0, UNUSED, complete));
        assertArrayEquals(expected(line, 0, 1, 2, 4, 5).pixels(), complete.pixels());

        // Other whole pixels and lines need nothing new.
        TextLine other = TextLine.layOut(line.font(), "jb" + GRIN);
        assertEquals(List.of(0, 1, 2), renderer.draw(other, -7, UNUSED, canvas()));
        assertEquals(4, renderer.requested.size());
        // Another fraction does. This is why moving text can disappear for a moment.
        assertEquals(List.of(), renderer.draw(line, 0.25, SAMPLES, canvas()));
        assertEquals(8, renderer.requested.size());
        assertTrue(renderer.ready.keySet().stream().noneMatch(renderer.pending::contains));
    }

    /** Draws the glyphs at some indices of the text without a cache. */
    private static ColorImage expected(TextLine line, Integer... textIndices) throws FontFormatException {
        ColorImage image = canvas();
        line.place(0, 0, QUARTERS).draw(SAMPLES, COLORS, (glyph, layer) -> {
            if (List.of(textIndices).contains(glyph.glyph().textIndex())) {
                image.draw(layer);
            }
        });
        return image;
    }

    /** Tasks end in any order, while the same line and others are drawn again and again. */
    @Test
    void endsWithTheSameImageOnSeveralThreads() throws Exception {
        TextLine line = DirectDrawTest.everything(21.3);
        ColorImage expected = canvas();
        line.place(0.3, 0, QUARTERS).draw(SAMPLES, COLORS, (_, layer) -> expected.draw(layer));
        for (int round = 0; round < 20; round++) {
            Renderer renderer;
            try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
                renderer = new Renderer(executor);
                for (int frame = 0; frame < 5; frame++) {
                    renderer.draw(line, 0.3, SAMPLES, canvas());
                    renderer.draw(line, 0.3 + frame, SAMPLES, canvas());
                }
            } // waits for all tasks
            ColorImage actual = canvas();
            assertEquals(line.glyphs().size(), renderer.draw(line, 0.3, UNUSED, actual).size());
            assertArrayEquals(expected.pixels(), actual.pixels());
            assertEquals(Set.of(), renderer.pending);
            assertEquals(renderer.requested.size(), new HashSet<>(renderer.requested).size());
        }
    }

    // Requests on other threads

    @Test
    void severalThreadsCanShareRequests() throws Exception {
        List<GlyphRequest> requests = new ArrayList<>();
        for (TextLine line : List.of(DirectDrawTest.everything(40), hinted())) {
            for (Rasterizer rasterizer : List.of(SAMPLES, MONOCHROME)) {
                line.drawDeferred(0.3, 0, UNRESTRICTED, rasterizer, COLORS,
                        (_, layers) -> layers.forEach(layer -> requests.add(layer.mask().request())));
            }
        }
        List<CoverageMask> expected = requests.stream().map(GlyphRequest::rasterize).toList();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(threads);
        List<Future<?>> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                results.add(executor.submit(() -> {
                    start.countDown();
                    start.await();
                    for (int round = 0; round < 20; round++) {
                        for (int index = 0; index < requests.size(); index++) {
                            assertMask(expected.get(index), requests.get(index).rasterize());
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> result : results) {
                result.get();
            }
        }
        assertNotSame(requests.getFirst().rasterize().coverage(), requests.getFirst().rasterize().coverage());
    }

    /** The data of the font is overwritten after the requests were created, as if it was no longer there. */
    @Test
    void onlyRequestsReadTheFontAndOnlyRightAway() throws FontFormatException {
        byte[] file = FontFaceTest.collection(emojiTables());
        FontFace face = new FontFile(new FontReader(file)).face(0);
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), "b" + GRIN);
        List<GlyphRequest> requests = new ArrayList<>();
        List<CoverageMask> expected = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) { // The first one also checks the layers.
            line.drawDeferred(0.3, 0, QUARTERS, SAMPLES, COLORS,
                    (_, layers) -> layers.forEach(layer -> requests.add(layer.mask().request())));
            line.draw(0.3, 0, QUARTERS, SAMPLES, COLORS, (_, rasterize) -> {
                expected.add(rasterize.get());
                return null;
            }, (_, _) -> fail());
        }
        Arrays.fill(file, (byte) -1);
        for (int i = 0; i < requests.size(); i++) {
            assertMask(expected.get(i), requests.get(i).rasterize());
        }

        // Without any requests, a draw does not read the font either. Its layers have already been checked.
        List<DeferredLayer> layers = new ArrayList<>();
        line.drawDeferred(0.3, 0, QUARTERS, UNUSED, COLORS, (_, glyph) -> layers.addAll(glyph));
        assertEquals(requests.subList(0, layers.size()).stream().map(GlyphRequest::key).toList(),
                layers.stream().map(layer -> layer.mask().key()).toList());
        assertDoesNotThrow(layers.getFirst().mask()::request); // The line has the outline of the letter itself.
        assertThrows(IllegalStateException.class, layers.get(1).mask()::request);
    }

    /** Otherwise, a pending request would keep the font in memory, or share something that changes. */
    @Test
    void requestsOnlyReferToImmutableData() throws Exception {
        FontFace cff = FontFaceTest.face(VariableTextTest.tables("abc"));
        VariationSettings bold = VariationSettings.DEFAULT.with("wght", 800);
        Set<Class<?>> outlines = new HashSet<>();
        for (TextLine line : List.of(DirectDrawTest.everything(16), hinted(),
                TextLine.layOut(new ScaledFont(GlyphCacheTest.variable().instance(bold), 16), "bj"),
                TextLine.layOut(new ScaledFont(cff.instance(bold), 30), "ab"))) {
            List<GlyphRequest> requests = new ArrayList<>();
            for (int pass = 0; pass < 2; pass++) {
                line.drawDeferred(0.3, 0, QUARTERS, MONOCHROME, COLORS,
                        (_, layers) -> layers.forEach(layer -> requests.add(layer.mask().request())));
            }
            for (GlyphRequest request : requests) {
                outlines.add(request.outline().getClass());
                checkImmutable(request, Collections.newSetFromMap(new IdentityHashMap<>()));
            }
        }
        assertEquals(Set.of(GlyphOutline.class, CffGlyphOutline.class, HintedGlyph.class), outlines);
    }

    private static final Set<Class<?>> IMMUTABLE = Set.of(
            GlyphRequest.class, GlyphKey.class, FontFace.Key.class, NormalizedCoordinates.class,
            ReferenceSupersamplingRasterizer.class, HintedMonochromeRasterizer.class, Rasterizer.HintedKey.class,
            GlyphOutline.class, GvarMetrics.InstanceKey.class, GvarMetrics.Deltas.class,
            CffGlyphOutline.class, CharStringOutline.class, CffMatrix.class, HintedGlyph.class);

    /** Follows all references. Everything has to be known, and only the elements of arrays are not final. */
    private static void checkImmutable(Object object, Set<Object> seen) throws IllegalAccessException {
        if (object == null || object instanceof Enum<?> || !seen.add(object)) {
            return;
        }
        Class<?> type = object.getClass();
        if (type.isArray()) {
            for (int i = 0; !type.getComponentType().isPrimitive() && i < Array.getLength(object); i++) {
                checkImmutable(Array.get(object, i), seen);
            }
            return;
        }
        assertTrue(IMMUTABLE.contains(type), type.getName());
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                assertTrue(Modifier.isFinal(field.getModifiers()), field.toString());
                if (!field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    checkImmutable(field.get(object), seen);
                }
            }
        }
    }

    // Problems

    /** A cached draw passes on the layers below the malformed one, but here, nothing of the glyph is visible. */
    @Test
    void malformedGlyphsAreNeverPassedOnInParts() throws FontFormatException {
        FontFace face = GlyphCacheTest.colored(new int[][] { { EMOJI, 0, 3 } },
                new int[][] { { WIDE, 0 }, { MALFORMED, 0 }, { BOX, 0 } });
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), "b" + GRIN + "b");
        String message = assertThrows(FontFormatException.class,
                () -> line.place(0, 0, UNRESTRICTED).draw(SAMPLES, COLORS, (_, _) -> {})).getMessage();
        for (int pass = 0; pass < 2; pass++) {
            List<Integer> drawn = new ArrayList<>();
            assertEquals(message, assertThrows(FontFormatException.class, () -> line.drawDeferred(
                    0, 0, UNRESTRICTED, UNUSED, COLORS, (glyph, _) -> drawn.add(glyph.glyphId()))).getMessage());
            assertEquals(List.of(BOX), drawn);
        }
        List<Integer> drawn = new ArrayList<>();
        line.drawDeferred(0, 0, UNRESTRICTED, UNUSED, (glyph, _) -> drawn.add(glyph.glyphId())); // without colors
        assertEquals(List.of(BOX, EMOJI, BOX), drawn);
    }

    @Test
    void checksPositionsAndPalettes() throws FontFormatException {
        TextLine line = TextLine.layOut(new ScaledFont(emoji(), 16), GRIN);
        double tooFar = Math.nextUp((double) Rasterizer.MAX_DISTANCE);
        assertThrows(IllegalArgumentException.class,
                () -> line.drawDeferred(tooFar, 0, UNRESTRICTED, UNUSED, (_, _) -> fail()));
        assertThrows(IllegalArgumentException.class,
                () -> line.drawDeferred(0, tooFar, UNRESTRICTED, UNUSED, COLORS, (_, _) -> fail()));
        assertThrows(IllegalArgumentException.class, () -> line.drawDeferred(
                0, 0, UNRESTRICTED, UNUSED, new GlyphColors(TEXT, _ -> 2), (_, _) -> fail()));
    }

    /** The draw cannot find this out, so the application has to handle it. */
    @Test
    void rejectedGlyphsFailWhenTheyAreRasterized() throws FontFormatException {
        // At one sample per pixel, the box fits, but the emoji is too large.
        ScaledFont font = new ScaledFont(FontFaceTest.face(TextLineTest.tables()), 16 * 850);
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(1);
        List<GlyphRequest> requests = new ArrayList<>();
        TextLine.layOut(font, GRIN + "b").drawDeferred(
                0, 0, UNRESTRICTED, rasterizer, (_, mask) -> requests.add(mask.request()));
        for (int pass = 0; pass < 2; pass++) {
            assertThrows(IllegalArgumentException.class, requests.getFirst()::rasterize);
        }
        assertFalse(requests.getLast().rasterize().isEmpty());
    }

    // Helpers

    private static TextLine hinted() throws FontFormatException {
        TextLine line = HintedLineTest.layOut(HintedLineTest.font(16), HintedLineTest.EVERYTHING);
        return line.hinted(new HintCache(8, 1 << 20));
    }

    private static ColorImage canvas() {
        return new ColorImage(-64, -64, 256, 128);
    }

    private static FontFace emoji() throws FontFormatException {
        return FontFaceTest.face(emojiTables());
    }

    /** The emoji has a red layer, an empty one, a translucent one, and one in the color of the text. */
    private static Map<String, byte[]> emojiTables() {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { EMOJI, 0, 4 } },
                new int[][] { { WIDE, 0 }, { EMPTY, 0 }, { BOX, 1 }, { HOOK, FOREGROUND } }));
        tables.put("CPAL", CpalTableTest.table(0, 2, new int[] { 0 }, RED, HALF_WHITE));
        return tables;
    }
}
