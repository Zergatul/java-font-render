package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.GposPositioning.Attachment;
import com.zergatul.font.ttf.MarkAttachment.Anchor;
import com.zergatul.font.ttf.MarkAttachment.Anchors;
import com.zergatul.font.ttf.MarkAttachmentTest.Base;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.gdef;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GposPositioningTest.sharedSubtable;
import static com.zergatul.font.ttf.GsubSubstitutionTest.assertError;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.extension;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.NO_ANCHOR;
import static com.zergatul.font.ttf.MarkAttachmentTest.attachments;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Marks that are attached to other marks, in lookups and in lines. See {@link MarkAttachmentTest} for those that are
 * attached to base glyphs. Unless a test says otherwise, glyphs 5 and 6 are the only marks of the lookups.
 */
class StackedMarkTest {

    private static final int SINGLE = 1;
    private static final int MARK_TO_BASE = 4;
    private static final int MARK_TO_MARK = 6;
    private static final int EXTENSION = 9;

    /** Attaches both marks to glyph 1. */
    private static final byte[] TO_BASE = lookup(MARK_TO_BASE, 0, attachments(1, 1,
            new int[][] { { 5, 0, 10, 20 }, { 6, 0, 10, 20 } }, new Base(1, new int[] { 100, 200 })));

    /** Glyph 5 has class 0 and glyph 6 has class 1. The earlier mark 6 has no anchor for class 0. */
    private static final byte[] TWO_CLASSES = attachments(1, 2,
            new int[][] { { 5, 0, 1, 2 }, { 6, 1, 3, 4 } },
            new Base(5, new int[] { 11, 52 }, new int[] { 13, 54 }),
            new Base(6, NO_ANCHOR, new int[] { 23, 64 }));

    private static final Anchors FIVE_ON_FIVE = anchors(11, 52, 1, 2, 0, 1);
    private static final Anchors SIX_ON_FIVE = anchors(13, 54, 3, 4, 1, 1);
    private static final Anchors SIX_ON_SIX = anchors(23, 64, 3, 4, 1, 1);

    // Matching

    @Test
    void marksAreAttachedToTheMarkBeforeThem() throws FontFormatException {
        GposPositioning marks = both(TO_BASE, lookup(MARK_TO_MARK, 0, TWO_CLASSES));
        assertTrue(marks.attachesMarks());
        assertTrue(marks.stacksMarks());
        Adjustments adjustments = marks.adjustments(new int[] { 1, 5, 5, 6, 6, 5, 1, 6 });
        Anchors base = anchors(100, 200, 10, 20, 0, 0);
        assertArrayEquals(new Attachment[] {
                null, new Attachment(0, base, 0),
                new Attachment(1, FIVE_ON_FIVE, 180), new Attachment(2, SIX_ON_FIVE, 180 + 50),
                new Attachment(3, SIX_ON_SIX, 180 + 2 * 50),
                new Attachment(0, base, 0), // no anchor for its class on the mark, so it stays on the base glyph
                null, new Attachment(6, base, 0) // not on the mark of another base glyph
        }, adjustments.attachments());
        assertEquals(180 + 3 * 50 + 10, adjustments.attachments()[4].yPlacement());
        assertEquals(BitSet.valueOf(new long[] { 0b10111110 }), adjustments.marks());
        assertEquals(0, marks.adjustments(new int[0]).attachments().length);
    }

    /** Without an attachment to a base glyph, the first mark is where the chain starts. */
    @Test
    void marksWithoutABaseGlyphCanStillBeStacked() throws FontFormatException {
        GposPositioning marks = both(TO_BASE, lookup(MARK_TO_MARK, 0, TWO_CLASSES));
        Attachment[] attachments = marks.adjustments(new int[] { 5, 5, 2, 5, 6 }).attachments();
        assertArrayEquals(new Attachment[] {
                null, new Attachment(0, FIVE_ON_FIVE, 0), null, null, new Attachment(3, SIX_ON_FIVE, 0) }, attachments);
    }

    /** The font decides with the order of its lookups, and an earlier attachment leaves nothing behind. */
    @Test
    void laterLookupsReplaceAttachments() throws FontFormatException {
        byte[] move = lookup(SINGLE, 0, shared(3, coverage(5, 6), 1000, 2000));
        GposPositioning stackedLast = both(TO_BASE, move, lookup(MARK_TO_MARK, 0, TWO_CLASSES));
        Adjustments adjustments = stackedLast.adjustments(new int[] { 1, 5, 6 });
        assertEquals(new Attachment(1, anchors(13, 54, 3, 4, 1, 2), 2180), adjustments.attachments()[2]);
        assertEquals(new ValueRecord(1000, 2000, 0), adjustments.positioning()[1]);
        assertEquals(ValueRecord.ZERO, adjustments.positioning()[2]);

        GposPositioning baseLast = both(lookup(MARK_TO_MARK, 0, TWO_CLASSES), move, TO_BASE);
        adjustments = baseLast.adjustments(new int[] { 1, 5, 6 });
        assertEquals(new Attachment(0, anchors(100, 200, 10, 20, 0, 2), 0), adjustments.attachments()[2]);
        assertEquals(ValueRecord.ZERO, adjustments.positioning()[2]);
    }

    /**
     * The flags select the marks that are attached. On the way to the mark before, only those of another class or set
     * are skipped, but never a base glyph or ligature. The text has the marks 5 6 5 6, and then another 5 after a glyph
     * that some flags ignore.
     */
    @ParameterizedTest
    @CsvSource({
            "0x00, 3, '-1 1 2 3 -1'", "0x02, 3, '-1 1 2 3 -1'", "0x04, 4, '-1 1 2 3 -1'", "0x08, 3, '-1 -1 -1 -1 -1'",
            "0x100, 3, '-1 -1 1 -1 -1'", "0x200, 3, '-1 -1 -1 2 -1'", "0x10, 3, '-1 -1 -1 2 -1'",
            "0x10E, 3, '-1 -1 -1 -1 -1'", "0x106, 3, '-1 -1 1 -1 -1'", "0x106, 4, '-1 -1 1 -1 -1'" })
    void flagsSelectBothMarks(String flags, int separator, String expected) throws FontFormatException {
        byte[] subtable = attachments(1, 1, new int[][] { { 5, 0, 0, 0 }, { 6, 0, 0, 0 } },
                new Base(5, new int[] { 1, 1 }), new Base(6, new int[] { 2, 2 }));
        GposPositioning marks = stacked(lookup(MARK_TO_MARK, Integer.decode(flags), 1, subtable));
        Attachment[] attachments = marks.adjustments(new int[] { 1, 5, 6, 5, 6, separator, 5 }).attachments();
        List<String> actual = new ArrayList<>();
        for (int i : new int[] { 1, 2, 3, 4, 6 }) {
            actual.add(Integer.toString(attachments[i] == null ? -1 : attachments[i].base()));
        }
        assertEquals(expected, String.join(" ", actual));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3 })
    void readsAllAnchorFormats(int format) throws FontFormatException {
        GposPositioning marks = stacked(lookup(MARK_TO_MARK, 0, attachments(
                format, 1, new int[][] { { 6, 0, 0x7FFF, -5 } }, new Base(5, new int[] { -0x8000, 7 }))));
        assertEquals(new Attachment(0, anchors(-0x8000, 7, 0x7FFF, -5, 0, 0), 0),
                marks.adjustments(new int[] { 5, 6 }).attachments()[1]);
    }

    @Test
    void firstSubtableWithBothAnchorsApplies() throws FontFormatException {
        GposPositioning marks = stacked(lookup(EXTENSION, 0,
                extension(MARK_TO_MARK, simple(6, 0, 0, 5, 1, 1)), // other marks
                extension(MARK_TO_MARK, TWO_CLASSES), // no anchor
                extension(MARK_TO_MARK, simple(5, 10, 20, 5, 1, 1)),
                extension(MARK_TO_MARK, simple(5, 10, 20, 6, 30, 40)),
                extension(MARK_TO_MARK, simple(5, 1, 1, 6, 1, 1))));
        assertEquals(new Attachment(0, new Anchors(new Anchor(30, 40), new Anchor(10, 20), 0, 0, 3, true), 0),
                marks.adjustments(new int[] { 6, 5 }).attachments()[1]);
    }

    /** Marks of different components are next to each other after a ligature, but do not belong together. */
    @Test
    void marksOfTheSameComponentAreStacked() throws FontFormatException {
        GposPositioning marks = stacked(lookup(MARK_TO_MARK, 0, TWO_CLASSES));
        LigaturePart none = LigaturePart.NONE;
        LigaturePart ligature = new LigaturePart(1, 0);
        LigaturePart first = new LigaturePart(1, 1);
        LigaturePart second = new LigaturePart(1, 2);
        LigaturePart other = new LigaturePart(2, 1);
        Map<List<LigaturePart>, Boolean> expected = Map.of(
                List.of(none, none), true, List.of(first, first), true, List.of(first, second), false,
                List.of(first, none), false, List.of(none, first), false, List.of(first, other), false,
                List.of(ligature, none), true, List.of(other, ligature), true, List.of(ligature, first), false);
        for (var entry : expected.entrySet()) {
            Attachment[] attachments = marks.adjustments(
                    new int[] { 5, 5 }, new BitSet(), entry.getKey(), _ -> {}).attachments();
            assertEquals(entry.getValue(), attachments[1] != null, entry.getKey().toString());
        }
    }

    // Selection

    @Test
    void doesNotDependOnOtherFeatures() throws FontFormatException {
        byte[] malformed = words(9);
        byte[] stacking = lookup(MARK_TO_MARK, 0, TWO_CLASSES);
        for (boolean isStackingValid : new boolean[] { true, false }) {
            LayoutTable gpos = LayoutTable.read(new FontReader(table(
                    list(script("latn", langSys(NONE, 0, 1, 2))),
                    list(tagged("kern", feature(0)), tagged("mark", feature(1)), tagged("mkmk", feature(2))),
                    offsets(lookup(2, 0, malformed), isStackingValid ? lookup(MARK_TO_BASE, 0, malformed) : TO_BASE,
                            isStackingValid ? stacking : lookup(MARK_TO_MARK, 0, malformed)))));
            if (isStackingValid) {
                assertThrows(FontFormatException.class, () -> readMarks(gpos));
                assertTrue(readStacked(gpos).isPresent());
            } else {
                assertFalse(readMarks(gpos).orElseThrow().stacksMarks());
                assertThrows(FontFormatException.class, () -> readStacked(gpos));
            }
        }
    }

    /** Such a lookup does not matter as long as only base glyphs are requested, even if it is malformed. */
    @Test
    void theOtherFeatureForMarksCanStackThemToo() throws FontFormatException {
        LayoutTable gpos = LayoutTable.read(new FontReader(features("mark", new int[] { 0, 1 },
                TO_BASE, lookup(MARK_TO_MARK, 0, TWO_CLASSES))));
        assertEquals(0, readMarks(gpos).orElseThrow().adjustments(new int[] { 1, 5, 5 }).attachments()[2].base());
        GposPositioning stacked = readStacked(gpos).orElseThrow();
        assertNull(stacked.adjustments(new int[] { 1, 5 }).attachments()[1]);
        assertEquals(1, stacked.adjustments(new int[] { 1, 5, 5 }).attachments()[2].base());

        LayoutTable malformed = LayoutTable.read(new FontReader(features("mark", new int[] { 0, 1 },
                TO_BASE, lookup(MARK_TO_MARK, 0, words(9)))));
        assertTrue(readMarks(malformed).isPresent());
        assertThrows(FontFormatException.class, () -> readStacked(malformed));
    }

    @Test
    void fontsWithoutUsableAttachmentsHaveNone() throws FontFormatException {
        byte[] withoutMarks = attachments(1, 1, new int[0][], new Base(5, new int[] { 1, 1 }));
        byte[] withoutBases = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } });
        for (byte[] lookup : List.of(
                lookup(MARK_TO_MARK, 0), lookup(EXTENSION, 0), lookup(MARK_TO_MARK, 0, withoutMarks, withoutBases),
                TO_BASE, lookup(SINGLE, 0, shared(4, coverage(5), 10)))) {
            assertEquals(Optional.empty(), readStacked(LayoutTable.read(new FontReader(
                    features("mkmk", new int[] { 0 }, lookup)))));
        }
        assertEquals(Optional.empty(), readStacked(LayoutTable.read(new FontReader(
                features("kern", new int[] { 0 }, lookup(MARK_TO_MARK, 0, TWO_CLASSES))))));
    }

    /** The anchors on both sides belong to marks, and add up with those of the other feature. */
    @Test
    void withoutClassesAllGlyphsWithMarkAnchorsAreMarks() throws FontFormatException {
        LayoutTable gpos = marksAndStacks(lookup(MARK_TO_BASE, 0, simple(5, 10, 20, 1, 30, 40)),
                lookup(MARK_TO_MARK, 0, simple(6, 1, 2, 7, 3, 4)));
        Optional<GposPositioning> marks = GposPositioning.readMarks(gpos, Optional.empty(), "latn", "dflt");
        Optional<GposPositioning> stacked = GposPositioning.readStackedMarks(gpos, Optional.empty(), "latn", "dflt");
        int[] glyphs = { 1, 7, 6, 5, 8 };
        assertEquals(bits(3), marks.orElseThrow().adjustments(glyphs).marks());
        assertEquals(bits(1, 2), stacked.orElseThrow().adjustments(glyphs).marks());
        for (var combined : List.of(
                GposPositioning.combine(marks, stacked), GposPositioning.combine(stacked, marks))) {
            Adjustments adjustments = combined.orElseThrow().adjustments(glyphs);
            assertEquals(bits(1, 2, 3), adjustments.marks());
            assertEquals(1, adjustments.attachments()[2].base());
            assertEquals(0, adjustments.attachments()[3].base()); // no longer separated from it
        }
    }

    // Malformed data and limits

    @Test
    void rejectsMalformedSubtables() {
        assertInvalid("unsupported mark attachment format 2", patched(0, 2));
        assertInvalid("offset 11 of mark coverage points into the header", patched(2, 11));
        assertInvalid("class 1 of mark 1 is out of range", patched(6, 1));
        int markArray = ByteBuffer.wrap(TWO_CLASSES).getShort(8);
        int baseArray = ByteBuffer.wrap(TWO_CLASSES).getShort(10);
        assertInvalid("2 marks are covered, but there are only 1", patched(markArray, 1));
        assertInvalid("2 base glyphs are covered, but there are only 1", patched(baseArray, 1));
        assertInvalid("offset 0 of anchor points into the header", patched(markArray + 4, 0));
        assertInvalid("offset 3 of anchor points into the header", patched(baseArray + 2, 3));
        assertError("mark glyph sets: mark glyph set 7 is out of range",
                () -> stacked(lookup(MARK_TO_MARK, 0x10, 7, TWO_CLASSES)));
    }

    @Test
    void rejectsTruncatedData() throws FontFormatException {
        for (byte[] lookup : List.of(
                lookup(MARK_TO_MARK, 0, TWO_CLASSES), lookup(EXTENSION, 0, extension(MARK_TO_MARK, TWO_CLASSES)))) {
            byte[] gpos = features("mkmk", new int[] { 0 }, lookup);
            assertTrue(readStacked(LayoutTable.read(new FontReader(gpos))).isPresent());
            for (int length = 0; length < gpos.length; length++) {
                byte[] truncated = Arrays.copyOf(gpos, length);
                assertThrows(FontFormatException.class,
                        () -> readStacked(LayoutTable.read(new FontReader(truncated))), "length " + length);
            }
        }
    }

    @Test
    void limitsTheAmountOfData() throws FontFormatException {
        int limit = GposPositioning.MAX_SUBTABLES;
        byte[] small = simple(5, 0, 0, 5, 1, 1);
        assertTrue(readStacked(repeated(limit, small)).isPresent());
        assertError("mkmk feature has more than " + limit + " subtables",
                () -> readStacked(repeated(limit + 1, small)));
        Base[] bases = new Base[2000];
        Arrays.setAll(bases, i -> new Base(i, new int[] { i, i }));
        byte[] large = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } }, bases);
        assertError("mkmk feature has more than " + GposPositioning.MAX_BYTES + " bytes",
                () -> readStacked(repeated(1500, large)));
    }

    /** Neither a long chain nor many skipped marks in between can take quadratic time or overflow the stack. */
    @Test
    void longRunsTakeLinearTime() throws FontFormatException {
        int count = 500_000;
        int[] chain = new int[count];
        Arrays.fill(chain, 5);
        chain[0] = 1;
        GposPositioning marks = both(TO_BASE, lookup(MARK_TO_MARK, 0, TWO_CLASSES));
        Adjustments adjustments = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> marks.adjustments(chain));
        assertEquals(count - 2, adjustments.attachments()[count - 1].base());
        assertEquals(180 + 50L * (count - 2), adjustments.attachments()[count - 1].yPlacement());

        int[] skipping = new int[count];
        Arrays.fill(skipping, 6);
        for (int i : new int[] { 0, count / 2, count - 1 }) {
            skipping[i] = 5; // the only marks that the lookup does not skip
        }
        GposPositioning filtered = stacked(lookup(MARK_TO_MARK, 0x100, TWO_CLASSES));
        Attachment[] attachments = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> filtered.adjustments(skipping)).attachments();
        assertEquals(0, attachments[count / 2].base());
        assertEquals(count / 2, attachments[count - 1].base());
        assertEquals(2, Arrays.stream(attachments).filter(attachment -> attachment != null).count());
    }

    // Lines, with the glyphs of the font in TextLineTest

    private static final int BOX = 1; // "b", 1,0 to 5,8, advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int ACCENT = 4; // U+0301, -4,9 to -1,11, advance 0
    private static final int WIDE = 6; // "f", advance 4
    private static final int DOT = 7; // ".", without an area, advance 2. It is a mark here.

    /** Attaches the accent and the dot to the box, with their origins at 5, -1 and 3, 1. */
    private static final byte[] LINE_MARKS = lookup(MARK_TO_BASE, 0, attachments(1, 1,
            new int[][] { { ACCENT, 0, -2, 9 }, { DOT, 0, 0, 7 } }, new Base(BOX, new int[] { 3, 8 })));

    /** Moves both marks by 1, 3 from the accent, and by -2, 5 from the dot. */
    private static final byte[] LINE_STACKS = lookup(MARK_TO_MARK, 0, attachments(1, 1,
            new int[][] { { ACCENT, 0, -2, 9 }, { DOT, 0, -2, 9 } },
            new Base(ACCENT, new int[] { -1, 12 }), new Base(DOT, new int[] { -4, 14 })));

    private static final byte[] LINE_GPOS = gpos(LINE_MARKS, LINE_STACKS);

    @Test
    void marksAreStackedOnlyOnRequest() throws FontFormatException {
        ScaledFont font = font(tables(LINE_GPOS));
        String text = "b\u0301\u0301.\u0301b";
        TextLine base = layOut(font, text, MarkPositioning.GPOS);
        assertPositions(base, new int[][] {
                { 0, 0, 0 }, { 6, 5, -1 }, { 6, 5, -1 }, { 6, 3, 1 }, { 6, 5, -1 }, { 6, 6, 0 } });
        assertEquals(MarkPositioning.GPOS, base.runs().getFirst().marks());
        assertTrue(TextLine.layOut(font, text).glyphs().stream().allMatch(glyph -> glyph.attachment().isEmpty()));

        TextLine line = layOut(font, text, MarkPositioning.GPOS_STACKED);
        assertPositions(line, new int[][] {
                { 0, 0, 0 }, { 6, 5, -1 }, { 6, 6, 2 }, { 6, 7, 5 }, { 6, 5, 10 }, { 6, 6, 0 } });
        assertEquals(MarkPositioning.GPOS_STACKED, line.runs().getFirst().marks());
        assertEquals(base.advanceWidth(), line.advanceWidth());
        assertEquals(Optional.of(new MarkAttachment(3, anchors(-4, 14, -2, 9, 0, 1), -1, 10)),
                line.glyphs().get(4).attachment());
        assertTrue(line.glyphs().get(3).isZeroWidthMark());
        // The accent at the top goes from 1, 19 to 4, 21.
        assertEquals(Optional.of(new PixelBounds(1, -21, 11, 0)),
                line.place(0, 0, GlyphPositioning.UNRESTRICTED).inkBounds());
    }

    /** Whatever is missing or malformed, the other part still applies. */
    @Test
    void eachFeatureWorksWithoutTheOtherOne() throws FontFormatException {
        String text = "b\u0301\u0301";
        int[][] base = { { 0, 0, 0 }, { 6, 5, -1 }, { 6, 5, -1 } };
        for (byte[] gpos : List.of(features("mark", new int[] { 0 }, LINE_MARKS),
                gpos(LINE_MARKS, lookup(MARK_TO_MARK, 0, words(9))),
                gpos(LINE_MARKS, lookup(MARK_TO_MARK, 0x10, 3, TWO_CLASSES)))) {
            TextLine line = layOut(font(tables(gpos)), text, MarkPositioning.GPOS_STACKED);
            assertPositions(line, base);
            assertEquals(MarkPositioning.GPOS, line.runs().getFirst().marks());
        }
        for (byte[] gpos : List.of(features("mkmk", new int[] { 0 }, LINE_STACKS),
                gpos(lookup(MARK_TO_BASE, 0, words(9)), LINE_STACKS))) {
            TextLine line = layOut(font(tables(gpos)), text, MarkPositioning.GPOS_STACKED);
            assertPositions(line, new int[][] { { 0, 0, 0 }, { 6, 6, 0 }, { 6, 7, 3 } });
            assertEquals(MarkPositioning.GPOS_STACKED, line.runs().getFirst().marks());
            assertEquals(MarkPositioning.NONE,
                    layOut(font(tables(gpos)), text, MarkPositioning.GPOS).runs().getFirst().marks());
        }
    }

    /** With no GDEF, the anchors identify the marks for both positioning and the IgnoreMarks flag. */
    @Test
    void kerningSkipsMarksIdentifiedByAnchors() throws FontFormatException {
        byte[] pair = lookup(2, LayoutTable.Lookup.IGNORE_MARKS,
                GposKerningTest.glyphPairs(4, 0, coverage(BOX), words(1, WIDE, -2)));
        byte[] gpos = table(list(script("latn", langSys(NONE, 0, 1, 2))),
                list(tagged("kern", feature(0)), tagged("mark", feature(1)), tagged("mkmk", feature(2))),
                offsets(pair, LINE_MARKS, LINE_STACKS));
        Map<String, byte[]> tables = tables(gpos);
        tables.remove("GDEF");
        ScaledFont font = font(tables);
        String text = "b\u0301\u0301f";
        assertEquals(0, TextLine.layOut(font, text, Kerning.GPOS).glyphs().getFirst().kerning());
        for (MarkPositioning mode : List.of(MarkPositioning.GPOS, MarkPositioning.GPOS_STACKED)) {
            TextLine line = TextLine.layOut(font, text, Kerning.GPOS, Substitutions.NONE, mode);
            assertEquals(-2, line.glyphs().getFirst().kerning());
            assertEquals(4, line.glyphs().getLast().originX());
            assertEquals(5, line.glyphs().get(1).originX());
            assertEquals(mode == MarkPositioning.GPOS ? 5 : 6, line.glyphs().get(2).originX());
        }
    }

    /** Kerning moves the pen in any case. It moves a chain only together with its base glyph. */
    @Test
    void chainsFollowTheirBaseGlyph() throws FontFormatException {
        byte[] first = lookup(SINGLE, 0, shared(7, coverage(BOX), 10, 20, 30));
        byte[] last = lookup(SINGLE, 0, shared(3, coverage(ACCENT), 100, 200));
        byte[] gpos = table(list(script("latn", langSys(NONE, 0, 1, 2))),
                list(tagged("kern", feature(0, 3)), tagged("mark", feature(1)), tagged("mkmk", feature(2))),
                offsets(first, LINE_MARKS, LINE_STACKS, last));
        TextLine line = TextLine.layOut(font(tables(gpos)), "b\u0301..", Kerning.GPOS, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED);
        // The last lookup moves the first mark. The ones on top of it only follow it in the direction of the line.
        assertPositions(line, new int[][] { { 0, 10, 20 }, { 36, 115, 219 }, { 36, 116, 22 }, { 36, 114, 27 } });

        Map<String, byte[]> tables = tables(LINE_GPOS);
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, BOX, WIDE, -2, ACCENT, ACCENT, -50)));
        line = TextLine.layOut(font(tables), "b\u0301\u0301f", Kerning.LEGACY, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 4, 5, -1 }, { 4, 6, 2 }, { 4, 4, 0 } });
    }

    /** Without stacking the marks inside of a ligature, those of different characters would end up in one place. */
    @Test
    void ligaturesKeepTheMarksOfTheirCharactersApart() throws FontFormatException {
        Map<String, byte[]> tables = tables(LINE_GPOS);
        tables.put("GSUB", GsubSubstitutionTest.gsub(
                lookup(4, 8, GsubSubstitutionTest.ligatures(new int[] { BOX, HOOK, HOOK, HOOK }))));
        TextLine line = TextLine.layOut(font(tables), "j\u0301\u0301j\u0301.j\u0301\u0301", Kerning.NONE,
                Substitutions.STANDARD, MarkPositioning.GPOS_STACKED);
        // The first mark of each character is attached to the ligature, which is a base glyph here.
        List<Integer> bases = line.glyphs().stream()
                .map(glyph -> glyph.attachment().map(MarkAttachment::base).orElse(-1)).toList();
        assertEquals(List.of(-1, 0, 1, 0, 3, 0, 5), bases);
    }

    @Test
    void expandedMarksAreStacked() throws FontFormatException {
        Map<String, byte[]> tables = tables(LINE_GPOS);
        tables.put("GSUB", GsubSubstitutionTest.gsub(
                lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { DOT, ACCENT, ACCENT }))));
        TextLine line = TextLine.layOut(font(tables), "b.", Kerning.NONE, Substitutions.STANDARD,
                MarkPositioning.GPOS_STACKED);
        assertPositions(line, new int[][] { { 0, 0, 0 }, { 6, 5, -1 }, { 6, 6, 2 } });
    }

    @Test
    void marksAreNotStackedAcrossFonts() throws FontFormatException {
        Map<String, byte[]> tables = tables(LINE_GPOS);
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 0x301, ACCENT } }));
        FontFallback fallback = FontFallback.of(font(tables(LINE_GPOS)).face());
        TextLine line = TextLine.layOut(font(tables), fallback, "b\u0301\u0301..\u0301", Kerning.NONE,
                Substitutions.NONE, MarkPositioning.GPOS_STACKED, "latn", "dflt", _ -> {});
        assertEquals(3, line.runs().size());
        // The fallback starts a chain of its own, whose first mark stays at the pen.
        assertPositions(line, new int[][] {
                { 0, 0, 0 }, { 6, 5, -1 }, { 6, 6, 2 }, { 0, 0, 0 }, { 0, -2, 5 }, { 0, 0, 0 } });
        assertEquals(3, line.glyphs().get(4).attachment().orElseThrow().base());

        // Each font only has what it supports.
        FontFallback baseOnly = FontFallback.of(font(tables(features("mark", new int[] { 0 }, LINE_MARKS))).face());
        line = TextLine.layOut(font(tables), baseOnly, "b\u0301.", Kerning.NONE, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED, "latn", "dflt", _ -> {});
        assertEquals(List.of(MarkPositioning.GPOS_STACKED, MarkPositioning.GPOS),
                line.runs().stream().map(TextLine.Run::marks).toList());
    }

    @Test
    void longChainsOfMarksAreLaidOut() throws FontFormatException {
        int count = 100_000;
        TextLine line = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> layOut(
                font(tables(LINE_GPOS)), "b" + "\u0301".repeat(count), MarkPositioning.GPOS_STACKED));
        TextLine.LineGlyph last = line.glyphs().getLast();
        assertEquals(List.of(count + 4L, 3L * count - 4), List.of(last.originX(), (long) last.yPlacement()));

        byte[] extreme = gpos(LINE_MARKS, lookup(MARK_TO_MARK, 0, simple(ACCENT, 0, -0x8000, ACCENT, 0, 0x7FFF)));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> layOut(
                font(tables(extreme)), "b" + "\u0301".repeat(0x8002), MarkPositioning.GPOS_STACKED));
        assertEquals("Cannot represent the position of a mark", e.getMessage());
    }

    // Helpers

    private static Anchors anchors(int baseX, int baseY, int markX, int markY, int markClass, int lookup) {
        return new Anchors(new Anchor(baseX, baseY), new Anchor(markX, markY), markClass, lookup, 0, false);
    }

    private static BitSet bits(int... indexes) {
        BitSet bits = new BitSet();
        Arrays.stream(indexes).forEach(bits::set);
        return bits;
    }

    /** Creates a table where each of both features for marks has one lookup. */
    private static byte[] gpos(byte[] marks, byte[] stacks) {
        return table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(0)), tagged("mkmk", feature(1))), offsets(marks, stacks));
    }

    private static LayoutTable marksAndStacks(byte[] marks, byte[] stacks) throws FontFormatException {
        return LayoutTable.read(new FontReader(gpos(marks, stacks)));
    }

    /** Reads both features, which share all of the lookups. */
    private static GposPositioning both(byte[]... lookups) throws FontFormatException {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        LayoutTable gpos = LayoutTable.read(new FontReader(table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(indexes)), tagged("mkmk", feature(indexes))), offsets(lookups))));
        return GposPositioning.combine(readMarks(gpos), readStacked(gpos)).orElseThrow();
    }

    private static GposPositioning stacked(byte[] lookup) throws FontFormatException {
        return readStacked(LayoutTable.read(new FontReader(features("mkmk", new int[] { 0 }, lookup)))).orElseThrow();
    }

    private static LayoutTable repeated(int count, byte[] subtable) throws FontFormatException {
        return LayoutTable.read(new FontReader(
                features("mkmk", new int[] { 0 }, sharedSubtable(MARK_TO_MARK, count, subtable))));
    }

    private static Optional<GposPositioning> readMarks(LayoutTable gpos) throws FontFormatException {
        return GposPositioning.readMarks(gpos, classes(), "latn", "dflt");
    }

    private static Optional<GposPositioning> readStacked(LayoutTable gpos) throws FontFormatException {
        return GposPositioning.readStackedMarks(gpos, classes(), "latn", "dflt");
    }

    private static Optional<GdefTable> classes() throws FontFormatException {
        return Optional.of(GdefTable.read(new FontReader(gdef())));
    }

    private static byte[] patched(int offset, int value) {
        return ByteBuffer.wrap(TWO_CLASSES.clone()).putShort(offset, (short) value).array();
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> stacked(lookup(MARK_TO_MARK, 0, subtable))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static Map<String, byte[]> tables(byte[] gpos) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos);
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 4, GdefTable.MARK, 0, 0, GdefTable.MARK));
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }

    private static TextLine layOut(ScaledFont font, String text, MarkPositioning marks) throws FontFormatException {
        return TextLine.layOut(font, text, Kerning.NONE, Substitutions.NONE, marks);
    }

    /** Checks the pen position, the origin and the vertical placement of each glyph. */
    private static void assertPositions(TextLine line, int[][] expected) {
        assertEquals(Arrays.stream(expected).map(Arrays::toString).toList(), line.glyphs().stream()
                .map(glyph -> "[" + glyph.x() + ", " + glyph.originX() + ", " + glyph.yPlacement() + "]").toList());
    }
}
