package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.GposPositioning.Attachment;
import com.zergatul.font.ttf.MarkAttachment.Anchor;
import com.zergatul.font.ttf.MarkAttachment.Anchors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.gdef;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GsubSubstitutionTest.assertError;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.extension;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Attachments in {@code GPOS}. See {@link MarkedTextTest} for the positions in a line. Unless a test says otherwise, 5
 * and 6 are the only marks, see {@link GposKerningTest#gdef}.
 */
class MarkAttachmentTest {

    private static final int SINGLE = 1;
    private static final int PAIR = 2;
    private static final int MARK_TO_BASE = 4;
    private static final int MARK_TO_MARK = 6;
    private static final int EXTENSION = 9;

    /** Stands for an anchor that a base glyph does not have. */
    static final int[] NO_ANCHOR = {};

    /** Glyph 5 has class 0 and glyph 6 has class 1. The base glyph 2 has no anchor for class 0. */
    private static final byte[] TWO_CLASSES = attachments(1, 2,
            new int[][] { { 5, 0, 10, 20 }, { 6, 1, -3, 4 } },
            new Base(1, new int[] { 100, 200 }, new int[] { 7, -8 }),
            new Base(2, NO_ANCHOR, new int[] { 50, 60 }));

    private static final Anchor MARK = new Anchor(10, 20); // of glyph 5 in the subtable above

    // Matching

    @Test
    void classesSelectTheAnchorOfTheClosestBaseGlyph() throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_BASE, 0, TWO_CLASSES));
        assertTrue(marks.attachesMarks());
        Adjustments adjustments = marks.adjustments(new int[] { 5, 1, 5, 6, 6, 2, 6, 5, 3, 5 });
        Anchors first = new Anchors(new Anchor(100, 200), MARK, 0, 0, 0, false);
        Anchors second = new Anchors(new Anchor(7, -8), new Anchor(-3, 4), 1, 0, 0, false);
        assertArrayEquals(new Attachment[] {
                null, null, new Attachment(1, first, 0), new Attachment(1, second, 0), new Attachment(1, second, 0),
                null,
                new Attachment(5, new Anchors(new Anchor(50, 60), new Anchor(-3, 4), 1, 0, 0, false), 0),
                null, // no anchor for the class
                null, null }, adjustments.attachments()); // glyph 3 is not covered, and hides those before it
        assertEquals(BitSet.valueOf(new long[] { 0b1011011101 }), adjustments.marks());
        assertTrue(Arrays.stream(adjustments.positioning()).allMatch(ValueRecord.ZERO::equals));
        assertEquals(0, marks.adjustments(new int[0]).attachments().length);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3 })
    void readsAllAnchorFormats(int format) throws FontFormatException {
        byte[] subtable = attachments(format, 1, new int[][] { { 5, 0, 10, 20 } },
                new Base(1, new int[] { -0x8000, 0x7FFF }));
        assertAttached(marks(lookup(MARK_TO_BASE, 0, subtable)), new int[] { 1, 5 }, 1, 0,
                new Anchors(new Anchor(-0x8000, 0x7FFF), MARK, 0, 0, 0, false));
    }

    /** A pair without an anchor does not hide the later subtables, unlike a value of zero in other lookups. */
    @Test
    void firstSubtableWithBothAnchorsApplies() throws FontFormatException {
        GposPositioning marks = marks(lookup(EXTENSION, 0,
                extension(MARK_TO_BASE, simple(6, 0, 0, 1, 1, 1)), // another mark
                extension(MARK_TO_BASE, TWO_CLASSES), // no anchor
                extension(MARK_TO_BASE, simple(5, 10, 20, 1, 1, 1)), // another base glyph
                extension(MARK_TO_BASE, simple(5, 10, 20, 2, 30, 40)),
                extension(MARK_TO_BASE, simple(5, 1, 1, 2, 1, 1))));
        assertAttached(marks, new int[] { 2, 5 }, 1, 0,
                new Anchors(new Anchor(30, 40), MARK, 0, 0, 3, true));
    }

    @Test
    void laterLookupsReplaceAttachments() throws FontFormatException {
        GposPositioning marks = marks(
                lookup(SINGLE, 0, shared(7, coverage(1, 5), 1, 2, 3)),
                lookup(MARK_TO_BASE, 0, simple(5, 1, 1, 1, 1, 1)),
                lookup(MARK_TO_BASE, 0, simple(5, 10, 20, 1, 30, 40), simple(5, 0, 0, 2, 0, 0)),
                lookup(MARK_TO_BASE, 0, simple(5, 1, 1, 2, 1, 1)), // has no anchor for the base glyph
                lookup(SINGLE, 0, shared(7, coverage(5), 100, 200, 300)));
        Adjustments adjustments = marks.adjustments(new int[] { 1, 5, 5 });
        Attachment attachment = new Attachment(0, new Anchors(new Anchor(30, 40), MARK, 0, 2, 0, false), 2);
        assertArrayEquals(new Attachment[] { null, attachment, attachment }, adjustments.attachments());
        // The attachment also replaces the placement before it. Marks have no advance at all.
        ValueRecord after = new ValueRecord(100, 200, 0);
        assertArrayEquals(new ValueRecord[] { new ValueRecord(1, 2, 3), after, after }, adjustments.positioning());
    }

    /** The flags only select the marks. Finding the base glyph skips all marks but nothing else. */
    @ParameterizedTest
    @CsvSource({
            "0x00, 5 6", "0x02, 5 6", "0x04, 5 6", "0x08, ''", "0x100, 5", "0x200, 6", "0x10, 6" })
    void flagsSelectTheMarks(String flags, String attached) throws FontFormatException {
        byte[] subtable = attachments(1, 1, new int[][] { { 5, 0, 0, 0 }, { 6, 0, 0, 0 } },
                new Base(3, new int[] { 1, 1 }), new Base(4, new int[] { 2, 2 }));
        GposPositioning marks = marks(lookup(MARK_TO_BASE, Integer.decode(flags), 1, subtable));
        for (int base : new int[] { 3, 4 }) { // classified as a base glyph and as a ligature
            Adjustments adjustments = marks.adjustments(new int[] { 1, base, 5, 6, 5, 6 });
            for (int i = 2; i < 6; i++) {
                boolean isAttached = attached.contains(i % 2 == 0 ? "5" : "6");
                assertEquals(isAttached ? Optional.of(1) : Optional.empty(),
                        Optional.ofNullable(adjustments.attachments()[i]).map(Attachment::base));
                assertTrue(adjustments.marks().get(i));
            }
        }
    }

    @Test
    void withoutClassesAllGlyphsWithMarkAnchorsAreMarks() throws FontFormatException {
        for (Optional<GdefTable> gdef : List.of(
                Optional.<GdefTable>empty(), Optional.of(GdefTable.read(new FontReader(words(1, 0, 0, 0, 0, 0)))))) {
            GposPositioning marks = tryRead(features("mark", new int[] { 0, 1 },
                    lookup(MARK_TO_BASE, 0, simple(5, 10, 20, 1, 30, 40)),
                    lookup(MARK_TO_BASE, 0, simple(7, 10, 20, 2, 30, 40))), gdef).orElseThrow();
            Adjustments adjustments = marks.adjustments(new int[] { 1, 7, 5, 6, 5 });
            assertEquals(BitSet.valueOf(new long[] { 0b10110 }), adjustments.marks());
            assertEquals(0, adjustments.attachments()[2].base());
            assertNull(adjustments.attachments()[4]); // because glyph 6 is not a mark here
        }
    }

    /** The classes decide what has a width and what can be a base glyph, but not what can be attached. */
    @Test
    void glyphsOfOtherClassesCanBeAttachedToEachOther() throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_BASE, 0, simple(1, 10, 20, 1, 30, 40)));
        Adjustments adjustments = marks.adjustments(new int[] { 1, 1, 5, 1 });
        Anchors anchors = new Anchors(new Anchor(30, 40), MARK, 0, 0, 0, false);
        assertArrayEquals(new Attachment[] {
                null, new Attachment(0, anchors, 0), null, new Attachment(1, anchors, 20)
        }, adjustments.attachments());
        assertEquals(BitSet.valueOf(new long[] { 0b100 }), adjustments.marks());
    }

    /** The parts of an expanded glyph belong together, unless a mark is between them. */
    @Test
    void marksBelongToTheFirstPartOfAnExpansionWithoutOtherAnchors() throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_BASE, 0, TWO_CLASSES));
        BitSet continuations = BitSet.valueOf(new long[] { 0b110 });
        int[][] expected = { // glyphs and the base of the last one
                { 1, 3, 3, 5, 0 }, { 1, 1, 3, 5, 1 }, { 1, 1, 1, 5, 2 }, { 3, 3, 3, 5, -1 },
                { 1, 3, 2, 5, -1 }, // the closest part with any anchors
                { 1, 5, 3, 5, -1 }, { 1, 5, 1, 5, 2 } };
        for (int[] test : expected) {
            Attachment actual = marks.adjustments(Arrays.copyOf(test, 4), continuations, _ -> {}).attachments()[3];
            assertEquals(test[4], actual == null ? -1 : actual.base(), Arrays.toString(test));
        }
        assertNull(marks.adjustments(new int[] { 1, 3, 3, 5 }).attachments()[3]); // from different characters
    }

    // Selection

    @Test
    void doesNotDependOnOtherFeatures() throws FontFormatException {
        byte[] malformed = lookup(MARK_TO_BASE, 0, words(9));
        byte[] gpos = table(
                list(script("latn", langSys(NONE, 0, 1, 2, 3), tagged("DEU ", langSys(NONE, 0, 2, 3)))),
                list(tagged("kern", feature(0)), tagged("mark", feature(1)), tagged("mkmk", feature(2)),
                        tagged("smcp", feature(3))),
                offsets(lookup(PAIR, 0, words(9)), lookup(MARK_TO_BASE, 0, TWO_CLASSES), malformed, malformed));
        LayoutTable table = LayoutTable.read(new FontReader(gpos));
        Optional<GdefTable> gdef = Optional.of(GdefTable.read(new FontReader(gdef())));
        assertTrue(GposPositioning.readMarks(table, gdef, "latn", "dflt").isPresent());
        assertEquals(Optional.empty(), GposPositioning.readMarks(table, gdef, "latn", "DEU "));
        assertThrows(FontFormatException.class, () -> GposPositioning.readKerning(table, gdef, "latn", "dflt"));
        // Other features ignore the type like any unsupported one.
        assertEquals(Optional.empty(), GposPositioning.readFeatures(
                table, gdef, "latn", "dflt", Substitutions.NONE.withLowercaseSmallCaps(true)));
    }

    @Test
    void fontsWithoutUsableAttachmentsHaveNone() throws FontFormatException {
        byte[] withoutMarks = attachments(1, 1, new int[0][], new Base(1, new int[] { 1, 1 }));
        byte[] withoutBases = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } });
        byte[] single = shared(4, coverage(5), 10);
        for (byte[] lookup : List.of(
                lookup(MARK_TO_BASE, 0), lookup(EXTENSION, 0), lookup(MARK_TO_BASE, 0, withoutMarks, withoutBases),
                lookup(MARK_TO_MARK, 0, words(9)), lookup(SINGLE, 0, single))) {
            assertEquals(Optional.empty(), tryRead(features("mark", new int[] { 0 }, lookup), Optional.empty()));
        }
        assertEquals(Optional.empty(), tryRead(features("kern", new int[] { 0 },
                lookup(MARK_TO_BASE, 0, TWO_CLASSES)), Optional.empty()));
        // Neither an unsupported lookup nor an adjustment prevents the attachments.
        GposPositioning marks = marks(lookup(MARK_TO_MARK, 0, words(9)), lookup(SINGLE, 0, single),
                lookup(MARK_TO_BASE, 0, withoutMarks, TWO_CLASSES));
        assertEquals(new Anchors(new Anchor(100, 200), MARK, 0, 2, 1, false),
                marks.adjustments(new int[] { 1, 5 }).attachments()[1].anchors());
    }

    /** All lookups go in the order of the font, no matter which part they come from. */
    @Test
    void combinesWithTheKerning() throws FontFormatException {
        ValueRecord moved = new ValueRecord(3, 4, 5);
        byte[] mark = lookup(MARK_TO_BASE, 0, TWO_CLASSES);
        byte[] kerning = lookup(SINGLE, 0, shared(7, coverage(5), 3, 4, 5));
        for (boolean isKerningFirst : new boolean[] { true, false }) {
            LayoutTable table = LayoutTable.read(new FontReader(table(
                    list(script("latn", langSys(NONE, 0, 1))),
                    list(tagged("kern", feature(isKerningFirst ? 0 : 1)),
                            tagged("mark", feature(isKerningFirst ? 1 : 0))),
                    isKerningFirst ? offsets(kerning, mark) : offsets(mark, kerning))));
            Optional<GdefTable> gdef = Optional.of(GdefTable.read(new FontReader(gdef())));
            Optional<GposPositioning> kern = GposPositioning.readKerning(table, gdef, "latn", "dflt");
            Optional<GposPositioning> marks = GposPositioning.readMarks(table, gdef, "latn", "dflt");
            int[] glyphs = { 1, 5 };
            assertEquals(moved, kern.orElseThrow().adjustments(glyphs).kerning()[1]);
            assertFalse(kern.get().attachesMarks());
            for (var combined : List.of(
                    GposPositioning.combine(kern, marks), GposPositioning.combine(marks, kern))) {
                assertTrue(combined.orElseThrow().attachesMarks());
                Adjustments adjustments = combined.get().adjustments(glyphs);
                assertEquals(0, adjustments.attachments()[1].base());
                assertEquals(isKerningFirst ? ValueRecord.ZERO : new ValueRecord(3, 4, 0), adjustments.kerning()[1]);
                assertEquals(ValueRecord.ZERO, adjustments.positioning()[1]);
            }
        }
    }

    // Malformed data and limits

    @Test
    void rejectsMalformedSubtables() {
        assertInvalid("unsupported mark attachment format 2", patched(0, 2));
        assertInvalid("offset 11 of mark coverage points into the header", patched(2, 11));
        assertInvalid("class 1 of mark 1 is out of range, class count is 1", attachments(1, 1,
                new int[][] { { 5, 0, 1, 1 }, { 6, 1, 1, 1 } }, new Base(1, new int[] { 1, 1 })));
        assertInvalid("unsupported anchor format 0", attachments(0, 1,
                new int[][] { { 5, 0, 1, 1 } }, new Base(1, new int[] { 1, 1 })));
        assertInvalid("unsupported anchor format 4", attachments(4, 1,
                new int[][] { { 5, 0, 1, 1 } }, new Base(1, new int[] { 1, 1 })));

        int markArray = ByteBuffer.wrap(TWO_CLASSES).getShort(8);
        int baseArray = ByteBuffer.wrap(TWO_CLASSES).getShort(10);
        assertInvalid("2 marks are covered, but there are only 1", patched(markArray, 1));
        assertInvalid("2 base glyphs are covered, but there are only 1", patched(baseArray, 1));
        assertInvalid("offset 0 of anchor points into the header", patched(markArray + 4, 0)); // marks need one
        assertInvalid("offset 3 of anchor points into the header", patched(baseArray + 2, 3));
    }

    @Test
    void rejectsTruncatedData() throws FontFormatException {
        for (byte[] lookup : List.of(
                lookup(MARK_TO_BASE, 0, TWO_CLASSES),
                lookup(EXTENSION, 0, extension(MARK_TO_BASE, attachments(
                        3, 1, new int[][] { { 5, 0, 1, 1 } }, new Base(1, new int[] { 1, 1 })))))) {
            byte[] gpos = features("mark", new int[] { 0 }, lookup);
            assertTrue(tryRead(gpos, Optional.empty()).isPresent());
            for (int length = 0; length < gpos.length; length++) {
                byte[] truncated = Arrays.copyOf(gpos, length);
                assertThrows(FontFormatException.class,
                        () -> tryRead(truncated, Optional.empty()), "length " + length);
            }
        }
    }

    /** Subtables can share data, so a small table could otherwise take very long to read. */
    @Test
    void limitsTheAmountOfData() throws FontFormatException {
        byte[] small = simple(5, 0, 0, 1, 1, 1);
        int limit = GposPositioning.MAX_SUBTABLES;
        assertTrue(tryRead(repeated(limit, small), Optional.empty()).isPresent());
        assertError("mark feature has more than " + limit + " subtables",
                () -> tryRead(repeated(limit + 1, small), Optional.empty()));

        Base[] bases = new Base[2000];
        Arrays.setAll(bases, i -> new Base(i, new int[] { i, i }));
        byte[] large = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } }, bases);
        assertTrue(tryRead(repeated(10, large), Optional.empty()).isPresent());
        assertError("mark feature has more than " + GposPositioning.MAX_BYTES + " bytes",
                () -> tryRead(repeated(1500, large), Optional.empty()));
    }

    @Test
    void longRunsTakeLinearTime() throws FontFormatException {
        int count = 200_000;
        int[] glyphs = new int[2 * count];
        Arrays.fill(glyphs, 0, count, 3); // all parts of one expansion, where only the first has an anchor
        Arrays.fill(glyphs, count, 2 * count, 5);
        glyphs[0] = 1;
        BitSet continuations = new BitSet();
        continuations.set(1, count);
        GposPositioning marks = marks(lookup(MARK_TO_BASE, 0, TWO_CLASSES));
        Adjustments adjustments = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> marks.adjustments(glyphs, continuations, _ -> {}));
        assertEquals(0, adjustments.attachments()[2 * count - 1].base());
    }

    // Helpers

    /** Base glyph with an anchor or {@link #NO_ANCHOR} for each class. */
    record Base(int glyphId, int[]... anchors) {}

    /** Creates a subtable with a single mark and a single base glyph. */
    static byte[] simple(int mark, int markX, int markY, int base, int baseX, int baseY) {
        return attachments(1, 1, new int[][] { { mark, 0, markX, markY } }, new Base(base, new int[] { baseX, baseY }));
    }

    /**
     * Creates a subtable. Glyphs have to be in ascending order.
     *
     * @param marks glyph ID, class and coordinates of each mark
     */
    static byte[] attachments(int anchorFormat, int classCount, int[][] marks, Base... bases) {
        byte[] markCoverage = coverage(Arrays.stream(marks).mapToInt(mark -> mark[0]).toArray());
        byte[] baseCoverage = coverage(Arrays.stream(bases).mapToInt(Base::glyphId).toArray());

        byte[] markArray = markArray(anchorFormat, marks);
        Data baseArray = new Data().int16(bases.length);
        ByteArrayOutputStream baseAnchors = new ByteArrayOutputStream();
        for (Base base : bases) {
            assertEquals(classCount, base.anchors.length);
            for (int[] anchor : base.anchors) {
                if (anchor == NO_ANCHOR) {
                    baseArray.int16(0);
                } else {
                    baseArray.int16(2 + 2 * bases.length * classCount + baseAnchors.size());
                    baseAnchors.writeBytes(anchor(anchorFormat, anchor[0], anchor[1]));
                }
            }
        }
        baseArray.bytes(baseAnchors.toByteArray());

        int offset = 12;
        Data table = new Data().int16(1).int16(offset).int16(offset += markCoverage.length).int16(classCount)
                .int16(offset += baseCoverage.length).int16(offset + markArray.length);
        return table.bytes(markCoverage).bytes(baseCoverage).bytes(markArray).bytes(baseArray.toArray())
                .toArray();
    }

    static byte[] markArray(int anchorFormat, int[][] marks) {
        Data markArray = new Data().int16(marks.length);
        ByteArrayOutputStream anchors = new ByteArrayOutputStream();
        for (int[] mark : marks) {
            markArray.int16(mark[1]).int16(2 + 4 * marks.length + anchors.size());
            anchors.writeBytes(anchor(anchorFormat, mark[2], mark[3]));
        }
        return markArray.bytes(anchors.toByteArray()).toArray();
    }

    static byte[] anchor(int format, int x, int y) {
        Data anchor = new Data().int16(format).int16(x).int16(y);
        return switch (format) {
            case 2 -> anchor.int16(0xFFFF).toArray(); // no such contour point
            case 3 -> anchor.int16(0x7001).int16(0x7002).toArray(); // no such device tables
            default -> anchor.toArray();
        };
    }

    /** Creates a table where the mark feature uses the same subtable several times. */
    private static byte[] repeated(int count, byte[] subtable) {
        return features("mark", new int[] { 0 }, GposPositioningTest.sharedSubtable(MARK_TO_BASE, count, subtable));
    }

    /** Changes a 16-bit value of the subtable with two classes. */
    private static byte[] patched(int offset, int value) {
        return ByteBuffer.wrap(TWO_CLASSES.clone()).putShort(offset, (short) value).array();
    }

    private static GposPositioning marks(byte[]... lookups) throws FontFormatException {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        return tryRead(features("mark", indexes, lookups),
                Optional.of(GdefTable.read(new FontReader(gdef())))).orElseThrow();
    }

    private static Optional<GposPositioning> tryRead(byte[] gpos, Optional<GdefTable> gdef)
            throws FontFormatException {
        return GposPositioning.readMarks(LayoutTable.read(new FontReader(gpos)), gdef, "latn", "dflt");
    }

    private static void assertAttached(
            GposPositioning marks, int[] glyphs, int mark, int base, Anchors anchors) throws FontFormatException {
        assertEquals(new Attachment(base, anchors, 0), marks.adjustments(glyphs).attachments()[mark]);
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> marks(lookup(MARK_TO_BASE, 0, subtable))).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
