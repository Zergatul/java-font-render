package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.GposPositioning.Attachment;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import com.zergatul.font.ttf.MarkAttachment.Anchor;
import com.zergatul.font.ttf.MarkAttachment.Anchors;
import com.zergatul.font.ttf.MarkAttachment.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.gdef;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GposPositioningTest.sharedSubtable;
import static com.zergatul.font.ttf.GsubSubstitutionTest.assertError;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.extension;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.NO_ANCHOR;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static com.zergatul.font.ttf.MultipleSubstitutionTest.sequences;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Marks that are attached to the components of ligatures, in lookups and in lines. See {@link MarkAttachmentTest} for
 * base glyphs and {@link StackedMarkTest} for other marks. Unless a test says otherwise, glyphs 5 and 6 are the only
 * marks of the lookups, see {@link GposKerningTest#gdef}.
 */
class LigatureMarkTest {

    private static final int SINGLE = 1;
    private static final int PAIR = 2;
    private static final int MARK_TO_BASE = 4;
    private static final int MARK_TO_LIGATURE = 5;
    private static final int MARK_TO_MARK = 6;
    private static final int EXTENSION = 9;

    private static final int[][] TWO_MARKS = { { 5, 0, 10, 20 }, { 6, 1, -3, 4 } };

    /**
     * Glyph 5 has class 0 and glyph 6 has class 1. Glyph 1 has three components, where the second one has no anchor for
     * class 0. Glyph 2 has a table without any component, and glyph 4 does not even have a table.
     */
    private static final byte[] TWO_CLASSES = attachments(1, 2, TWO_MARKS,
            new Ligature(1, new int[][] { { 100, 1 }, { 110, 1 } }, new int[][] { NO_ANCHOR, { 210, 2 } },
                    new int[][] { { 300, 3 }, { 310, 3 } }),
            new Ligature(2), new Ligature(4, (int[][][]) null));

    private static final LigaturePart LIGATURE = new LigaturePart(1, 0);

    // Components

    /** The component is the one that the mark followed. The last one is for marks after the entire ligature. */
    @ParameterizedTest
    @CsvSource({
            "1, 1, 5, 1, 100, 1", "1, 1, 6, 1, 110, 1", "1, 2, 6, 2, 210, 2", "1, 3, 5, 3, 300, 3",
            "1, 4, 5, 3, 300, 3", "1, 1000, 6, 3, 310, 3", // the font has fewer components than the ligature
            "0, 0, 5, 3, 300, 3", // simply follows it
            "2, 1, 5, 3, 300, 3", "2, 0, 5, 3, 300, 3" }) // belongs to another ligature, or is one itself
    void componentsSelectTheAnchor(int ligature, int component, int mark, int number, int x, int y)
            throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES));
        assertTrue(marks.attachesMarks());
        assertFalse(marks.stacksMarks());
        Adjustments adjustments = apply(marks, new int[] { 1, mark }, LIGATURE, new LigaturePart(ligature, component));
        Component expected = new Component(number, 3, ligature == 1 ? component : 0);
        assertEquals(new Attachment(0, new Anchors(new Anchor(x, y),
                        mark == 5 ? new Anchor(10, 20) : new Anchor(-3, 4), mark - 5, 0, 0, false,
                        Optional.of(expected)), 0), adjustments.attachments()[1]);
        assertNull(adjustments.attachments()[0]);
        assertEquals(bits(1), adjustments.marks());
    }

    /** No other component is tried, since the mark would be at a wrong character. */
    @Test
    void componentsWithoutAnAnchorHaveNoMarks() throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES));
        assertNull(apply(marks, new int[] { 1, 5 }, LIGATURE, new LigaturePart(1, 2)).attachments()[1]);
        for (int ligature : new int[] { 2, 3, 4 }) { // without components, not covered, and without a table
            for (int component = 0; component < 3; component++) {
                assertNull(apply(marks, new int[] { 1, ligature, 5 }, LigaturePart.NONE, LIGATURE,
                        new LigaturePart(1, component)).attachments()[2]);
            }
        }
    }

    /** The glyph is a ligature because the lookup says so. A single character such as U+FB01 has no components. */
    @Test
    void glyphsCanBeLigaturesOnTheirOwn() throws FontFormatException {
        Attachment[] attachments = marks(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES))
                .adjustments(new int[] { 5, 1, 5, 6, 3, 5, 1, 5 }).attachments();
        assertEquals(Arrays.asList(null, null, 1, 1, null, null, null, 6), Arrays.stream(attachments)
                .map(attachment -> attachment == null ? null : attachment.base()).toList());
        for (int i : new int[] { 2, 3, 7 }) {
            assertEquals(Optional.of(new Component(3, 3, 0)), attachments[i].anchors().component());
        }
    }

    /** Marks of different components are next to each other, and all of them belong to the ligature before them. */
    @Test
    void everyMarkHasItsOwnComponent() throws FontFormatException {
        Attachment[] attachments = apply(marks(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES)),
                new int[] { 1, 5, 6, 6, 5, 5 }, LIGATURE, new LigaturePart(1, 1), new LigaturePart(1, 1),
                new LigaturePart(1, 2), new LigaturePart(1, 3), LigaturePart.NONE).attachments();
        assertEquals(List.of(1, 1, 2, 3, 3), Arrays.stream(attachments).filter(Objects::nonNull)
                .map(attachment -> attachment.anchors().component().orElseThrow().number()).toList());
        assertTrue(Arrays.stream(attachments).skip(1).allMatch(attachment -> attachment.base() == 0));
    }

    /** The other parts of an expanded character do not hide the ligature that the first one belongs to. */
    @Test
    void laterPartsOfAnExpansionAreIgnored() throws FontFormatException {
        LigaturePart part = new LigaturePart(1, 1, true);
        LigaturePart mark = new LigaturePart(1, 2);
        GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES));
        int[] glyphs = { 1, 3, 6, 3, 6 };
        Attachment[] attachments = apply(marks, glyphs, LIGATURE, part, mark, part, mark).attachments();
        assertEquals(List.of(0, 0), List.of(attachments[2].base(), attachments[4].base()));
        assertEquals(new Component(2, 3, 2), attachments[4].anchors().component().orElseThrow());
        // Any other glyph separates them, and so does a part with components of its own.
        LigaturePart other = new LigaturePart(1, 1);
        assertNull(apply(marks, glyphs, LIGATURE, part, mark, other, mark).attachments()[4]);
        assertEquals(3, apply(marks, new int[] { 1, 3, 6, 1, 6 }, LIGATURE, part, mark, part, mark)
                .attachments()[4].base());
    }

    // Lookups

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3 })
    void readsAllAnchorFormats(int format) throws FontFormatException {
        GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, 0, attachments(
                format, 1, new int[][] { { 5, 0, 0x7FFF, -5 } }, new Ligature(1, new int[][] { { -0x8000, 7 } }))));
        Anchors anchors = marks.adjustments(new int[] { 1, 5 }).attachments()[1].anchors();
        assertEquals(List.of(new Anchor(-0x8000, 7), new Anchor(0x7FFF, -5)), List.of(anchors.base(), anchors.mark()));
    }

    @Test
    void firstSubtableWithBothAnchorsApplies() throws FontFormatException {
        int[][] mark = { { 5, 0, 10, 20 } };
        GposPositioning marks = marks(lookup(EXTENSION, 0,
                extension(MARK_TO_LIGATURE, attachments(1, 1, new int[][] { { 6, 0, 0, 0 } }, ligature(1, 1))),
                extension(MARK_TO_LIGATURE, attachments(1, 1, mark, ligature(2, 1))),
                extension(MARK_TO_LIGATURE, TWO_CLASSES), // no anchor
                extension(MARK_TO_LIGATURE, attachments(1, 1, mark, ligature(1, 7, 8))),
                extension(MARK_TO_LIGATURE, attachments(1, 1, mark, ligature(1, 9, 9)))));
        assertEquals(new Attachment(0, new Anchors(new Anchor(8, 8), new Anchor(10, 20), 0, 0, 3, true,
                        Optional.of(new Component(2, 2, 2))), 0),
                apply(marks, new int[] { 1, 5 }, LIGATURE, new LigaturePart(1, 2)).attachments()[1]);
    }

    /** The font decides with the order of its lookups. An earlier attachment and placement leave nothing behind. */
    @Test
    void laterLookupsReplaceAttachments() throws FontFormatException {
        byte[] toLigature = lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES);
        byte[] toBase = lookup(MARK_TO_BASE, 0, simple(5, 1, 2, 1, 30, 40));
        byte[] move = lookup(SINGLE, 0, shared(3, coverage(1, 5), 1000, 2000));
        LigaturePart first = new LigaturePart(1, 1);
        Adjustments adjustments = apply(marks(toBase, move, toLigature), new int[] { 1, 5 }, LIGATURE, first);
        assertEquals(100, adjustments.attachments()[1].anchors().base().x());
        assertEquals(2000, adjustments.attachments()[1].baseYPlacement());
        assertEquals(ValueRecord.ZERO, adjustments.positioning()[1]);
        adjustments = apply(marks(toLigature, toBase, move), new int[] { 1, 5 }, LIGATURE, first);
        assertEquals(30, adjustments.attachments()[1].anchors().base().x());
        assertEquals(Optional.empty(), adjustments.attachments()[1].anchors().component());
        assertEquals(new ValueRecord(1000, 2000, 0), adjustments.positioning()[1]);
        // Without an anchor for the component, the earlier attachment remains.
        adjustments = apply(marks(toBase, toLigature), new int[] { 1, 5 }, LIGATURE, new LigaturePart(1, 2));
        assertEquals(30, adjustments.attachments()[1].anchors().base().x());
    }

    /** The flags select the marks, but not the ligature. It is still the closest one, even if the lookup skips it. */
    @ParameterizedTest
    @CsvSource({ "0x00, 5 6", "0x02, 5 6", "0x04, 5 6", "0x08, ''", "0x100, 5", "0x200, 6", "0x10, 6", "0x10E, ''",
            "0x106, 5" })
    void flagsSelectTheMarks(String flags, String attached) throws FontFormatException {
        for (int ligature : new int[] { 3, 4 }) { // classified as a base glyph and as a ligature
            GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, Integer.decode(flags), 1, attachments(1, 1,
                    new int[][] { { 5, 0, 0, 0 }, { 6, 0, 0, 0 } }, ligature(1, 1), ligature(ligature, 2))));
            int[] glyphs = { 1, ligature, 5, 6 };
            Attachment[] attachments = marks.adjustments(glyphs).attachments();
            List<String> actual = new ArrayList<>();
            for (int i = 2; i < 4; i++) {
                if (attachments[i] != null) {
                    assertEquals(1, attachments[i].base());
                    actual.add(Integer.toString(glyphs[i]));
                }
            }
            assertEquals(attached, String.join(" ", actual));
        }
    }

    @Test
    void withoutClassesAllGlyphsWithMarkAnchorsAreMarks() throws FontFormatException {
        LayoutTable gpos = layout(gpos(lookup(MARK_TO_BASE, 0, simple(7, 1, 2, 3, 4, 5)),
                lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES)));
        Optional<GposPositioning> base = GposPositioning.readMarks(gpos, Optional.empty(), "latn", "dflt");
        Optional<GposPositioning> ligatures =
                GposPositioning.readLigatureMarks(gpos, Optional.empty(), "latn", "dflt", false);
        int[] glyphs = { 1, 7, 5, 6, 3 };
        assertEquals(bits(2, 3), ligatures.orElseThrow().adjustments(glyphs).marks());
        for (var combined : List.of(
                GposPositioning.combine(base, ligatures), GposPositioning.combine(ligatures, base))) {
            Adjustments adjustments = combined.orElseThrow().adjustments(glyphs);
            assertEquals(bits(1, 2, 3), adjustments.marks());
            assertEquals(0, adjustments.attachments()[2].base()); // no longer separated from it
        }
    }

    /** Marks of one component are stacked, and move with the anchor of this component. */
    @Test
    void marksAreStackedOnComponents() throws FontFormatException {
        LayoutTable gpos = layout(table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(0)), tagged("mkmk", feature(1))),
                offsets(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES),
                        lookup(MARK_TO_MARK, 0, simple(5, 1, 2, 5, 3, 40)))));
        GposPositioning marks = GposPositioning.combine(readLigatures(gpos),
                GposPositioning.readStackedMarks(gpos, classes(), "latn", "dflt")).orElseThrow();
        LigaturePart first = new LigaturePart(1, 1);
        LigaturePart last = new LigaturePart(1, 3);
        Attachment[] attachments =
                apply(marks, new int[] { 1, 5, 5, 5, 5 }, LIGATURE, first, first, last, last).attachments();
        assertEquals(List.of(0, 1, 0, 3),
                Arrays.stream(attachments).skip(1).map(Attachment::base).toList());
        assertEquals(List.of(100, 3, 300, 3),
                Arrays.stream(attachments).skip(1).map(attachment -> attachment.anchors().base().x()).toList());
        assertEquals(3 - 20 + 40 - 2, attachments[4].yPlacement());
    }

    // Selection

    /** Neither kind of attachment matters for the other one, and both can be in either feature. */
    @Test
    void readsBothFeatures() throws FontFormatException {
        byte[] ligatures = lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES);
        for (boolean isStacked : new boolean[] { false, true }) {
            LayoutTable gpos = layout(features(isStacked ? "mkmk" : "mark", new int[] { 0, 1, 2 }, ligatures,
                    lookup(MARK_TO_BASE, 0, words(9)), lookup(MARK_TO_MARK, 0, words(9))));
            assertTrue(GposPositioning.readLigatureMarks(gpos, classes(), "latn", "dflt", isStacked).isPresent());
            assertTrue(GposPositioning.readLigatureMarks(gpos, classes(), "latn", "dflt", !isStacked).isEmpty());
        }
        LayoutTable malformed = layout(features("mark", new int[] { 0, 1 }, lookup(MARK_TO_LIGATURE, 0, words(9)),
                lookup(MARK_TO_BASE, 0, simple(5, 1, 2, 1, 30, 40))));
        assertThrows(FontFormatException.class, () -> readLigatures(malformed));
        assertTrue(GposPositioning.readMarks(malformed, classes(), "latn", "dflt").isPresent());
    }

    @Test
    void fontsWithoutUsableAttachmentsHaveNone() throws FontFormatException {
        byte[] withoutMarks = attachments(1, 1, new int[0][], ligature(1, 1));
        byte[] withoutLigatures = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } });
        for (byte[] lookup : List.of(lookup(MARK_TO_LIGATURE, 0), lookup(EXTENSION, 0),
                lookup(MARK_TO_LIGATURE, 0, withoutMarks, withoutLigatures),
                lookup(MARK_TO_BASE, 0, simple(5, 1, 1, 1, 1, 1)),
                lookup(SINGLE, 0, shared(4, coverage(5), 10)))) {
            assertEquals(Optional.empty(), readLigatures(layout(features("mark", new int[] { 0 }, lookup))));
        }
        assertEquals(Optional.empty(), readLigatures(layout(
                features("kern", new int[] { 0 }, lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES)))));
    }

    // Malformed data and limits

    @Test
    void rejectsMalformedSubtables() {
        ByteBuffer table = ByteBuffer.wrap(TWO_CLASSES);
        assertInvalid("unsupported ligature attachment format 2", patched(0, 2));
        assertInvalid("offset 11 of mark coverage points into the header", patched(2, 11));
        assertInvalid("offset 0 of ligature coverage points into the header", patched(4, 0));
        assertInvalid("class 1 of mark 1 is out of range", patched(6, 1));
        assertInvalid("offset 2 of mark array points into the header", patched(8, 2));
        assertInvalid("offset 10 of ligature array points into the header", patched(10, 10));
        int ligatures = table.getShort(10);
        assertInvalid("3 ligatures are covered, but there are only 2", patched(ligatures, 2));
        assertInvalid("offset 3 of ligature 1 points into the header", patched(ligatures + 4, 3));
        assertInvalid("ligature 2", patched(ligatures + 6, 0xFFF0)); // instead of no table
        int first = ligatures + table.getShort(ligatures + 2);
        assertInvalid("component anchors", patched(first, 0xFFFF));
        assertInvalid("offset 13 of anchor points into the header", patched(first + 2, 13));
        assertInvalid("anchor", patched(first + 2, 0x7FFF));
        assertInvalid("anchor format 4", patched(first + table.getShort(first + 2), 4));
        assertError("mark glyph sets: mark glyph set 7 is out of range",
                () -> marks(lookup(MARK_TO_LIGATURE, 0x10, 7, TWO_CLASSES)));
    }

    @Test
    void rejectsTruncatedData() throws FontFormatException {
        for (byte[] lookup : List.of(lookup(MARK_TO_LIGATURE, 0, TWO_CLASSES),
                lookup(EXTENSION, 0, extension(MARK_TO_LIGATURE, TWO_CLASSES)))) {
            byte[] gpos = features("mark", new int[] { 0 }, lookup);
            assertTrue(readLigatures(layout(gpos)).isPresent());
            // The table of the second ligature is the last one and has two bytes.
            for (int length = 0; length < gpos.length; length++) {
                byte[] truncated = Arrays.copyOf(gpos, length);
                assertThrows(FontFormatException.class, () -> readLigatures(layout(truncated)), "length " + length);
            }
        }
    }

    /** Whatever a damaged table contains, it is either rejected or can be used without any other error. */
    @Test
    void damagedTablesAreRejectedOrUsable() throws FontFormatException {
        int usable = 0;
        int[] glyphs = { 1, 5, 6, 2, 5, 4, 6, 3, 5 };
        LigaturePart[] parts = new LigaturePart[glyphs.length];
        Arrays.setAll(parts, i -> new LigaturePart(1, i % 4));
        for (int offset = 0; offset < TWO_CLASSES.length; offset++) {
            for (int value : new int[] { 0, 1, 2, 3, 5, 0x10, 0x7F, 0x80, 0xFF }) {
                byte[] damaged = TWO_CLASSES.clone();
                damaged[offset] = (byte) value;
                Optional<GposPositioning> marks;
                try {
                    marks = readLigatures(layout(
                            features("mark", new int[] { 0 }, lookup(MARK_TO_LIGATURE, 0, damaged))));
                } catch (FontFormatException _) {
                    continue; // expected for most of them
                }
                if (marks.isPresent()) {
                    usable++;
                    apply(marks.get(), glyphs, parts);
                }
            }
        }
        assertTrue(usable > 0);
    }

    @Test
    void limitsTheAmountOfData() throws FontFormatException {
        int limit = GposPositioning.MAX_SUBTABLES;
        byte[] small = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } }, ligature(1, 1));
        assertTrue(readLigatures(repeated(limit, small)).isPresent());
        assertError("mark feature for ligatures has more than " + limit + " subtables",
                () -> readLigatures(repeated(limit + 1, small)));
        int[][][] components = new int[5000][][];
        Arrays.fill(components, new int[][] { { 1, 1 } });
        byte[] large = attachments(1, 1, new int[][] { { 5, 0, 1, 1 } }, new Ligature(1, components));
        assertError("mark feature for ligatures has more than " + GposPositioning.MAX_BYTES + " bytes",
                () -> readLigatures(repeated(1500, large)));
    }

    /** Neither many marks nor many parts of expansions between them can make the search for ligatures quadratic. */
    @Test
    void longRunsTakeLinearTime() throws FontFormatException {
        int count = 400_000;
        int[] glyphs = new int[count];
        LigaturePart[] parts = new LigaturePart[count];
        for (int i = 0; i < count; i++) {
            glyphs[i] = i % 2 == 0 ? 3 : 6;
            parts[i] = new LigaturePart(1, 1, i % 2 == 0);
        }
        glyphs[0] = 1;
        parts[0] = LIGATURE;
        byte[][] subtables = new byte[4][];
        Arrays.fill(subtables, attachments(1, 1, new int[][] { { 6, 0, 1, 1 } },
                new Ligature(1, new int[][] { NO_ANCHOR })));
        subtables[3] = TWO_CLASSES;
        GposPositioning marks = marks(lookup(MARK_TO_LIGATURE, 0, subtables));
        Attachment[] attachments = assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> apply(marks, glyphs, parts)).attachments();
        assertEquals(0, attachments[count - 1].base());

        glyphs[0] = 3; // no ligature at all
        Attachment[] none = assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> apply(marks, glyphs, parts)).attachments();
        assertTrue(Arrays.stream(none).allMatch(Objects::isNull));
    }

    // Substitutions

    /** Components count the original characters, however a ligature came about. */
    @Test
    void substitutionsKeepTheComponentsOfMarks() throws FontFormatException {
        byte[] pair = lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }));
        assertParts("20/1.0 5/1.1 5/0.0 3/0.0", gsub(pair), 1, 5, 2, 5, 3); // the last mark simply follows it
        byte[] nested = lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { 21, 20, 20 }));
        assertParts("21/3.0 5/3.1 6/3.2 5/3.3 5/0.0", gsub(pair, nested), 1, 5, 2, 6, 1, 5, 2, 5);
    }

    /** An expanded character is a single component, no matter how many of its parts belong to the ligature. */
    @Test
    void expandedCharactersAreOneComponent() throws FontFormatException {
        byte[] expand = lookup(2, 0, sequences(new int[] { 2, 7, 8 }));
        byte[] all = lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 7, 8 }));
        byte[] first = lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 7 }));
        byte[] nested = lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { 21, 20, 3, 3 }));
        assertParts("1/0.0 5/0.0 7/0.0 8/0.0+ 5/0.0", gsub(expand), 1, 5, 2, 5);
        assertParts("20/1.0 5/1.1 5/0.0", gsub(expand, all), 1, 5, 2, 5);
        assertParts("20/1.0 5/1.1 8/0.0+ 5/0.0", gsub(expand, first), 1, 5, 2, 5);
        assertParts("21/2.0 5/2.1 5/2.2 5/2.3", gsub(expand, all, nested), 1, 5, 2, 5, 3, 5, 3);
        // The parts of an expanded ligature are not parts of a character. Its marks belong to all of its components.
        assertParts("7/1.0 8/1.0 5/1.1", gsub(first, lookup(2, 0, sequences(new int[] { 20, 7, 8 }))), 1, 5, 7);
    }

    // Lines, with the glyphs of the font in TextLineTest

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int ACCENT = 4; // U+0301, advance 0
    private static final int WIDE = 6; // "f", advance 4. It is also the ligature of two hooks here.
    private static final int DOT = 7; // ".", advance 2. It is a mark here.

    /** Puts the origin of the accent at 4, -1 for the first component and at 9, -1 for the second one. */
    private static final byte[] LINE_LIGATURES = lookup(MARK_TO_LIGATURE, 0, attachments(1, 1,
            new int[][] { { ACCENT, 0, -2, 9 }, { DOT, 0, 0, 7 } },
            new Ligature(WIDE, new int[][] { { 2, 8 } }, new int[][] { { 7, 8 } })));

    /** The same at 5, -1 for the box. */
    private static final byte[] LINE_BASES = lookup(MARK_TO_BASE, 0, simple(ACCENT, -2, 9, BOX, 3, 8));

    private static final int[][] FIRST = { { 0, 0, 0 }, { 4, 4, -1 } };
    private static final int[][] LAST = { { 0, 0, 0 }, { 4, 9, -1 } };

    @Test
    void marksStayAtTheCharacterThatTheyFollow() throws FontFormatException {
        ScaledFont font = font(tables(gpos(LINE_BASES, LINE_LIGATURES)));
        for (MarkPositioning mode : List.of(MarkPositioning.GPOS, MarkPositioning.GPOS_STACKED)) {
            TextLine first = layOut(font, "j\u0301j", Kerning.NONE, mode);
            TextLine last = layOut(font, "jj\u0301", Kerning.NONE, mode);
            assertPositions(first, FIRST);
            assertPositions(last, LAST);
            assertEquals(first.glyphs().getFirst().glyphId(), last.glyphs().getFirst().glyphId());
            assertEquals(4, first.advanceWidth());
            assertPositions(layOut(font, "f\u0301", Kerning.NONE, mode), LAST);
            assertPositions(layOut(font, "b\u0301", Kerning.NONE, mode), new int[][] { { 0, 0, 0 }, { 6, 5, -1 } });
            assertEquals(Optional.of(new Component(1, 2, 1)),
                    first.glyphs().getLast().attachment().orElseThrow().anchors().component());
        }
        // Nothing changes without a request, and without the ligature both marks have no anchor.
        int[][] unattached = { { 0, 0, 0 }, { 4, 4, 0 } };
        assertPositions(TextLine.layOut(font, "j\u0301j", Kerning.NONE, Substitutions.STANDARD), unattached);
        assertTrue(TextLine.layOut(font, "j\u0301j", Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS)
                .glyphs().stream().allMatch(glyph -> glyph.attachment().isEmpty()));
    }

    /** Whatever is malformed, the other attachments still apply. */
    @Test
    void malformedAttachmentsDoNotAffectOthers() throws FontFormatException {
        int[][] none = { { 0, 0, 0 }, { 4, 4, 0 } };
        int[][] onBase = { { 0, 0, 0 }, { 6, 5, -1 } };
        ScaledFont font = font(tables(gpos(LINE_BASES, lookup(MARK_TO_LIGATURE, 0, words(9)))));
        assertPositions(layOut(font, "b\u0301", Kerning.NONE, MarkPositioning.GPOS), onBase);
        assertPositions(layOut(font, "j\u0301j", Kerning.NONE, MarkPositioning.GPOS), none);
        font = font(tables(gpos(lookup(MARK_TO_BASE, 0, words(9)), LINE_LIGATURES)));
        assertPositions(layOut(font, "j\u0301j", Kerning.NONE, MarkPositioning.GPOS), FIRST);
        font = font(tables(gpos(lookup(MARK_TO_BASE, 0, words(9)), lookup(MARK_TO_LIGATURE, 0, words(9)))));
        TextLine line = layOut(font, "j\u0301j", Kerning.NONE, MarkPositioning.GPOS);
        assertEquals(MarkPositioning.NONE, line.runs().getFirst().marks());
    }

    /** Such a lookup in the feature for other marks only matters when these are stacked. */
    @Test
    void theFeatureForOtherMarksCanUseLigatures() throws FontFormatException {
        byte[] stacks = lookup(MARK_TO_MARK, 0, simple(ACCENT, -2, 9, ACCENT, -1, 12));
        for (boolean isMalformed : new boolean[] { false, true }) {
            byte[] gpos = table(list(script("latn", langSys(NONE, 0, 1))),
                    list(tagged("mark", feature(0)), tagged("mkmk", feature(1, 2))), offsets(LINE_BASES, stacks,
                            isMalformed ? lookup(MARK_TO_LIGATURE, 0, words(9)) : LINE_LIGATURES));
            ScaledFont font = font(tables(gpos));
            assertPositions(layOut(font, "j\u0301j", Kerning.NONE, MarkPositioning.GPOS),
                    new int[][] { { 0, 0, 0 }, { 4, 4, 0 } });
            TextLine line = layOut(font, "j\u0301j", Kerning.NONE, MarkPositioning.GPOS_STACKED);
            assertEquals(!isMalformed, line.glyphs().getLast().attachment().isPresent());
            assertEquals(MarkPositioning.GPOS_STACKED, line.runs().getFirst().marks());
        }
    }

    /** Both kinds of kerning adjust the glyphs around the marks, which do not move with the second one. */
    @Test
    void kerningSkipsMarksOfLigatures() throws FontFormatException {
        byte[] pair = lookup(PAIR, Lookup.IGNORE_MARKS,
                GposKerningTest.glyphPairs(4, 0, coverage(WIDE), words(1, BOX, -2)));
        Map<String, byte[]> tables = tables(table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("mark", feature(0))), offsets(LINE_LIGATURES, pair)));
        int[][] expected = { { 0, 0, 0 }, { 2, 4, -1 }, { 2, 9, -1 }, { 2, 2, 0 } };
        assertPositions(layOut(font(tables), "j\u0301j\u0301b", Kerning.GPOS, MarkPositioning.GPOS), expected);
        tables = tables(features("mark", new int[] { 0 }, LINE_LIGATURES));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, WIDE, BOX, -2)));
        assertPositions(layOut(font(tables), "j\u0301j\u0301b", Kerning.LEGACY, MarkPositioning.GPOS), expected);
    }

    /** Every font has its own ligatures. A mark from another font is not attached to them. */
    @Test
    void marksAreNotAttachedToLigaturesOfOtherFonts() throws FontFormatException {
        Map<String, byte[]> tables = tables(gpos(LINE_BASES, LINE_LIGATURES));
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 0x301, ACCENT } }));
        FontFallback fallback = FontFallback.of(font(tables(gpos(LINE_BASES, LINE_LIGATURES))).face());
        TextLine line = TextLine.layOut(font(tables), fallback, "bj.jj\u0301b", Kerning.NONE, Substitutions.STANDARD,
                MarkPositioning.GPOS, "latn", "dflt", _ -> {});
        assertEquals(3, line.runs().size());
        // The dot belongs to the first component of the ligature in the fallback font, whose run starts at 6.
        assertEquals(1, line.glyphs().get(2).attachment().orElseThrow().base());
        assertEquals(Optional.of(new Component(1, 2, 1)),
                line.glyphs().get(2).attachment().orElseThrow().anchors().component());
        assertEquals(1, line.glyphs().stream().filter(glyph -> glyph.attachment().isPresent()).count());
    }

    @Test
    void longLinesOfMarkedLigaturesAreLaidOut() throws FontFormatException {
        int count = 50_000;
        ScaledFont font = font(tables(gpos(LINE_BASES, LINE_LIGATURES)));
        TextLine line = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> layOut(
                font, "j\u0301j".repeat(count), Kerning.NONE, MarkPositioning.GPOS_STACKED));
        assertEquals(2 * count, line.glyphs().size());
        assertEquals(4L * (count - 1) + 4, line.glyphs().getLast().originX());
    }

    // Helpers

    /** Ligature with an anchor or {@link MarkAttachmentTest#NO_ANCHOR} for each class of each component. */
    private record Ligature(int glyphId, int[][]... components) {}

    /** Creates a ligature for a single class of marks, where both coordinates of each anchor are the same. */
    private static Ligature ligature(int glyphId, int... components) {
        return new Ligature(glyphId, Arrays.stream(components)
                .mapToObj(value -> new int[][] { { value, value } }).toArray(int[][][]::new));
    }

    /**
     * Creates a subtable. Glyphs have to be in ascending order.
     *
     * @param marks     glyph ID, class and coordinates of each mark
     * @param ligatures the components can be null for a ligature without a table
     */
    private static byte[] attachments(int anchorFormat, int classCount, int[][] marks, Ligature... ligatures) {
        byte[] markCoverage = coverage(Arrays.stream(marks).mapToInt(mark -> mark[0]).toArray());
        byte[] ligatureCoverage = coverage(Arrays.stream(ligatures).mapToInt(Ligature::glyphId).toArray());
        byte[] markArray = MarkAttachmentTest.markArray(anchorFormat, marks);
        Data ligatureArray = new Data().int16(ligatures.length);
        ByteArrayOutputStream tables = new ByteArrayOutputStream();
        for (Ligature ligature : ligatures) {
            ligatureArray.int16(ligature.components == null ? 0 : 2 + 2 * ligatures.length + tables.size());
            if (ligature.components != null) {
                tables.writeBytes(components(anchorFormat, classCount, ligature.components));
            }
        }
        int offset = 12;
        return new Data().int16(1).int16(offset).int16(offset += markCoverage.length).int16(classCount)
                .int16(offset += ligatureCoverage.length).int16(offset + markArray.length)
                .bytes(markCoverage).bytes(ligatureCoverage).bytes(markArray)
                .bytes(ligatureArray.toArray()).bytes(tables.toByteArray()).toArray();
    }

    private static byte[] components(int anchorFormat, int classCount, int[][]... components) {
        Data table = new Data().int16(components.length);
        ByteArrayOutputStream anchors = new ByteArrayOutputStream();
        for (int[][] component : components) {
            assertEquals(classCount, component.length);
            for (int[] anchor : component) {
                table.int16(anchor == NO_ANCHOR ? 0 : 2 + 2 * components.length * classCount + anchors.size());
                if (anchor != NO_ANCHOR) {
                    anchors.writeBytes(MarkAttachmentTest.anchor(anchorFormat, anchor[0], anchor[1]));
                }
            }
        }
        return table.bytes(anchors.toByteArray()).toArray();
    }

    /** Creates a table where the feature for marks uses all of the lookups. */
    private static byte[] gpos(byte[]... lookups) {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        return features("mark", indexes, lookups);
    }

    private static LayoutTable layout(byte[] table) throws FontFormatException {
        return LayoutTable.read(new FontReader(table));
    }

    private static LayoutTable repeated(int count, byte[] subtable) throws FontFormatException {
        return layout(features("mark", new int[] { 0 }, sharedSubtable(MARK_TO_LIGATURE, count, subtable)));
    }

    private static Optional<GposPositioning> readLigatures(LayoutTable gpos) throws FontFormatException {
        return GposPositioning.readLigatureMarks(gpos, classes(), "latn", "dflt", false);
    }

    /** Reads attachments to base glyphs and to ligatures. */
    private static GposPositioning marks(byte[]... lookups) throws FontFormatException {
        LayoutTable gpos = layout(gpos(lookups));
        return GposPositioning.combine(
                GposPositioning.readMarks(gpos, classes(), "latn", "dflt"), readLigatures(gpos)).orElseThrow();
    }

    private static Optional<GdefTable> classes() throws FontFormatException {
        return Optional.of(GdefTable.read(new FontReader(gdef())));
    }

    private static Adjustments apply(GposPositioning marks, int[] glyphs, LigaturePart... parts)
            throws FontFormatException {
        return marks.adjustments(glyphs, new BitSet(), List.of(parts), _ -> {});
    }

    private static BitSet bits(int... indexes) {
        BitSet bits = new BitSet();
        Arrays.stream(indexes).forEach(bits::set);
        return bits;
    }

    /** Changes a 16-bit value of the subtable with two classes. */
    private static byte[] patched(int offset, int value) {
        return ByteBuffer.wrap(TWO_CLASSES.clone()).putShort(offset, (short) value).array();
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> marks(lookup(MARK_TO_LIGATURE, 0, subtable))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    /** Checks the ID, ligature and component of each glyph. A plus stands for a later part of an expansion. */
    private static void assertParts(String expected, byte[] gsub, int... glyphs) throws FontFormatException {
        assertEquals(expected, GsubSubstitutionTest.readWithClasses(gsub).apply(GsubSubstitutionTest.glyphs(glyphs))
                .orElseThrow().stream().map(glyph -> glyph.glyphId() + "/" + glyph.ligaturePart().ligature() + "."
                        + glyph.ligaturePart().component() + (glyph.ligaturePart().isLaterPart() ? "+" : ""))
                .collect(Collectors.joining(" ")));
    }

    private static Map<String, byte[]> tables(byte[] gpos) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos);
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 4, GdefTable.MARK, 0, 0, GdefTable.MARK));
        tables.put("GSUB", gsub(lookup(4, Lookup.IGNORE_MARKS, ligatures(new int[] { WIDE, HOOK, HOOK }))));
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }

    private static TextLine layOut(ScaledFont font, String text, Kerning kerning, MarkPositioning marks)
            throws FontFormatException {
        return TextLine.layOut(font, text, kerning, Substitutions.STANDARD, marks);
    }

    /** Checks the pen position, the origin and the vertical placement of each glyph. */
    private static void assertPositions(TextLine line, int[][] expected) {
        assertEquals(Arrays.stream(expected).map(Arrays::toString).toList(), line.glyphs().stream()
                .map(glyph -> "[" + glyph.x() + ", " + glyph.originX() + ", " + glyph.yPlacement() + "]").toList());
    }
}
