package com.zergatul.font.ttf;

import com.zergatul.font.ttf.MarkAttachment.Anchor;
import com.zergatul.font.ttf.MarkAttachment.Anchors;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.attachments;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/** Lines with marks that are attached to their base glyphs. See {@link MarkAttachmentTest} for the lookups. */
class MarkedTextTest {

    // Glyphs of the font in TextLineTest. The boxes are in font units.
    private static final int BOX = 1; // "b", 1,0 to 5,8, advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int ACCENT = 4; // U+0301, -4,9 to -1,11, advance 0
    private static final int WIDE = 6; // "f", 0,0 to 9,8, advance 4
    private static final int DOT = 7; // ".", without an area, advance 2. It is a mark here.

    private static final String TEXT = "b\u0301.f\u0301";

    private static final Substitutions SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);

    /** Attaches the accent to both boxes, and the dot only to the first one. */
    private static final byte[] MARKS = lookup(4, 0, attachments(1, 2,
            new int[][] { { ACCENT, 0, -2, 9 }, { DOT, 1, 1, 0 } },
            new MarkAttachmentTest.Base(BOX, new int[] { 3, 8 }, new int[] { 4, -2 }),
            new MarkAttachmentTest.Base(WIDE, new int[] { 5, 10 }, MarkAttachmentTest.NO_ANCHOR)));

    private static final byte[] MARK_GPOS = features("mark", new int[] { 0 }, MARKS);

    // Positions

    @Test
    void anchorsMeetWithoutTakingUpSpace() throws FontFormatException {
        TextLine line = layOut(MARK_GPOS, TEXT, Kerning.NONE, Substitutions.NONE);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 6, 5, -1 }, { 6, 3, -2 }, { 6, 6, 0 }, { 10, 13, 1 } });
        assertEquals(10, line.advanceWidth());
        assertEquals(MarkPositioning.GPOS, line.runs().getFirst().marks());

        LineGlyph accent = line.glyphs().get(4);
        assertEquals(Optional.of(new MarkAttachment(3,
                new Anchors(new Anchor(5, 10), new Anchor(-2, 9), 0, 0, 0, false), 3, 1)), accent.attachment());
        LineGlyph dot = line.glyphs().get(2);
        assertTrue(dot.isZeroWidthMark());
        assertEquals(List.of(2L, 0L), List.of((long) dot.advanceWidth(), dot.advance())); // still that of the font
        assertFalse(line.glyphs().getFirst().isZeroWidthMark());
        assertEquals(Optional.empty(), line.glyphs().getFirst().attachment());

        PlacedTextLine placed = line.place(2, 20, UNRESTRICTED);
        PlacedTextLine.PlacedGlyph first = placed.glyphs().get(1);
        assertEquals(List.of(8.0, 7.0, 21.0), List.of(first.x(), first.originX(), first.originY()));
        assertEquals(0, placed.glyphs().get(2).advance());
        // The first accent goes from 1, 8 to 4, 10, and the second one from 9, 10 to 12, 12.
        assertEquals(Optional.of(new PixelBounds(3, 8, 17, 20)), placed.inkBounds());
        assertEquals(12, placed.logicalBounds().right());
    }

    @Test
    void marksWithoutABaseGlyphStayAtThePen() throws FontFormatException {
        // There is none for the dot after the wide box, and nothing at all before the first marks.
        TextLine line = layOut(MARK_GPOS, ".\u0301f.j\u0301b", Kerning.NONE, Substitutions.NONE);
        assertPositions(line, new int[][] {
                { 0, 0, 0 }, { 0, 0, 0 }, { 0, 0, 0 }, { 4, 4, 0 }, { 4, 4, 0 }, { 7, 7, 0 }, { 7, 7, 0 } });
        assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.attachment().isEmpty()));
        assertEquals(0, layOut(MARK_GPOS, "", Kerning.NONE, Substitutions.NONE).glyphs().size());
    }

    /** The marks of a font without attachments are not known, so they keep their width. */
    @Test
    void nothingChangesWithoutAttachments() throws FontFormatException {
        ScaledFont font = font(MARK_GPOS);
        TextLine off = TextLine.layOut(font, TEXT);
        assertEquals(12, off.advanceWidth());
        assertEquals(MarkPositioning.NONE, off.runs().getFirst().marks());
        assertTrue(off.glyphs().stream().noneMatch(
                glyph -> glyph.isZeroWidthMark() || glyph.attachment().isPresent() || glyph.xPlacement() != 0));
        for (byte[] gpos : List.of(
                features("mark", new int[] { 0 }, lookup(4, 0, words(9))), // malformed
                features("mark", new int[] { 0 }, lookup(1, 0, shared(4, coverage(DOT), -2))),
                features("mkmk", new int[] { 0 }, MARKS))) {
            assertEquals(positions(off), positions(layOut(gpos, TEXT, Kerning.NONE, Substitutions.NONE)));
        }
        assertThrows(NullPointerException.class,
                () -> TextLine.layOut(font, TEXT, Kerning.NONE, Substitutions.NONE, null));
    }

    /** The horizontal placement always counts, but the vertical one only if it comes first. HarfBuzz does the same. */
    @Test
    void marksFollowTheirBaseGlyph() throws FontFormatException {
        byte[] box = lookup(1, 0, shared(7, coverage(BOX), 10, 20, 30));
        byte[] dot = lookup(1, 0, shared(7, coverage(DOT), 1, 2, 3));
        byte[] first = table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(1)), tagged("smcp", feature(0, 2))), offsets(box, MARKS, dot));
        assertPositions(layOut(first, "b\u0301.", Kerning.NONE, SMALL_CAPS),
                new int[][] { { 0, 10, 20 }, { 36, 15, 19 }, { 36, 14, 20 } });
        byte[] last = table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(0)), tagged("smcp", feature(1, 2))), offsets(MARKS, box, dot));
        TextLine line = layOut(last, "b\u0301.", Kerning.NONE, SMALL_CAPS);
        assertPositions(line, new int[][] { { 0, 10, 20 }, { 36, 15, -1 }, { 36, 14, 0 } });
        assertEquals(new ValueRecord(1, 2, 0), line.glyphs().getLast().positioning());
        assertEquals(-23, line.glyphs().getLast().attachment().orElseThrow().xPlacement());
        assertEquals(36, line.advanceWidth());
        assertEquals(Set.of("smcp"), line.runs().getFirst().effectivePositioning());
    }

    /** This is only possible with glyphs that are not classified as marks. Real fonts do not do it. */
    @Test
    void attachedGlyphsCanBeBaseGlyphs() throws FontFormatException {
        byte[] gpos = features("mark", new int[] { 0 }, lookup(4, 0, simple(BOX, 0, -0x8000, BOX, 1, 0x7FFF)));
        assertPositions(layOut(gpos, "bbb", Kerning.NONE, Substitutions.NONE),
                new int[][] { { 0, 0, 0 }, { 6, 1, 0xFFFF }, { 12, 2, 2 * 0xFFFF } });
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> layOut(gpos, "b".repeat(0x8002), Kerning.NONE, Substitutions.NONE));
        assertEquals("Cannot represent the position of a mark", e.getMessage());
    }

    // Kerning and substitutions

    @Test
    void kerningCanSkipMarks() throws FontFormatException {
        for (boolean ignoresMarks : new boolean[] { true, false }) {
            byte[] gpos = gposWithKerning(lookup(2, ignoresMarks ? 8 : 0, pairs(BOX, WIDE, -2, DOT, WIDE, -1)));
            List<PairAdjustment> trace = new ArrayList<>();
            TextLine line = TextLine.layOut(font(gpos), FontFallback.NONE, TEXT, Kerning.GPOS, Substitutions.NONE,
                    MarkPositioning.GPOS, "latn", "dflt", trace::add);
            // The marks stay with their base glyph, no matter how far the pen moves.
            int kerning = ignoresMarks ? -2 : 0;
            assertPositions(line, new int[][] {
                    { 0, 0, 0 }, { 6 + kerning, 5, -1 }, { 6 + kerning, 3, -2 }, { 6 + kerning, 6 + kerning, 0 },
                    { 10 + kerning, 13 + kerning, 1 } });
            // A mark cannot have any kerning, although the pair with the dot is listed.
            assertEquals(1, trace.size());
            assertEquals(new ValueRecord(0, 0, kerning), trace.getFirst().leftValue());
            assertEquals(ignoresMarks ? 0 : 2, trace.getFirst().left());
            assertEquals(3, trace.getFirst().right());
        }
    }

    @Test
    void attachmentReplacesTheKerningOfTheMark() throws FontFormatException {
        byte[] pair = lookup(2, 0, GposKerningTest.glyphPairs(4, 7, coverage(BOX),
                words(1, ACCENT, -3, 40, 50, 60)));
        // The kerning comes first in this table, and last in the other one.
        byte[] first = table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(0)), tagged("mark", feature(1))), offsets(pair, MARKS));
        assertPositions(layOut(first, "b\u0301", Kerning.GPOS, Substitutions.NONE),
                new int[][] { { 0, 0, 0 }, { 3, 5, -1 } });
        TextLine last = layOut(gposWithKerning(pair), "b\u0301", Kerning.GPOS, Substitutions.NONE);
        assertPositions(last, new int[][] { { 0, 0, 0 }, { 3, 45, 49 } });
        assertEquals(0, last.glyphs().getLast().kerning());
        assertEquals(3, last.advanceWidth());
    }

    /** The table has no flags, so marks would otherwise prevent the kerning of the letters. */
    @Test
    void legacyKerningSkipsMarks() throws FontFormatException {
        Map<String, byte[]> tables = tables(MARK_GPOS);
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1,
                BOX, ACCENT, -10, BOX, WIDE, -2, ACCENT, DOT, -20, WIDE, BOX, 1)));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font, FontFallback.NONE, "\u0301" + TEXT + "b.", Kerning.LEGACY,
                Substitutions.NONE, MarkPositioning.GPOS, "latn", "dflt", trace::add);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 0, 0, 0 }, { 4, 5, -1 }, { 4, 3, -2 }, { 4, 4, 0 },
                { 9, 11, 1 }, { 9, 9, 0 }, { 15, 12, -2 } });
        PairAdjustment.LegacySource source = new PairAdjustment.LegacySource(0, false);
        assertEquals(List.of(
                new PairAdjustment(1, 4, new ValueRecord(0, 0, -2), Optional.empty(), source),
                new PairAdjustment(4, 6, new ValueRecord(0, 0, 1), Optional.empty(), source)), trace);
        assertEquals(15, line.advanceWidth());
        assertEquals(12 - 10 - 20, TextLine.layOut(font, TEXT, Kerning.LEGACY).advanceWidth()); // as before
    }

    @Test
    void anchorsBelongToTheSubstitutedGlyphs() throws FontFormatException {
        Map<String, byte[]> tables = tables(MARK_GPOS);
        tables.put("GSUB", GsubSubstitutionTest.gsub(
                lookup(4, 0, GsubSubstitutionTest.ligatures(new int[] { WIDE, HOOK, HOOK }))));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        TextLine line = TextLine.layOut(font, "jj\u0301j\u0301", Kerning.NONE, Substitutions.STANDARD,
                MarkPositioning.GPOS);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 4, 7, 1 }, { 4, 4, 0 }, { 7, 7, 0 } });
    }

    /** The accent belongs to the only part with an anchor, unless this is a ligature or another character. */
    @Test
    void marksBelongToAnyPartOfAnExpandedGlyph() throws FontFormatException {
        Map<String, byte[]> tables = tables(MARK_GPOS);
        tables.put("GSUB", GsubSubstitutionTest.gsub(
                lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { WIDE, BOX, HOOK, HOOK }))));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        TextLine line = TextLine.layOut(font, "f\u0301", Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 6, 6, 0 }, { 9, 9, 0 }, { 12, 5, -1 } });
        assertPositions(TextLine.layOut(font, "bjj\u0301", Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS),
                new int[][] { { 0, 0, 0 }, { 6, 6, 0 }, { 9, 9, 0 }, { 12, 12, 0 } });

        tables.put("GSUB", GsubSubstitutionTest.gsub(
                lookup(4, 0, GsubSubstitutionTest.ligatures(new int[] { WIDE, HOOK, HOOK })),
                lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { WIDE, BOX, HOOK }))));
        ScaledFont ligature = new ScaledFont(FontFaceTest.face(tables), 16);
        assertPositions(TextLine.layOut(ligature, "jj\u0301f\u0301", Kerning.NONE, Substitutions.STANDARD,
                MarkPositioning.GPOS), new int[][] {
                        { 0, 0, 0 }, { 6, 6, 0 }, { 9, 9, 0 }, { 9, 9, 0 }, { 15, 15, 0 }, { 18, 14, -1 } });
    }

    // Runs

    @Test
    void marksAreNotAttachedAcrossFonts() throws FontFormatException {
        Map<String, byte[]> tables = tables(MARK_GPOS);
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX } }));
        ScaledFont primary = new ScaledFont(FontFaceTest.face(tables), 16);
        FontFallback fallback = FontFallback.of(font(MARK_GPOS).face());
        TextLine line = TextLine.layOut(primary, fallback, "b\u0301f\u0301", Kerning.NONE, Substitutions.NONE,
                MarkPositioning.GPOS, "latn", "dflt", _ -> {});
        assertEquals(2, line.runs().size());
        // Positions count from the start of the run.
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 0, 0, 0 }, { 0, 0, 0 }, { 4, 7, 1 } });
        assertEquals(Optional.empty(), line.glyphs().get(1).attachment());
        assertTrue(line.glyphs().get(1).isZeroWidthMark());
        assertEquals(2, line.glyphs().get(3).attachment().orElseThrow().base()); // counts from the start of the line

        // Each font has its own data.
        FontFallback withoutMarks = FontFallback.of(FontFaceTest.face(TextLineTest.tables()));
        TextLine mixed = TextLine.layOut(primary, withoutMarks, "bf", Kerning.NONE, Substitutions.NONE,
                MarkPositioning.GPOS, "latn", "dflt", _ -> {});
        assertEquals(List.of(MarkPositioning.GPOS, MarkPositioning.NONE),
                mixed.runs().stream().map(TextLine.Run::marks).toList());
    }

    /** Snapping moves glyphs on their own, but never by more than half a step. */
    @ParameterizedTest
    @EnumSource(Kerning.class)
    void marksAreSnappedLikeAnyGlyph(Kerning kerning) throws FontFormatException {
        ScaledFont font = new ScaledFont(font(MARK_GPOS).face(), 13);
        TextLine line = TextLine.layOut(font, TEXT, kerning, Substitutions.NONE, MarkPositioning.GPOS);
        SubpixelPositioning steps = new SubpixelPositioning(4, 1);
        for (PlacedTextLine.PlacedGlyph glyph : line.place(0.3, 0.3, steps).glyphs()) {
            assertEquals(steps.resolve(glyph.originX(), glyph.originY()), glyph.position());
            assertEquals(0.3 + font.scale() * glyph.glyph().originX(), glyph.originX(), 1e-9);
        }
    }

    // Helpers

    /** Creates a table with the marks as the first lookup, followed by the kerning. */
    private static byte[] gposWithKerning(byte[] lookup) {
        return table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("mark", feature(0))), offsets(MARKS, lookup));
    }

    private static Map<String, byte[]> tables(byte[] gpos) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos);
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 4, GdefTable.MARK, 0, 0, GdefTable.MARK));
        return tables;
    }

    private static ScaledFont font(byte[] gpos) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables(gpos)), 16); // one pixel per unit
    }

    private static TextLine layOut(byte[] gpos, String text, Kerning kerning, Substitutions substitutions)
            throws FontFormatException {
        return TextLine.layOut(font(gpos), text, kerning, substitutions, MarkPositioning.GPOS);
    }

    /** Returns the pen position, the origin and the vertical placement of each glyph. */
    private static List<List<Long>> positions(TextLine line) {
        return line.glyphs().stream()
                .map(glyph -> List.of(glyph.x(), glyph.originX(), (long) glyph.yPlacement())).toList();
    }

    private static void assertPositions(TextLine line, int[][] expected) {
        List<List<Long>> values = new ArrayList<>();
        for (int[] glyph : expected) {
            values.add(List.of((long) glyph[0], (long) glyph[1], (long) glyph[2]));
        }
        assertEquals(values, positions(line));
    }
}
