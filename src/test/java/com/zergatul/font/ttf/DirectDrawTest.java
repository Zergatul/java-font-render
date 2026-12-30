package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.attachments;
import static com.zergatul.font.ttf.Rasterizer.MAX_DISTANCE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Drawing a {@link TextLine} directly, compared to placing it first. The fonts have the glyphs of {@link TextLineTest}
 * at 16 units per em, with kerning, marks and colors.
 */
class DirectDrawTest {

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int EMPTY = 3; // " ", advance 4
    private static final int ACCENT = 4; // U+0301
    private static final int WIDE = 6; // "f", advance 4
    private static final int DOT = 7; // ".", a mark without any pixels here
    private static final int MALFORMED = 8;
    private static final int EMOJI = 9; // advance 12
    private static final String GRIN = "\uD83D\uDE00";

    /** Kerning, marks, spaces and colors, with "h", "i" and U+0302 from the fallback font. */
    private static final String EVERYTHING =
            "bf\u0301 .jhi\u0302" + GRIN + "b\u0301f" + GRIN + "\uFE0E" + "hi";

    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int HALF_WHITE = 0x80FFFFFF;
    private static final int TEXT = 0xFF102030;
    private static final GlyphColors COLORS = new GlyphColors(TEXT);

    /** Stands for a texture region. The number tells when it was created, and the hash what was uploaded. */
    private record Handle(int number, int left, int top, int width, int height, int hash) {}

    private record Drawn<T>(LineGlyph glyph, T entry) {}

    /** Takes part in a draw in every role except for the target, and remembers what it is asked for. */
    private static final class Recorder implements GlyphPositioning, Rasterizer, GlyphCache<Handle> {

        private final GlyphPositioning positioning;
        private final Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(4);
        private final Map<GlyphKey, Optional<Handle>> handles = new HashMap<>(); // empty without any pixels
        private final List<List<Double>> origins = new ArrayList<>();
        private final List<GlyphKey> keys = new ArrayList<>();
        private int rasterized;

        Recorder(GlyphPositioning positioning) {
            this.positioning = positioning;
        }

        @Override
        public GlyphPosition resolve(double x, double baselineY) {
            origins.add(List.of(x, baselineY));
            return positioning.resolve(x, baselineY);
        }

        @Override
        public CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY) {
            rasterized++;
            return rasterizer.rasterize(outline, scale, fractionX, fractionY);
        }

        @Override
        public Object cacheKey() {
            return rasterizer.cacheKey();
        }

        @Override
        public Handle getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize) {
            keys.add(key);
            Optional<Handle> handle = handles.get(key);
            if (handle == null) {
                CoverageMask mask = rasterize.get();
                handle = mask.isEmpty() ? Optional.empty() : Optional.of(new Handle(handles.size(),
                        mask.left(), mask.top(), mask.width(), mask.height(), Arrays.hashCode(mask.coverage())));
                handles.put(key, handle);
            }
            return handle.orElse(null);
        }

        List<Drawn<CachedMask<Handle>>> draw(TextLine line, double x, double y) {
            List<Drawn<CachedMask<Handle>>> drawn = new ArrayList<>();
            line.draw(x, y, this, this, this, (glyph, mask) -> drawn.add(new Drawn<>(glyph, mask)));
            return drawn;
        }

        List<Drawn<CachedMask<Handle>>> placeAndDraw(TextLine line, double x, double y) {
            List<Drawn<CachedMask<Handle>>> drawn = new ArrayList<>();
            line.place(x, y, this).draw(this, this, (glyph, mask) -> drawn.add(new Drawn<>(glyph.glyph(), mask)));
            return drawn;
        }

        List<Drawn<CachedLayer<Handle>>> draw(TextLine line, double x, double y, GlyphColors colors)
                throws FontFormatException {
            List<Drawn<CachedLayer<Handle>>> drawn = new ArrayList<>();
            line.draw(x, y, this, this, colors, this, (glyph, layer) -> drawn.add(new Drawn<>(glyph, layer)));
            return drawn;
        }

        List<Drawn<CachedLayer<Handle>>> placeAndDraw(TextLine line, double x, double y, GlyphColors colors)
                throws FontFormatException {
            List<Drawn<CachedLayer<Handle>>> drawn = new ArrayList<>();
            line.place(x, y, this).draw(this, colors, this,
                    (glyph, layer) -> drawn.add(new Drawn<>(glyph.glyph(), layer)));
            return drawn;
        }

        /** Compares all requests. Positions have to be exactly the same, including the signs of zeros. */
        void assertSameRequests(Recorder other) {
            assertEquals(origins, other.origins);
            assertEquals(keys, other.keys);
            assertEquals(rasterized, other.rasterized);
        }
    }

    // Comparison with placed lines

    @Test
    void drawsTheSameAsAPlacedLine() throws FontFormatException {
        for (double pixelsPerEm : new double[] { 7, 16, 21.3 }) {
            TextLine line = everything(pixelsPerEm);
            assertEquals(4, line.runs().size());
            for (GlyphPositioning positioning : List.of(
                    UNRESTRICTED, new SubpixelPositioning(1, 1), new SubpixelPositioning(4, 1),
                    new SubpixelPositioning(3, 8))) {
                Recorder expected = new Recorder(positioning);
                Recorder actual = new Recorder(positioning);
                for (double[] start : new double[][] {
                        { 0, 0 }, { -0.0, -0.0 }, { -9.3, 4.7 }, { 0.125, -0.5 }, { 1e6 + 0.1, -1e6 - 0.1 },
                        { -9.3, 4.7 } }) {
                    List<Drawn<CachedMask<Handle>>> drawn = expected.placeAndDraw(line, start[0], start[1]);
                    assertFalse(drawn.isEmpty());
                    assertEquals(drawn, actual.draw(line, start[0], start[1]));
                    expected.assertSameRequests(actual);
                }
                assertEquals(6 * line.glyphs().size(), actual.origins.size());
            }
        }
    }

    @Test
    void drawsTheSameLayersAsAPlacedLine() throws FontFormatException {
        ScaledFont font = new ScaledFont(face(), 16);
        FontFallback fallback = fallback();
        for (GlyphPositioning positioning : List.of(UNRESTRICTED, new SubpixelPositioning(4, 1))) {
            Recorder expected = new Recorder(positioning);
            Recorder actual = new Recorder(positioning);
            for (int palette = 0; palette < 2; palette++) {
                int index = palette;
                GlyphColors colors = new GlyphColors(TEXT + palette, _ -> index);
                // Lines that have not been drawn before check their layers.
                TextLine placed = layOut(font, fallback, EVERYTHING);
                TextLine direct = layOut(font, fallback, EVERYTHING);
                for (double x : new double[] { -9.3, 200.6, -9.3 }) {
                    List<Drawn<CachedLayer<Handle>>> drawn = expected.placeAndDraw(placed, x, 4.7, colors);
                    assertEquals(drawn.stream().map(Drawn::entry).toList(),
                            actual.draw(direct, x, 4.7, colors).stream().map(Drawn::entry).toList());
                    assertEquals(drawn, actual.draw(placed, x, 4.7, colors)); // also the same glyphs
                    assertEquals(drawn, expected.placeAndDraw(placed, x, 4.7, colors));
                    expected.assertSameRequests(actual);
                }
            }
        }
    }

    /** The mask's offsets still apply when its origin moves to a different pixel. */
    @Test
    void drawsCachedMasksAtTheirCanvasCoordinates() throws FontFormatException {
        TextLine line = everything(16);
        CoverageMaskCache cache = new CoverageMaskCache(1 << 20);
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(4);
        GlyphPositioning positioning = new SubpixelPositioning(4, 1);
        for (double x : new double[] { -8.25, 5.75, 5.875 }) {
            ColorImage expected = new ColorImage(-32, -32, 160, 64);
            line.place(x, 3.5, positioning).draw(rasterizer, COLORS, (_, layer) -> expected.draw(layer));
            ColorImage actual = new ColorImage(-32, -32, 160, 64);
            line.draw(x, 3.5, positioning, rasterizer, COLORS, cache, (_, layer) -> {
                CachedMask<CoverageMask> cached = layer.mask();
                CoverageMask mask = cached.entry();
                actual.draw(new PlacedMask(cached.x() + mask.left(), cached.y() + mask.top(), mask), layer.color());
            });
            assertArrayEquals(expected.pixels(), actual.pixels());
        }
    }

    // Results that do not depend on the other way of drawing

    @Test
    void appliesKerningAndMarks() throws FontFormatException {
        TextLine line = layOut(new ScaledFont(face(), 16), FontFallback.NONE, "b\u0301.f\u0301 j");
        Recorder recorder = new Recorder(UNRESTRICTED);
        List<Drawn<CachedMask<Handle>>> drawn = recorder.draw(line, 2, 20);
        // The kerning moves the wide box by -2. Marks do not move the pen.
        assertEquals(List.of(List.of(2.0, 20.0), List.of(7.0, 21.0), List.of(5.0, 22.0), List.of(6.0, 20.0),
                List.of(13.0, 19.0), List.of(10.0, 20.0), List.of(14.0, 20.0)), recorder.origins);
        assertEquals(List.of(BOX, ACCENT, DOT, WIDE, ACCENT, EMPTY, HOOK),
                recorder.keys.stream().map(GlyphKey::glyphId).toList());
        // Neither the dot nor the space has any pixels, but the cache remembers both.
        assertEquals(List.of(line.glyphs().get(0), line.glyphs().get(1), line.glyphs().get(3), line.glyphs().get(4),
                line.glyphs().get(6)), drawn.stream().map(Drawn::glyph).toList());
        assertEquals(List.of(2, 7, 6, 13, 14), drawn.stream().map(glyph -> glyph.entry().x()).toList());
        assertEquals(List.of(20, 21, 20, 19, 20), drawn.stream().map(glyph -> glyph.entry().y()).toList());
        assertEquals(6, recorder.rasterized);
    }

    @Test
    void drawsLayersFromBottomToTop() throws FontFormatException {
        TextLine line = layOut(new ScaledFont(face(), 16), FontFallback.NONE, GRIN + "b" + GRIN + "\uFE0E");
        Recorder recorder = new Recorder(UNRESTRICTED);
        List<Drawn<CachedLayer<Handle>>> drawn = recorder.draw(line, 1, 0, COLORS);
        assertEquals(List.of(WIDE, BOX, HOOK, BOX, EMOJI), // without the empty layer
                drawn.stream().map(layer -> layer.entry().layer().glyphId()).toList());
        assertEquals(List.of(RED, HALF_WHITE, TEXT, TEXT, TEXT),
                drawn.stream().map(layer -> layer.entry().color()).toList());
        assertEquals(List.of(1, 1, 1, 13, 19), drawn.stream().map(layer -> layer.entry().mask().x()).toList());
        assertEquals(3, recorder.origins.size()); // once for each glyph, not for each layer
    }

    @Test
    void movedLinesUseTheSameEntries() throws FontFormatException {
        TextLine line = everything(16);
        Recorder recorder = new Recorder(new SubpixelPositioning(4, 1));
        List<Drawn<CachedLayer<Handle>>> first = recorder.draw(line, 0.25, 0, COLORS);
        int rasterized = recorder.rasterized;
        List<Drawn<CachedLayer<Handle>>> second = recorder.draw(line, -99.75, 7, new GlyphColors(GREEN));
        assertEquals(rasterized, recorder.rasterized);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            CachedLayer<Handle> layer = first.get(i).entry();
            CachedMask<Handle> mask = layer.mask();
            assertEquals(new Drawn<>(first.get(i).glyph(), new CachedLayer<>(layer.layer(),
                    new CachedMask<>(mask.x() - 100, mask.y() + 7, mask.entry()),
                    layer.color() == TEXT ? GREEN : layer.color())), second.get(i));
        }
    }

    /** A target can draw the same line again, with the same cache. */
    @Test
    void drawsCanBeNested() throws FontFormatException {
        TextLine line = everything(16);
        Recorder recorder = new Recorder(UNRESTRICTED);
        List<Drawn<CachedMask<Handle>>> outer = new ArrayList<>();
        line.draw(0.5, 0, recorder, recorder, recorder, (glyph, mask) -> {
            outer.add(new Drawn<>(glyph, mask));
            assertEquals(new Recorder(UNRESTRICTED).draw(line, 3, 4).size(), recorder.draw(line, 3, 4).size());
        });
        assertEquals(recorder.draw(line, 0.5, 0), outer);

        List<Drawn<CachedLayer<Handle>>> outerLayers = new ArrayList<>();
        line.draw(0.5, 0, recorder, recorder, COLORS, recorder, (glyph, layer) -> {
            outerLayers.add(new Drawn<>(glyph, layer));
            assertDoesNotThrow(() -> assertFalse(recorder.draw(line, 3, 4, COLORS).isEmpty()));
        });
        assertEquals(recorder.draw(line, 0.5, 0, COLORS), outerLayers);
    }

    // Problems

    @Test
    void checksTheStartOfEveryLine() throws FontFormatException {
        for (String text : new String[] { "", "b" }) {
            TextLine line = layOut(new ScaledFont(face(), 16), FontFallback.NONE, text);
            double tooFar = Math.nextUp((double) MAX_DISTANCE);
            for (double[] start : new double[][] {
                    { Double.NaN, 0 }, { 0, Double.NaN }, { tooFar, 0 }, { 0, -tooFar },
                    { Double.POSITIVE_INFINITY, 0 } }) {
                Recorder recorder = new Recorder((_, _) -> fail());
                String message = assertThrows(IllegalArgumentException.class,
                        () -> line.place(start[0], start[1], recorder)).getMessage();
                assertEquals(message, assertThrows(IllegalArgumentException.class,
                        () -> recorder.draw(line, start[0], start[1])).getMessage());
                assertEquals(message, assertThrows(IllegalArgumentException.class,
                        () -> recorder.draw(line, start[0], start[1], COLORS)).getMessage());
                assertEquals(List.of(), recorder.origins);
            }
        }
        TextLine empty = layOut(new ScaledFont(face(), 16), FontFallback.NONE, "");
        Recorder recorder = new Recorder((_, _) -> fail());
        assertEquals(List.of(), recorder.draw(empty, MAX_DISTANCE, -MAX_DISTANCE));
        assertEquals(List.of(), recorder.draw(empty, MAX_DISTANCE, -MAX_DISTANCE, COLORS));
    }

    /** A placed line finds this before it is drawn. */
    @Test
    void drawsEverythingBeforeAGlyphThatIsOutOfRange() throws FontFormatException {
        TextLine line = layOut(new ScaledFont(face(), 16), FontFallback.NONE, "bbb");
        double x = MAX_DISTANCE - 6;
        Recorder recorder = new Recorder(UNRESTRICTED);
        String message = assertThrows(IllegalArgumentException.class, () -> line.place(x, 0, UNRESTRICTED)).getMessage();
        List<LineGlyph> drawn = new ArrayList<>();
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> line.draw(
                x, 0, UNRESTRICTED, recorder, recorder, (glyph, _) -> drawn.add(glyph))).getMessage());
        assertEquals(line.glyphs().subList(0, 2), drawn);
        drawn.clear();
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> line.draw(
                x, 0, UNRESTRICTED, recorder, COLORS, recorder, (glyph, _) -> drawn.add(glyph))).getMessage());
        assertEquals(line.glyphs().subList(0, 2), drawn);
    }

    /** Each part of the draw fails at the second glyph, which is never passed on completely. */
    @Test
    void passesExceptionsOnAfterPartialOutput() throws FontFormatException {
        TextLine line = layOut(new ScaledFont(face(), 16), FontFallback.NONE, "bjb");
        RuntimeException failure = new RuntimeException();
        Recorder working = new Recorder(UNRESTRICTED);
        GlyphPositioning positioning = (x, y) -> {
            if (x == 6) {
                throw failure;
            }
            return UNRESTRICTED.resolve(x, y);
        };
        Rasterizer rasterizer = (outline, scale, fractionX, fractionY) -> {
            if (outline == line.glyphs().get(1).outline()) {
                throw failure;
            }
            return working.rasterize(outline, scale, fractionX, fractionY);
        };
        GlyphCache<Handle> cache = (key, rasterize) -> {
            if (key.glyphId() == HOOK) {
                throw failure;
            }
            return working.getOrCreate(key, rasterize);
        };
        assertFails(failure, line, positioning, working, working);
        assertFails(failure, line, UNRESTRICTED, rasterizer, new Recorder(UNRESTRICTED));
        assertFails(failure, line, UNRESTRICTED, working, cache);

        List<LineGlyph> drawn = new ArrayList<>();
        assertSame(failure, assertThrows(RuntimeException.class, () -> line.draw(
                0, 0, UNRESTRICTED, working, working, (glyph, _) -> {
                    drawn.add(glyph);
                    if (drawn.size() == 2) {
                        throw failure;
                    }
                })));
        assertEquals(line.glyphs().subList(0, 2), drawn);
        assertEquals(3, working.draw(line, 0, 0).size()); // The line can still be used.
    }

    private static void assertFails(
            RuntimeException failure, TextLine line, GlyphPositioning positioning, Rasterizer rasterizer,
            GlyphCache<Handle> cache) {
        List<LineGlyph> drawn = new ArrayList<>();
        assertSame(failure, assertThrows(RuntimeException.class, () -> line.draw(
                0, 0, positioning, rasterizer, cache, (glyph, _) -> drawn.add(glyph))));
        assertEquals(line.glyphs().subList(0, 1), drawn);
        drawn.clear();
        assertSame(failure, assertThrows(RuntimeException.class, () -> line.draw(
                0, 0, positioning, rasterizer, COLORS, cache, (glyph, _) -> drawn.add(glyph))));
        assertEquals(line.glyphs().subList(0, 1), drawn);
    }

    @Test
    void malformedLayersFailAfterTheOnesBelow() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("COLR", ColrTableTest.table(
                0, new int[][] { { EMOJI, 0, 3 } }, new int[][] { { WIDE, 0 }, { MALFORMED, 0 }, { BOX, 0 } }));
        TextLine line = layOut(new ScaledFont(FontFaceTest.face(tables), 16), FontFallback.NONE, "b" + GRIN + "b");
        Recorder recorder = new Recorder(UNRESTRICTED);
        String message = assertThrows(FontFormatException.class,
                () -> recorder.placeAndDraw(line, 0, 0, COLORS)).getMessage();
        for (int pass = 0; pass < 2; pass++) {
            List<Integer> layers = new ArrayList<>();
            assertEquals(message, assertThrows(FontFormatException.class, () -> line.draw(
                    0, 0, UNRESTRICTED, recorder, COLORS, recorder,
                    (_, layer) -> layers.add(layer.layer().glyphId()))).getMessage());
            assertEquals(List.of(BOX, WIDE), layers);
        }
        assertEquals(3, recorder.draw(line, 0, 0).size()); // without colors
        assertThrows(IllegalArgumentException.class,
                () -> recorder.draw(line, 0, 0, new GlyphColors(TEXT, _ -> 2)));
    }

    // Helpers

    private static TextLine everything(double pixelsPerEm) throws FontFormatException {
        return layOut(new ScaledFont(face(), pixelsPerEm), fallback(), EVERYTHING);
    }

    /** Has different units and other characters for the same glyphs. */
    private static FontFallback fallback() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', BOX }, { 'i', WIDE }, { 0x302, ACCENT } }));
        tables.put("head", HeadTableTest.validTable().putShort(18, (short) 24).array());
        return FontFallback.of(FontFaceTest.face(tables));
    }

    private static TextLine layOut(ScaledFont font, FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(font, fallback, text, Kerning.GPOS, Substitutions.NONE, MarkPositioning.GPOS,
                TextLine.DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE);
    }

    private static FontFace face() throws FontFormatException {
        return FontFaceTest.face(tables());
    }

    /** The anchors are those of {@link MarkedTextTest}, and the kerning between both boxes skips marks. */
    private static Map<String, byte[]> tables() {
        byte[] marks = lookup(4, 0, attachments(1, 2,
                new int[][] { { ACCENT, 0, -2, 9 }, { DOT, 1, 1, 0 } },
                new MarkAttachmentTest.Base(BOX, new int[] { 3, 8 }, new int[] { 4, -2 }),
                new MarkAttachmentTest.Base(WIDE, new int[] { 5, 10 }, MarkAttachmentTest.NO_ANCHOR)));
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("mark", feature(0))),
                offsets(marks, lookup(2, 8, pairs(BOX, WIDE, -2)))));
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 4, GdefTable.MARK, 0, 0, GdefTable.MARK));
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { EMOJI, 0, 4 } },
                new int[][] { { WIDE, 0 }, { BOX, 1 }, { EMPTY, 0 }, { HOOK, FOREGROUND } }));
        tables.put("CPAL", CpalTableTest.table(0, 2, new int[] { 0, 2 }, RED, HALF_WHITE, GREEN, 0));
        return tables;
    }
}
