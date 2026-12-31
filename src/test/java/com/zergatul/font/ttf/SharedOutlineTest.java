package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.attachments;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines read every different glyph once, and nothing else is shared between its occurrences.
 *
 * <p>The fonts have the characters and metrics of {@link TextLineTest} at one pixel per unit. An
 * {@link OutlineProvider} supplies their outlines and records every request, so that the tests can count them.
 */
class SharedOutlineTest {

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int SPACE = 3; // " ", advance 4
    private static final int ACCENT = 4; // U+0301, advance 0
    private static final int WIDE = 6; // "f", advance 4

    /** Returns a new square for every request, whose size is the number of requests so far. */
    private static final class CountingProvider implements OutlineProvider {

        private final List<Integer> requests = new ArrayList<>();

        @Override
        public GlyphOutline outline(int glyphId) throws FontFormatException {
            requests.add(glyphId);
            int size = requests.size();
            return new GlyphOutline(new int[] { 3 }, new boolean[] { true, true, true, true },
                    new double[] { 0, 0, size, size }, new double[] { 0, size, size, 0 }, false, glyphId);
        }
    }

    // Requests

    @Test
    void repeatedGlyphsAreReadOnce() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        ScaledFont font = font(provider, TextLineTest.tables());
        TextLine line = TextLine.layOut(font, "bjb bjb");
        assertEquals(List.of(BOX, HOOK, SPACE), provider.requests); // in the order of the first occurrences
        assertSharesByGlyph(line);

        // Everything else belongs to each occurrence.
        assertEquals(List.of(0L, 6L, 9L, 15L, 19L, 25L, 28L), line.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(List.of(6, 3, 6, 4, 6, 3, 6), line.glyphs().stream().map(LineGlyph::advanceWidth).toList());
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6), line.glyphs().stream().map(LineGlyph::textIndex).toList());
        assertEquals(34, line.advanceWidth());
    }

    @Test
    void nothingIsKeptBetweenLines() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        ScaledFont font = font(provider, TextLineTest.tables());
        TextLine first = TextLine.layOut(font, "bb");
        TextLine second = TextLine.layOut(font, "bb");
        assertEquals(List.of(BOX, BOX), provider.requests);
        assertNotSame(first.glyphs().getFirst().outline(), second.glyphs().getFirst().outline());

        // Measuring a line does not read anything, and direct requests are never answered from a line.
        first.place(0, 0, GlyphPositioning.UNRESTRICTED).inkBounds();
        assertEquals(2, provider.requests.size());
        for (int i = 0; i < 2; i++) {
            font.instance().outline(BOX);
            font.face().outline(BOX);
        }
        assertEquals(6, provider.requests.size());
        assertNotSame(font.instance().outline(BOX), font.instance().outline(BOX));
    }

    @Test
    void separateRunsShareTheGlyphsOfTheirFont() throws FontFormatException {
        CountingProvider primary = new CountingProvider();
        CountingProvider other = new CountingProvider();
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', BOX } }));
        TextLine line = TextLine.layOut(font(primary, TextLineTest.tables()),
                FontFallback.of(font(other, tables).face()), "bhbhjh", Kerning.NONE);
        assertEquals(6, line.runs().size());
        assertEquals(List.of(BOX, HOOK), primary.requests);
        assertEquals(List.of(BOX), other.requests); // the same ID, but another glyph
        assertSharesByGlyph(line);
        assertNotSame(line.glyphs().get(0).outline(), line.glyphs().get(1).outline());
        assertEquals(List.of(0.0, 6.0, 12.0, 18.0, 24.0, 27.0),
                line.runs().stream().map(TextLine.Run::x).toList());
    }

    @Test
    void onlyTheResultsOfSubstitutionsCount() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }))));
        TextLine line = TextLine.layOut(font(provider, tables), "bjfbjb", Kerning.NONE, Substitutions.STANDARD);
        assertEquals(List.of(WIDE, WIDE, WIDE, BOX), line.glyphs().stream().map(LineGlyph::glyphId).toList());
        assertEquals(List.of(WIDE, BOX), provider.requests); // HOOK is only a part of the ligatures
        assertSharesByGlyph(line);
        // Ligatures share the outline with the glyph of a character, but not what they stand for.
        assertEquals(List.of(2, 1, 2, 1), line.glyphs().stream().map(glyph -> glyph.characters().size()).toList());
        assertEquals(List.of(true, false, true, false), line.glyphs().stream().map(LineGlyph::isLigature).toList());
        assertEquals(List.of(0, 2, 3, 5), line.glyphs().stream().map(LineGlyph::textIndex).toList());
    }

    /** Glyphs with the same ID in different fonts are not mixed up, no matter how many there are. */
    @Test
    void manyDifferentGlyphsAreReadOnce() throws FontFormatException {
        LayoutGlyphs glyphs = new LayoutGlyphs();
        List<CountingProvider> providers = new ArrayList<>();
        List<FontInstance> instances = new ArrayList<>();
        List<LayoutGlyphs.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            providers.add(new CountingProvider());
            instances.add(font(providers.getLast(), TextLineTest.tables()).instance());
            for (int glyphId = 0; glyphId < 10; glyphId++) {
                entries.add(glyphs.get(instances.getLast(), glyphId));
            }
        }
        for (int i = entries.size() - 1; i >= 0; i--) {
            LayoutGlyphs.Entry entry = glyphs.get(instances.get(i / 10), i % 10);
            assertSame(entries.get(i), entry);
            assertEquals(i % 10, entry.outline().metricsGlyphId());
        }
        for (CountingProvider provider : providers) {
            assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), provider.requests);
        }
    }

    /** Reads neither the glyphs again that are already known, nor those that are not a part of the line. */
    @Test
    void callersCanCheckGlyphsBeforeTheLayout() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        ScaledFont font = font(provider, TextLineTest.tables());
        LayoutGlyphs glyphs = new LayoutGlyphs();
        FaceOutline checked = glyphs.get(font.instance(), BOX).outline();
        TextLine line = TextLine.layOutResolved(font, "bjb",
                ResolvedRun.resolve(font.instance(), FontFallback.NONE, "bjb", Substitutions.NONE, "latn", "dflt"),
                glyphs, new LayoutSettings(Kerning.NONE, Substitutions.NONE, MarkPositioning.NONE), _ -> {},
                new LayoutPlanCache(0));
        assertEquals(List.of(BOX, HOOK), provider.requests);
        assertSame(checked, line.glyphs().getFirst().outline());
        assertSharesByGlyph(line);
    }

    // Positions

    @Test
    void occurrencesKeepTheirOwnPositions() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        Map<String, byte[]> tables = TextLineTest.tables();
        byte[] marks = attachments(1, 1, new int[][] { { ACCENT, 0, -2, 9 } },
                new MarkAttachmentTest.Base(BOX, new int[] { 3, 8 }),
                new MarkAttachmentTest.Base(WIDE, new int[] { 5, 10 }));
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("mark", feature(0))),
                offsets(lookup(4, 0, marks), lookup(2, 0, pairs(BOX, BOX, -2)))));
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 1, GdefTable.MARK));
        TextLine line = TextLine.layOut(font(provider, tables), "bb\u0301f\u0301b", Kerning.GPOS, Substitutions.NONE,
                MarkPositioning.GPOS);
        assertEquals(List.of(BOX, ACCENT, WIDE), provider.requests);
        assertSharesByGlyph(line);

        assertEquals(List.of(-2, 0, 0, 0, 0, 0), line.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(List.of(0L, 4L, 10L, 10L, 14L, 14L), line.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(List.of(0L, 4L, 9L, 10L, 17L, 14L), line.glyphs().stream().map(LineGlyph::originX).toList());
        assertEquals(List.of(0, 0, -1, 0, 1, 0), line.glyphs().stream().map(LineGlyph::yPlacement).toList());
        assertEquals(List.of(1, 3), line.glyphs().stream().flatMap(glyph -> glyph.attachment().stream())
                .map(MarkAttachment::base).toList());
        assertEquals(20, line.advanceWidth());
    }

    // Metrics

    @Test
    void compositeGlyphsShareTheMetricsOfTheirComponent() throws FontFormatException {
        // Glyph 5 has an advance of 99, but takes that of the box, which it contains.
        ScaledFont font = new ScaledFont(FontFaceTest.face(TextLineTest.tables()), 16);
        TextLine line = TextLine.layOut(font, "cbcb");
        assertSharesByGlyph(line);
        assertEquals(List.of(6, 6, 6, 6), line.glyphs().stream().map(LineGlyph::advanceWidth).toList());
        assertNotSame(line.glyphs().get(0).outline(), line.glyphs().get(1).outline());
    }

    @Test
    void outlinesCanBeCheckedWithoutMetrics() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.remove("hmtx");
        LayoutGlyphs.Entry entry = new LayoutGlyphs().get(font(new CountingProvider(), tables).instance(), BOX);
        assertEquals(4, entry.outline().pointCount());
        assertEquals("Font has no usable horizontal metrics",
                assertThrows(FontFormatException.class, entry::advanceWidth).getMessage());
    }

    // Unusual providers

    /** Providers are not supposed to do this, but the occurrences in a line are the same in any case. */
    @Test
    void firstAnswerCountsForTheWholeLine() throws FontFormatException {
        ScaledFont font = font(new CountingProvider(), TextLineTest.tables());
        for (int size = 1; size <= 2; size++) {
            for (LineGlyph glyph : TextLine.layOut(font, "bbb").glyphs()) {
                assertEquals(Optional.of(new OutlineBounds(0, 0, size, size)), glyph.outline().bounds());
            }
        }
    }

    @Test
    void failuresAreNotRemembered() throws FontFormatException {
        CountingProvider provider = new CountingProvider();
        boolean[] fails = { true };
        ScaledFont font = font(id -> {
            GlyphOutline outline = provider.outline(id);
            if (id == HOOK && fails[0]) {
                throw new FontFormatException("not available");
            }
            return outline;
        }, TextLineTest.tables());
        assertEquals("not available", assertThrows(
                FontFormatException.class, () -> TextLine.layOut(font, "bjfj")).getMessage());
        assertEquals(List.of(BOX, HOOK), provider.requests); // stops at the first problem

        LayoutGlyphs glyphs = new LayoutGlyphs();
        assertThrows(FontFormatException.class, () -> glyphs.get(font.instance(), HOOK));
        fails[0] = false;
        assertSame(glyphs.get(font.instance(), HOOK), glyphs.get(font.instance(), HOOK));
        assertEquals(List.of(BOX, HOOK, HOOK, HOOK), provider.requests);
        assertEquals(4, TextLine.layOut(font, "bjfj").glyphs().size());
    }

    /** A provider can lay out other lines while it is asked for a glyph. */
    @Test
    void layoutsCanBeNested() throws FontFormatException {
        CountingProvider inner = new CountingProvider();
        ScaledFont innerFont = font(inner, TextLineTest.tables());
        ScaledFont outerFont = font(id -> {
            FaceOutline outline = TextLine.layOut(innerFont, "bjb").glyphs().getFirst().outline();
            return new GlyphOutline(new int[0], new boolean[0], new double[0], new double[0], false,
                    outline.metricsGlyphId() == BOX ? id : -1);
        }, TextLineTest.tables());
        assertSharesByGlyph(TextLine.layOut(outerFont, "bjbj"));
        assertEquals(List.of(BOX, HOOK, BOX, HOOK), inner.requests);
    }

    // Helpers

    /** Every glyph of a font has one outline in the line, and different glyphs have different ones. */
    private static void assertSharesByGlyph(TextLine line) {
        for (LineGlyph left : line.glyphs()) {
            for (LineGlyph right : line.glyphs()) {
                boolean isSame = left.glyphId() == right.glyphId() && left.font().instance() == right.font().instance();
                assertEquals(isSame, left.outline() == right.outline());
            }
        }
    }

    private static ScaledFont font(OutlineProvider provider, Map<String, byte[]> tables) throws FontFormatException {
        tables.remove("glyf");
        tables.remove("loca");
        tables.put("maxp", MaxpTableTest.table(0x00005000, 10, 6));
        tables.put("CFF ", new byte[4]); // not readable, so only the provider has outlines
        return new ScaledFont(FontFaceTest.face(tables).withOutlines(provider), 16);
    }
}
