package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renders with masks from earlier ones. "p" is a square, and "s" has an empty outline of its own and two layers, which
 * are both squares of the font. All advances are 6 pixels.
 */
class RenderCacheTest {

    private static final int SPACE = 1;
    private static final int PLAIN = 2;
    private static final int TEXT = 0xFF102030;
    private static final RenderSettings COLOR = settings(10, 4, 0, new Coloring(true, TEXT, 0, 0));
    private static final RenderSettings MONOCHROME = settings(10, 4, 0, new Coloring(false, TEXT, 0, 0));

    /** Counts how often a mask has to be rendered. */
    private static final class CountingCache implements GlyphCache<CoverageMask> {

        private final CoverageMaskCache masks = new CoverageMaskCache(RenderCache.MAX_BYTES);
        private int misses;

        @Override
        public CoverageMask getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize) {
            return masks.getOrCreate(key, () -> {
                misses++;
                return rasterize.get();
            });
        }
    }

    private final CountingCache cache = new CountingCache();
    private final OutlineCache outlines = new OutlineCache(RenderCache.MAX_OUTLINE_BYTES);
    private final LayoutPlanCache plans = new LayoutPlanCache(RenderCache.MAX_PLANS);

    private static ViewerFont font() throws FontFormatException {
        TestFont font = new TestFont().map('p', 'p', PLAIN, 's', 's', SPACE).colors(
                new int[][] { { SPACE, 0, 2 } }, new int[][] { { 0, 0 }, { PLAIN, 1 } },
                0xFFFF0000, 0x800000FF, 0xFF00FF00, 0xFFFFFFFF);
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) 600));
        return font.open();
    }

    private static RenderSettings settings(int pixelsPerEm, int samples, double originX, Coloring coloring) {
        return new RenderSettings(pixelsPerEm, samples, 4, 1, originX, 0, Kerning.NONE, coloring);
    }

    @Test
    void rendersAreTheSame() throws FontFormatException {
        ViewerFont font = font();
        for (int pass = 0; pass < 2; pass++) {
            for (Coloring coloring : List.of(COLOR.coloring(), MONOCHROME.coloring(),
                    new Coloring(true, 0x40FF0000, 1, 0))) {
                for (int size : new int[] { 10, 13 }) {
                    for (int samples : new int[] { 1, 5 }) {
                        for (double x : new double[] { 0, 0.3, 7.25 }) {
                            RenderSettings settings = settings(size, samples, x, coloring);
                            assertUnaffected(font, "pssp s", settings);
                            for (int glyphId : new int[] { 0, SPACE, PLAIN }) {
                                assertUnaffected(font, glyphId, settings);
                            }
                        }
                    }
                }
            }
            // Both squares and the empty outline, at two sizes and with two different numbers of samples. The larger
            // size uses all four quarters of a pixel, and the smaller one only 0 and 0.25. Colors do not matter.
            assertEquals(3 * 2 * (4 + 2), cache.misses);
        }
    }

    private void assertUnaffected(ViewerFont font, String text, RenderSettings settings) throws FontFormatException {
        TextRender expected = font.renderText(text, settings);
        TextRender actual = TextRender.create(FontDesign.ofDefault(font), Optional.empty(), text, settings, cache, outlines,
                plans);
        assertEquals(expected.ink(), actual.ink());
        assertEquals(expected.problem(), actual.problem());
        assertMask(expected.placed(), actual.placed());
        assertImage(expected.image(), actual.image());
    }

    private void assertUnaffected(ViewerFont font, int glyphId, RenderSettings settings) throws FontFormatException {
        GlyphSelection selection = font.selectGlyph(glyphId);
        GlyphRender expected = font.render(selection, settings);
        GlyphRender actual = font.render(selection, List.of(), settings, cache, outlines);
        assertEquals(expected.problem(), actual.problem());
        assertMask(expected.placed(), actual.placed());
        assertImage(expected.image(), actual.image());
    }

    private static void assertMask(PlacedMask expected, PlacedMask actual) {
        assertEquals(List.of(expected.left(), expected.top(), expected.mask().width(), expected.mask().height()),
                List.of(actual.left(), actual.top(), actual.mask().width(), actual.mask().height()));
        assertArrayEquals(expected.mask().coverage(), actual.mask().coverage());
    }

    private static void assertImage(Optional<ColorImage> expected, Optional<ColorImage> actual) {
        assertEquals(expected.isPresent(), actual.isPresent());
        if (expected.isPresent()) {
            assertEquals(List.of(expected.get().left(), expected.get().top(), expected.get().width()),
                    List.of(actual.get().left(), actual.get().top(), actual.get().width()));
            assertArrayEquals(expected.get().pixels(), actual.get().pixels());
        }
    }

    @Test
    void glyphsAndLinesShareTheirMasks() throws FontFormatException {
        ViewerFont font = font();
        TextRender.create(FontDesign.ofDefault(font), Optional.empty(), "ppp", COLOR, cache, outlines, plans);
        assertEquals(1, cache.misses); // Whole advances keep the fraction.
        font.render(font.selectCodePoint('p'), List.of(), COLOR, cache, outlines);
        font.render(font.selectCodePoint('p'), List.of(), MONOCHROME, cache, outlines);
        assertEquals(1, cache.misses);
        font.render(font.selectCodePoint('s'), List.of(), COLOR, cache, outlines); // One layer is the same square.
        assertEquals(2, cache.misses);
        font.render(font.selectCodePoint('p'), List.of(), settings(11, 4, 0, COLOR.coloring()), cache, outlines);
        assertEquals(3, cache.misses);
    }

    @Test
    void axesHaveTheirOwnMasks() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        GlyphSelection glyph = font.selectCodePoint('a');
        List<Double> regular = font.axes().defaults();
        List<Double> bold = new ArrayList<>(regular);
        bold.set(0, 900.0);
        for (int pass = 0; pass < 2; pass++) {
            for (List<Double> values : List.of(regular, bold)) {
                GlyphRender expected = font.render(glyph, values, MONOCHROME);
                GlyphRender actual = font.render(glyph, values, MONOCHROME, cache, outlines);
                assertMask(expected.placed(), actual.placed());
                assertEquals(expected.bounds(), actual.bounds());
                assertEquals(expected.glyph().metrics(), actual.glyph().metrics());
                TextRender line = TextRender.create(
                        new FontDesign(font, values), Optional.empty(), "a", MONOCHROME, cache, outlines, plans);
                assertMask(TextRender.create(new FontDesign(font, values), Optional.empty(), "a", MONOCHROME).placed(),
                        line.placed());
                // Every render has a new instance, which still knows the metrics of the shared outline.
                TextLine.LineGlyph shared = line.glyphs().getFirst().glyph();
                assertEquals(expected.glyph().metrics(), shared.font().instance().metrics(shared.outline()));
            }
        }
        assertEquals(2, cache.misses);
        assertEquals(2, outlines.size());
    }

    /** The limits do not depend on what was rendered before. */
    @Test
    void limitsApplyToCachedGlyphsAsWell() throws FontFormatException {
        ViewerFont font = font();
        RenderSettings large = settings(400, 16, 0, MONOCHROME.coloring());
        for (int pass = 0; pass < 2; pass++) {
            assertEquals(Optional.empty(), TextRender.create(
                    FontDesign.ofDefault(font), Optional.empty(), "p", large, cache, outlines, plans).problem());
            TextRender rejected = TextRender.create(
                    FontDesign.ofDefault(font), Optional.empty(), "p".repeat(60), large, cache, outlines, plans);
            assertTrue(rejected.problem().isPresent());
            assertTrue(rejected.placed().mask().isEmpty());
        }
        assertEquals(1, cache.misses);
    }

    @Test
    void onlyOpenFontsKeepTheirMasks() throws FontFormatException {
        RenderCache renders = new RenderCache();
        ViewerFont first = font();
        ViewerFont second = font();
        ViewerFont third = font();
        Set<FontFace.Key> both = Set.of(first.face().key(), second.face().key());
        assertSame(renders, renders.forFonts(both));
        CoverageMaskCache masks = renders.masks();
        OutlineCache glyphs = renders.outlines();
        first.render(first.selectGlyph(PLAIN), List.of(), COLOR, masks, glyphs);
        second.render(second.selectGlyph(PLAIN), List.of(), COLOR, masks, glyphs);
        assertEquals(List.of(2, 2), List.of(masks.size(), glyphs.size()));
        // Another size does not displace anything, and neither does the same set of fonts.
        renders.forFonts(Set.of(second.face().key(), first.face().key()));
        first.render(first.selectGlyph(PLAIN), List.of(), settings(20, 4, 0, COLOR.coloring()), masks, glyphs);
        assertEquals(List.of(3, 2), List.of(masks.size(), glyphs.size()));
        renders.forFonts(Set.of(second.face().key(), third.face().key()));
        assertEquals(List.of(1, 1), List.of(masks.size(), glyphs.size()));
        renders.forFonts(Set.of());
        assertEquals(List.of(0, 0), List.of(masks.size(), glyphs.size()));
        assertEquals(0, masks.bytes());
        assertEquals(0, glyphs.bytes());
    }

    /** The fonts lose their kerning after the first render, so only the cache can still have it. */
    @Test
    void linesReuseTheLookupsOfEarlierOnes() throws FontFormatException {
        TestFont primary = new TestFont().map('p', 'p', PLAIN).gpos(PLAIN, PLAIN, 0, 0, -100);
        TestFont other = new TestFont().map('x', 'x', PLAIN).gpos(PLAIN, PLAIN, 0, 0, 50);
        byte[] data = primary.bytes();
        byte[] otherData = other.bytes();
        ViewerFont font = new ViewerFile(Path.of("primary.ttf"), data).firstReadableFace();
        ViewerFont fallback = new ViewerFile(Path.of("fallback.ttf"), otherData).firstReadableFace();
        RenderCache renders = new RenderCache().forFonts(Set.of(font.face().key(), fallback.face().key()));
        for (int size : new int[] { 10, 20 }) {
            for (String text : List.of("ppxx", "xxxpp", "pp")) {
                RenderSettings settings = new RenderSettings(size, 4, 4, 1, 0, 0, Kerning.GPOS, COLOR.coloring());
                TextRender render = TextRender.create(FontDesign.ofDefault(font),
                        Optional.of(FontDesign.ofDefault(fallback)), text, settings, renders.masks(),
                        renders.outlines(), renders.plans());
                int expected = switch (text) {
                    case "ppxx" -> -50;
                    case "xxxpp" -> 0;
                    default -> -100;
                };
                assertEquals(expected * size / 1000.0, render.kerning(), 1e-9);
                assertEquals(text.equals("pp") ? 1 : text.length() - 2, render.pairs().size());
                removeFeatures(data, primary);
                removeFeatures(otherData, other);
            }
        }
        assertEquals(0, font.renderText("pp", new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.GPOS, COLOR.coloring()))
                .kerning());
        assertEquals(2, renders.plans().size());
    }

    /** Clears the only language system in {@code GPOS} of an open font. */
    private static void removeFeatures(byte[] data, TestFont font) {
        ByteBuffer file = ByteBuffer.wrap(data);
        int record = 12 + 16 * List.copyOf(font.tables.keySet()).indexOf("GPOS");
        int table = file.getInt(record + 8);
        Arrays.fill(data, table + 18, table + file.getShort(table + 6), (byte) 0);
    }

    @Test
    void onlyOpenFontsKeepTheirLookups() throws FontFormatException {
        RenderCache renders = new RenderCache();
        ViewerFont primary = font();
        ViewerFont fallback = new TestFont().map('x', 'x', PLAIN).open();
        renders.forFonts(Set.of(primary.face().key(), fallback.face().key()));
        for (String text : List.of("p", "s", "px")) { // The fallback font is not read until a character needs it.
            TextRender.create(FontDesign.ofDefault(primary), Optional.of(FontDesign.ofDefault(fallback)), text, COLOR,
                    renders.masks(), renders.outlines(), renders.plans());
            assertEquals(text.length(), renders.plans().size());
        }
        LayoutSettings settings = new LayoutSettings(COLOR.kerning(), COLOR.substitutions(), COLOR.marks());
        LayoutPlan plan = renders.plans().plan(primary.face(), settings);
        assertEquals(2, renders.plans().size()); // the one that the renders have used
        renders.forFonts(Set.of(primary.face().key()));
        assertEquals(1, renders.plans().size());
        assertSame(plan, renders.plans().plan(primary.face(), settings));
        renders.forFonts(Set.of());
        assertEquals(0, renders.plans().size());
    }

    /** As in the window, where the fonts can change while a render waits. Only the worker touches the cache. */
    @Test
    void rendersInTheBackgroundUseTheirOwnFonts() throws FontFormatException {
        RenderCache renders = new RenderCache();
        Queue<Runnable> worker = new ArrayDeque<>();
        LatestTask tasks = new LatestTask(worker::add, Runnable::run);
        List<ViewerFont> fonts = List.of(font(), font());
        List<Integer> sizes = new ArrayList<>();
        for (ViewerFont font : fonts) {
            Set<FontFace.Key> open = Set.of(font.face().key());
            tasks.submit(() -> {
                RenderCache cache = renders.forFonts(open);
                TextRender.create(FontDesign.ofDefault(font), Optional.empty(), "ps", COLOR, cache.masks(),
                        cache.outlines(), cache.plans());
                assertEquals(2, cache.outlines().size());
                assertEquals(1, cache.plans().size());
                return cache.masks().size();
            }, sizes::add, e -> fail(e));
            assertEquals(sizes.size(), fonts.indexOf(font)); // nothing before the worker runs
            worker.remove().run();
        }
        assertEquals(List.of(2, 2), sizes);
    }
}
