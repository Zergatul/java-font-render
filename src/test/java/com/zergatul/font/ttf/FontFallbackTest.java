package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import com.zergatul.font.ttf.TextLine.Run;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with several fonts. All of them have the glyphs of {@link TextLineTest} and are used at 16 pixels per em. The
 * primary font has 16 units per em, so its box extends from 1, 0 to 5, 8 pixels with an advance of 6. The fallback
 * fonts have 64, which makes the same glyphs four times smaller.
 */
class FontFallbackTest {

    // Characters that are only in the fallback fonts
    private static final String SMALL_BOX = "h"; // 0.25,0 to 1.25,2 pixels, advance 1.5
    private static final String SMALL_EMOJI = "\uD83D\uDE01"; // 0,0 to 2.5,2.5 pixels, advance 3
    private static final String MALFORMED = "m";

    private static final int[][] CHARACTERS = {
            { 'b', 9 }, { 'h', 1 }, { 'm', 8 }, { 0x1F601, 9 } }; // the first one is also in the primary font

    private static final FontFace PRIMARY = face(TextLineTest.tables());
    private static final ScaledFont FONT = scaled(PRIMARY);
    private static final FontFace SMALL = face(small(CHARACTERS));

    // Selection

    @Test
    void usesOtherFontsOnlyForMissingCharacters() throws FontFormatException {
        TextLine line = layOut(FontFallback.of(SMALL), "b" + SMALL_EMOJI + SMALL_BOX + "\uD83D\uDE00b");
        assertGlyphs(line,
                new Expected('b', 0, 1, PRIMARY, 0),
                new Expected(0x1F601, 1, 9, SMALL, 0), // units from the start of the run
                new Expected('h', 3, 1, SMALL, 12),
                new Expected(0x1F600, 4, 9, PRIMARY, 0),
                new Expected('b', 6, 1, PRIMARY, 12));
        ScaledFont small = line.glyphs().get(1).font();
        assertEquals(16, small.pixelsPerEm());
        assertEquals(List.of(
                new Run(FONT, Kerning.NONE, 0, 1, 0),
                new Run(small, Kerning.NONE, 1, 3, 6),
                new Run(FONT, Kerning.NONE, 3, 5, 10.5)), line.runs());
        assertSame(FONT, line.font());
        assertEquals(28.5, line.advanceWidth());
        assertThrows(UnsupportedOperationException.class, () -> line.runs().clear());
    }

    @Test
    void doesNotAskForCharactersOfThePrimaryFont() throws FontFormatException {
        FontFallback unexpected = codePoint -> fail("asked for " + codePoint);
        String text = "bj b";
        TextLine line = layOut(unexpected, text);
        TextLine plain = TextLine.layOut(FONT, text);
        assertEquals(1, line.runs().size());
        assertEquals(plain.runs(), line.runs());
        assertEquals(plain.advanceWidth(), line.advanceWidth());
        assertEquals(List.of(), layOut(unexpected, "").runs());
        assertEquals(0, layOut(unexpected, "\uDE00b\uD83D").glyphs().getFirst().glyphId()); // unpaired surrogates
        assertThrows(IllegalArgumentException.class, () -> layOut(unexpected, "h\n")); // rejected in advance
        assertThrows(NullPointerException.class, () -> layOut(null, "b"));
    }

    @Test
    void firstUsableCandidateWins() throws FontFormatException {
        Map<String, byte[]> withoutMetrics = small(CHARACTERS);
        withoutMetrics.remove("hmtx");
        Map<String, byte[]> withoutCharacters = small(CHARACTERS);
        withoutCharacters.remove("cmap");
        Map<String, byte[]> cff = FontFaceTest.cff("CFF ");
        cff.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 } }));
        FontFace unsupported = face(cff);
        assertEquals(1, unsupported.glyphId('h'));
        assertFalse(unsupported.supportsTextLines());
        FontFace other = face(small(new int[][] { { 'i', 1 } }));
        FontFace second = face(small(CHARACTERS));

        List<FontFace> faces = new ArrayList<>(List.of(
                unsupported, face(withoutMetrics), face(withoutCharacters), other, SMALL, second));
        FontFallback fallback = FontFallback.of(faces);
        faces.clear(); // copied
        TextLine line = layOut(fallback, "hi");
        assertSame(SMALL, line.glyphs().get(0).font().face());
        assertSame(other, line.glyphs().get(1).font().face());
        assertSame(second, layOut(FontFallback.of(second, SMALL), "h").glyphs().getFirst().font().face());
    }

    @Test
    void showsThePrimaryNotdefIfNoFontHasTheCharacter() throws FontFormatException {
        TextLine line = layOut(FontFallback.of(SMALL), "b?" + SMALL_BOX + "?");
        assertGlyphs(line,
                new Expected('b', 0, 1, PRIMARY, 0),
                new Expected('?', 1, 0, PRIMARY, 6),
                new Expected('h', 2, 1, SMALL, 0),
                new Expected('?', 3, 0, PRIMARY, 0));
        assertEquals(3, line.runs().size());
        assertSame(PRIMARY, FontFallback.NONE.select(PRIMARY, 'h'));
    }

    @Test
    void resolvesEachMissingCharacterOnceAndOnlyAsFarAsNecessary() throws FontFormatException {
        List<String> events = new ArrayList<>();
        FontFace[] faces = { face(small(new int[][] { { 'i', 1 } })), SMALL };
        FontFallback lazy = codePoint -> {
            events.add(Character.toString(codePoint));
            return () -> new Iterator<>() {
                private int next;

                @Override
                public boolean hasNext() {
                    return next < faces.length;
                }

                @Override
                public FontFace next() {
                    events.add("load " + next);
                    return faces[next++];
                }
            };
        };
        layOut(lazy, "ibhibh?");
        assertEquals(List.of("i", "load 0", "h", "load 0", "load 1", "?", "load 0", "load 1"), events);
    }

    @Test
    void doesNotHideFailures() {
        FontFace second = face(small(CHARACTERS));
        assertThrows(FontFormatException.class, () -> layOut(FontFallback.of(SMALL, second), MALFORMED));
        IllegalStateException failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> layOut(_ -> { throw failure; }, "h")));
        // The primary font has this character, although it is malformed.
        FontFace replacement = face(small(new int[][] { { 'x', 1 } }));
        assertThrows(FontFormatException.class, () -> layOut(FontFallback.of(replacement), "x"));
    }

    @Test
    void primaryFontWithMalformedOutlinesCanStillUseTheFallback() throws FontFormatException {
        ScaledFont cff = scaled(face(FontFaceTest.cff("CFF ")));
        assertEquals(1.5, TextLine.layOut(cff, FontFallback.of(SMALL), "h", Kerning.NONE).advanceWidth());
        assertThrows(FontFormatException.class,
                () -> TextLine.layOut(cff, FontFallback.of(SMALL), "h?", Kerning.NONE)); // needs its .notdef
    }

    @Test
    void providedOutlinesMakeAFaceUsable() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 }, { 'i', 2 }, { 'm', 4 } }));
        FontFace raw = face(tables);
        FontFace cff = raw.withOutlines(id -> {
            if (id == 4) {
                throw new FontFormatException("glyph 4: malformed");
            }
            return new GlyphOutline(new int[0], new boolean[0], new double[0], new double[0], false, id);
        });
        // The original face is skipped as before.
        TextLine line = layOut(FontFallback.of(raw, cff, SMALL), "hbi");
        assertEquals(List.of(cff, PRIMARY, cff), line.glyphs().stream().map(glyph -> glyph.font().face()).toList());
        assertEquals(List.of(600, 700), Stream.of(0, 2).map(i -> line.glyphs().get(i).advanceWidth()).toList());
        assertEquals(3, line.runs().size());
        assertEquals(2, TextLine.layOut(scaled(cff), "hi").glyphs().size());
        // A malformed glyph is not hidden behind another font.
        assertThrows(FontFormatException.class, () -> layOut(FontFallback.of(cff, SMALL), MALFORMED));
        assertThrows(FontFormatException.class, () -> TextLine.layOut(scaled(cff), MALFORMED));
    }

    // Kerning

    @Test
    void eachFontSelectsItsOwnKerning() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos(lookup(2, 0, pairs(1, 1, -2))));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, -5)));
        ScaledFont font = scaled(face(tables));
        Map<String, byte[]> legacy = small(CHARACTERS);
        legacy.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, -3)));
        FontFallback fallback = FontFallback.of(face(legacy));

        String text = "\uD83D\uDE00bbhhhbb";
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font, fallback, text, Kerning.AUTO, "latn", "dflt", trace::add);
        // The glyphs next to another font are not kerned, although all of these glyphs have the same ID.
        assertEquals(List.of(0, -2, 0, -3, -3, 0, -2, 0), kerning(line));
        assertEquals(List.of(Kerning.GPOS, Kerning.LEGACY, Kerning.GPOS),
                line.runs().stream().map(Run::kerning).toList());
        assertEquals(Kerning.GPOS, line.kerning());
        assertEquals(12 + 10 + (18 - 6) * 0.25 + 10, line.advanceWidth());
        assertEquals(List.of(0.0, 22.0, 25.0), line.runs().stream().map(Run::x).toList());

        // Indices refer to the whole line.
        PairAdjustment.Source gpos = new PairAdjustment.GposSource(0, 0, false, Optional.empty());
        PairAdjustment.Source kern = new PairAdjustment.LegacySource(0, false);
        assertEquals(List.of(
                adjustment(1, -2, gpos), adjustment(3, -3, kern), adjustment(4, -3, kern), adjustment(6, -2, gpos)),
                trace);

        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0, 0),
                kerning(TextLine.layOut(font, fallback, text, Kerning.NONE)));
        TextLine gposOnly = TextLine.layOut(font, fallback, text, Kerning.GPOS);
        assertEquals(List.of(0, -2, 0, 0, 0, 0, -2, 0), kerning(gposOnly));
        assertEquals(Kerning.NONE, gposOnly.runs().get(1).kerning());
    }

    private static PairAdjustment adjustment(int left, int value, PairAdjustment.Source source) {
        return new PairAdjustment(left, left + 1, new ValueRecord(0, 0, value), Optional.empty(), source);
    }

    @Test
    void lookupsDoNotReachAcrossARunInAnotherFont() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos(lookup(2, LayoutTable.Lookup.IGNORE_MARKS, pairs(1, 1, -2))));
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, 4, 1, GdefTable.MARK));
        ScaledFont font = scaled(face(tables));
        // Glyph 4 is a mark in either font.
        FontFallback fallback = FontFallback.of(face(small(new int[][] { { 0x302, 4 } })));
        assertEquals(List.of(-2, 0, 0),
                kerning(TextLine.layOut(font, fallback, "b\u0301b", Kerning.GPOS)));
        assertEquals(List.of(0, 0, 0),
                kerning(TextLine.layOut(font, fallback, "b\u0302b", Kerning.GPOS)));
    }

    @Test
    void manyRunsShareTheirFontsAndDoNotDrift() throws FontFormatException {
        int count = 500;
        TextLine line = layOut(FontFallback.of(SMALL), "bh".repeat(count));
        assertEquals(2 * count, line.runs().size());
        assertEquals(1, line.runs().stream().filter(run -> run.start() % 2 == 1)
                .map(run -> System.identityHashCode(run.font())).distinct().count());
        assertEquals(7.5 * count, line.advanceWidth());
        assertEquals(7.5 * (count - 1) + 6, line.runs().getLast().x());
    }

    // Placement. The baseline is at 20, and the line starts at 10.

    @Test
    void scalesEveryGlyphWithItsOwnFont() throws FontFormatException {
        TextLine line = layOut(FontFallback.of(SMALL), "bhhb");
        PlacedTextLine placed = line.place(10, 20, UNRESTRICTED);
        assertEquals(List.of(10.0, 16.0, 17.5, 19.0), placed.glyphs().stream().map(PlacedGlyph::x).toList());
        assertEquals(List.of(6.0, 1.5, 1.5, 6.0), placed.glyphs().stream().map(PlacedGlyph::advanceWidth).toList());
        assertTrue(placed.glyphs().stream().allMatch(glyph -> glyph.originY() == 20)); // common baseline

        List<PlacedMask> masks = new ArrayList<>();
        placed.draw(new ReferenceSupersamplingRasterizer(4), (_, mask) -> masks.add(mask));
        assertMask(masks.get(0), 11, 12, 4, 8);
        assertMask(masks.get(1), 16, 18, 2, 2); // from 16.25 to 17.25
        assertArrayEquals(new byte[] { (byte) 191, 64, (byte) 191, 64 }, masks.get(1).mask().coverage());
        assertMask(masks.get(3), 20, 12, 4, 8);

        // Each origin is rounded from its ideal position in the whole line.
        PlacedTextLine snapped = line.place(10, 20, new SubpixelPositioning(1, 1));
        assertEquals(List.of(10, 16, 18, 19), snapped.glyphs().stream().map(glyph -> glyph.position().x()).toList());
    }

    private static void assertMask(PlacedMask placed, int left, int top, int width, int height) {
        assertEquals(List.of(left, top, width, height),
                List.of(placed.left(), placed.top(), placed.mask().width(), placed.mask().height()));
    }

    @Test
    void placementOfTheFallbackIsInItsOwnUnits() throws FontFormatException {
        Map<String, byte[]> tables = small(CHARACTERS);
        tables.put("GPOS", gpos(lookup(2, 0, GposKerningTest.glyphPairs(7, 0,
                CoverageTableTest.words(1, 1, 1), CoverageTableTest.words(1, 1, 8, 4, -2)))));
        TextLine line = TextLine.layOut(FONT, FontFallback.of(face(tables)), "bhh", Kerning.GPOS);
        PlacedTextLine placed = line.place(10, 20, UNRESTRICTED);
        PlacedGlyph shifted = placed.glyphs().get(1);
        assertEquals(16, shifted.x());
        assertEquals(18, shifted.originX());
        assertEquals(19, shifted.originY());
        assertEquals(-0.5, shifted.kerning());
        assertEquals(17, placed.glyphs().get(2).x());
        assertEquals(8.5, line.advanceWidth());
    }

    @Test
    void logicalBoundsComeFromThePrimaryFontAndInkFromAll() throws FontFormatException {
        // The other way around, so the glyphs from the fallback are taller than the line.
        ScaledFont small = scaled(SMALL);
        FontFallback fallback = FontFallback.of(PRIMARY);
        TextLine line = TextLine.layOut(small, fallback, "hj", Kerning.NONE);
        assertEquals(small.lineMetrics(), line.font().lineMetrics());
        PlacedTextLine placed = line.place(10, 20, UNRESTRICTED);
        assertEquals(new PixelBounds(10, 17, 14.5, 21), placed.logicalBounds());
        // The box extends from 10.25, 18 to 11.25, 20 and the hook from 9.5, 14 to 13.5, 23.
        assertEquals(Optional.of(new PixelBounds(9.5, 14, 13.5, 23)), placed.inkBounds());
        assertEquals(Optional.of(new PixelBounds(10.25, 18, 11.25, 20)),
                TextLine.layOut(small, fallback, "h", Kerning.NONE).place(10, 20, UNRESTRICTED).inkBounds());
    }

    private record Expected(int codePoint, int textIndex, int glyphId, FontFace face, long x) {}

    private static void assertGlyphs(TextLine line, Expected... expected) {
        assertEquals(Arrays.asList(expected), line.glyphs().stream().map(glyph -> new Expected(
                glyph.codePoint(), glyph.textIndex(), glyph.glyphId(), glyph.font().face(), glyph.x())).toList());
        for (Run run : line.runs()) {
            line.glyphs().subList(run.start(), run.end()).forEach(glyph -> assertSame(run, glyph.run()));
        }
    }

    private static List<Integer> kerning(TextLine line) {
        return line.glyphs().stream().map(LineGlyph::kerning).toList();
    }

    private static TextLine layOut(FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(FONT, fallback, text, Kerning.NONE);
    }

    private static ScaledFont scaled(FontFace face) {
        return new ScaledFont(face, 16);
    }

    /** Returns tables of a font with 64 units per em that maps code points to glyphs of {@link TextLineTest}. */
    private static Map<String, byte[]> small(int[][] characters) {
        Map<String, byte[]> tables = TextLineTest.tables();
        ByteBuffer.wrap(tables.get("head")).putShort(18, (short) 64);
        tables.put("cmap", TextLineTest.cmap(characters));
        return tables;
    }

    private static FontFace face(Map<String, byte[]> tables) {
        try {
            return FontFaceTest.face(tables);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
