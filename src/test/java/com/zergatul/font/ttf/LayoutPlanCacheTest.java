package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with lookups from a cache, compared to those that read them again.
 *
 * <p>Unless noted otherwise, the fonts are the variable ones of {@link VariableTextTest}, which have all kinds of
 * attachments, kerning, a ligature and small capitals.
 */
class LayoutPlanCacheTest {

    private static final int NONE = 0xFFFF;
    private static final String ACUTE = "\u0301";
    private static final String CIRCUMFLEX = "\u0302";
    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final VariationSettings MEDIUM = VariationSettings.DEFAULT.with("wght", 650);

    private static final Substitutions SMALL_CAPS = Substitutions.STANDARD.withLowercaseSmallCaps(true);
    private static final LayoutSettings EVERYTHING =
            new LayoutSettings(Kerning.AUTO, SMALL_CAPS, MarkPositioning.GPOS_STACKED);

    private static final List<String> TEXTS = List.of(
            "ab", "", "b" + "a" + ACUTE, "ab" + ACUTE + "a", "a" + CIRCUMFLEX + ACUTE + "b", "aabbab", "x", "axb" + ACUTE);

    // Reuse

    /** The font loses its features after the first line, so only the lookups in the cache can still have them. */
    @Test
    void lookupsAreReadOnce() throws FontFormatException {
        byte[] data = FontFaceTest.collection(VariableTextTest.tables("abc"));
        byte[] otherData = FontFaceTest.collection(VariableTextTest.tables("xyz"));
        FontFace face = face(data);
        FontFace other = face(otherData);
        FontFallback fallback = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(other);
            }

            @Override
            public FontInstance instance(FontFace candidate) throws FontFormatException {
                return candidate.instance(MEDIUM); // another object every time
            }
        };
        List<String> expected = describeAll(face, fallback, new LayoutPlanCache(0));

        LayoutPlanCache plans = new LayoutPlanCache(2);
        // This is enough to know everything about both fonts, even if the lines after it have other glyphs.
        layOut(new ScaledFont(face, 10), fallback, "cx", EVERYTHING, plans);
        removeFeatures(data);
        removeFeatures(otherData);
        assertEquals(expected, describeAll(face, fallback, plans));
        assertEquals(expected, describeAll(face, fallback, plans)); // Nothing changes by applying the lookups.
        assertEquals(2, plans.size());

        List<String> withoutFeatures = describeAll(face, fallback, new LayoutPlanCache(0));
        assertNotEquals(expected, withoutFeatures);
        plans.clear();
        assertEquals(withoutFeatures, describeAll(face, fallback, plans));
    }

    /** Lays out all texts at several sizes and positions in the design space, in turn and with new instances. */
    private static List<String> describeAll(FontFace face, FontFallback fallback, LayoutPlanCache plans)
            throws FontFormatException {
        List<String> lines = new ArrayList<>();
        for (String text : TEXTS) {
            for (VariationSettings settings : List.of(BOLD, VariationSettings.DEFAULT, MEDIUM, BOLD)) {
                for (double size : new double[] { 16, 40.5 }) {
                    ScaledFont font = new ScaledFont(face.instance(settings), size);
                    lines.add(layOut(font, fallback, text, EVERYTHING, plans));
                }
            }
        }
        return lines;
    }

    @Test
    void sizesAndInstancesShareThePlanButNotTheirValues() throws FontFormatException {
        FontFace face = FontFaceTest.face(VariableTextTest.tables("abc"));
        LayoutPlanCache plans = new LayoutPlanCache(4);
        LayoutSettings settings = new LayoutSettings(Kerning.GPOS, Substitutions.NONE, MarkPositioning.NONE);
        for (int i = 0; i < 2; i++) {
            for (double size : new double[] { 12, 30 }) {
                ScaledFont regular = new ScaledFont(face, size);
                ScaledFont bold = new ScaledFont(face.instance(BOLD), size);
                TextLine first = TextLine.layOut(regular, "ab", settings, plans, Optional.empty());
                TextLine second = TextLine.layOut(bold, "ab", settings, plans, Optional.empty());
                assertEquals(-50, first.glyphs().getFirst().kerning());
                assertEquals(-40, second.glyphs().getFirst().kerning());
                // The results belong to what was requested, not to the first line with an equal instance.
                assertSame(regular, first.font());
                assertSame(regular, first.runs().getFirst().font());
                assertSame(bold, second.font());
                assertSame(bold.instance(), second.runs().getFirst().font().instance());
            }
        }
        assertEquals(1, plans.size());
        LayoutPlan plan = plans.plan(face, settings);
        assertSame(plan.positioning(), plans.plan(face, settings).positioning());
        assertSame(plan.substitution(), plan.substitution());
    }

    @Test
    void facesAndSettingsHaveTheirOwnPlans() throws FontFormatException {
        Map<String, byte[]> tables = VariableTextTest.tables("abc");
        FontFace face = FontFaceTest.face(tables);
        tables.remove("GPOS");
        FontFace other = FontFaceTest.face(tables);
        LayoutPlanCache plans = new LayoutPlanCache(1000);
        int count = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (FontFace current : List.of(face, other)) {
                for (Kerning kerning : Kerning.values()) {
                    for (Substitutions substitutions : List.of(
                            Substitutions.NONE, Substitutions.STANDARD, Substitutions.NONE.withLowercaseSmallCaps(true))) {
                        for (MarkPositioning marks : MarkPositioning.values()) {
                            for (String script : List.of("latn", "grek")) {
                                for (String language : List.of("dflt", "DEU ")) {
                                    LayoutSettings settings = new LayoutSettings(
                                            kerning, substitutions, marks, script, language);
                                    assertUnaffected(new ScaledFont(current, 20), FontFallback.NONE,
                                            "abba" + CIRCUMFLEX + ACUTE, settings, plans);
                                    count++;
                                }
                            }
                        }
                    }
                }
            }
            assertEquals(pass == 0 ? count : count / 2, plans.size());
        }
    }

    /** Also covers legacy kerning, which skips marks only if GPOS attaches them. */
    @Test
    void trueTypeFontsWithLegacyKerning() throws FontFormatException {
        Map<String, byte[]> tables = GvarFaceTest.tables();
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, -30, 1, 3, -70)));
        FontFace face = FontFaceTest.face(tables);
        LayoutPlanCache plans = new LayoutPlanCache(100);
        OutlineCache outlines = new OutlineCache(1 << 20);
        for (int pass = 0; pass < 2; pass++) {
            for (VariationSettings variation : List.of(VariationSettings.DEFAULT, BOLD)) {
                ScaledFont font = new ScaledFont(face.instance(variation), 20);
                for (Kerning kerning : Kerning.values()) {
                    for (MarkPositioning marks : MarkPositioning.values()) {
                        // Greek only has the kerning of the other table.
                        for (String script : List.of("latn", "grek")) {
                            LayoutSettings settings = new LayoutSettings(
                                    kerning, Substitutions.NONE, marks, script, "dflt");
                            String line = assertUnaffected(font, FontFallback.NONE, "aa" + ACUTE + "ab", settings, plans);
                            assertEquals(line, describe(TextLine.layOut(font, FontFallback.NONE, "aa" + ACUTE + "ab",
                                    settings, _ -> {}, plans, Optional.of(outlines))));
                        }
                    }
                }
            }
        }
        assertEquals(2 * 3, outlines.size()); // independent of the plans
    }

    // Lines

    @Test
    void limitsStartAgainForEveryLine() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        int[] sequence = new int[100];
        Arrays.fill(sequence, 2);
        // Format 1 with one sequence for glyph 1
        byte[] expansion = new Data().bytes(words(1, 8, 1, 14)).bytes(coverage(1))
                .int16(sequence.length).bytes(words(sequence)).toArray();
        tables.put("GSUB", gsub(lookup(2, 0, expansion)));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        LayoutPlanCache plans = new LayoutPlanCache(1);
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.NONE);
        for (int count : new int[] { 30, 60, 30, 30, 60, 1 }) {
            String text = "b".repeat(count);
            TextLine line = TextLine.layOut(font, text, settings, plans, Optional.empty());
            assertEquals(count == 60, line.runs().getFirst().substitutionLimitReached());
            assertEquals(count == 60 ? count : 100 * count, line.glyphs().size());
            assertUnaffected(font, FontFallback.NONE, text, settings, plans);
        }
        assertEquals(1, plans.size());
    }

    /** A callback can use the same cache while the lookups of a line are applied. */
    @Test
    void linesCanBeNested() throws FontFormatException {
        FontFace face = FontFaceTest.face(VariableTextTest.tables("abc"));
        ScaledFont font = new ScaledFont(face.instance(BOLD), 20);
        LayoutPlanCache plans = new LayoutPlanCache(1);
        String expected = layOut(font, FontFallback.NONE, "aba", EVERYTHING, new LayoutPlanCache(0));
        LayoutSettings settings = new LayoutSettings(Kerning.GPOS, Substitutions.NONE, MarkPositioning.NONE);
        List<String> nested = new ArrayList<>();
        TextLine line = TextLine.layOut(font, FontFallback.NONE, "abab", settings, _ -> {
            try {
                nested.add(layOut(font, FontFallback.NONE, "aba", EVERYTHING, plans));
            } catch (FontFormatException e) {
                throw new AssertionError(e);
            }
        }, plans, Optional.empty());
        assertEquals(List.of(expected, expected), nested);
        assertEquals(describe(TextLine.layOut(font, "abab", Kerning.GPOS)), describe(line));
    }

    // Fallback

    /** Records the calls, which must not depend on the cache. */
    private static final class RecordingFallback implements FontFallback {

        private final FontFace face;
        private final List<String> calls = new ArrayList<>();

        private RecordingFallback(FontFace face) {
            this.face = face;
        }

        @Override
        public Iterable<FontFace> candidates(int codePoint) {
            calls.add("candidates " + Character.toString(codePoint));
            return List.of(face);
        }

        @Override
        public FontInstance instance(FontFace face) throws FontFormatException {
            calls.add("instance");
            return face.instance(BOLD);
        }
    }

    @Test
    void fallbackFontsAreOnlyPreparedForTheirRuns() throws FontFormatException {
        FontFace face = FontFaceTest.face(VariableTextTest.tables("abc"));
        RecordingFallback fallback = new RecordingFallback(FontFaceTest.face(VariableTextTest.tables("xyz")));
        LayoutPlanCache plans = new LayoutPlanCache(4);
        ScaledFont font = new ScaledFont(face, 20);
        assertUnaffected(font, fallback, "ab", EVERYTHING, plans);
        assertUnaffected(font, fallback, "a?", EVERYTHING, plans); // in neither font
        assertEquals(List.of("candidates ?", "candidates ?"), fallback.calls);
        assertEquals(1, plans.size());
        fallback.calls.clear();
        for (int i = 0; i < 2; i++) {
            assertUnaffected(font, fallback, "xaxyaxy", EVERYTHING, plans);
            assertEquals(2, plans.size());
            List<String> once = List.of("candidates x", "candidates y", "instance");
            assertEquals(List.of(once, once), List.of(fallback.calls.subList(0, 3), fallback.calls.subList(3, 6)));
            assertEquals(6, fallback.calls.size());
            fallback.calls.clear();
        }
        // The same face as the primary font has the same plan.
        assertUnaffected(new ScaledFont(fallback.face, 20), FontFallback.of(face), "abxy", EVERYTHING, plans);
        assertEquals(2, plans.size());
    }

    /** Even then, no line reads the lookups of a font for each of its runs. */
    @Test
    void linesCanHaveMoreFontsThanTheCache() throws FontFormatException {
        FontFace face = FontFaceTest.face(VariableTextTest.tables("abc"));
        FontFallback fallback = FontFallback.of(FontFaceTest.face(VariableTextTest.tables("xyz")));
        for (int maxPlans : new int[] { 0, 1 }) {
            LayoutPlanCache plans = new LayoutPlanCache(maxPlans);
            for (int i = 0; i < 2; i++) {
                assertUnaffected(new ScaledFont(face, 20), fallback, "abxyabxy" + ACUTE, EVERYTHING, plans);
                assertEquals(maxPlans, plans.size());
            }
        }
    }

    // Empty and malformed input

    @Test
    void emptyLinesReportTheKerningOfTheFont() throws FontFormatException {
        ScaledFont font = new ScaledFont(FontFaceTest.face(VariableTextTest.tables("abc")), 20);
        LayoutPlanCache plans = new LayoutPlanCache(4);
        for (int i = 0; i < 2; i++) {
            TextLine line = TextLine.layOut(font, "", EVERYTHING, plans, Optional.empty());
            assertEquals(List.of(), line.runs());
            assertEquals(Kerning.GPOS, line.kerning());
            assertEquals(0, line.advanceWidth());
        }
        assertEquals(1, plans.size());
    }

    @Test
    void invalidLinesFailInTheSameWay() throws FontFormatException {
        ScaledFont bold = new ScaledFont(FontFaceTest.face(VariableTextTest.tables("abc")).instance(BOLD), 20);
        LayoutPlanCache plans = new LayoutPlanCache(4);
        assertThrows(IllegalArgumentException.class, () -> layOut(bold, FontFallback.NONE, "a\n", EVERYTHING, plans));
        assertEquals(0, plans.size());
        for (int i = 0; i < 2; i++) {
            String expected = assertThrows(FontFormatException.class, () -> layOut(
                    bold, FontFallback.NONE, "abc", EVERYTHING, new LayoutPlanCache(0))).getMessage();
            assertEquals(expected, assertThrows(FontFormatException.class, () -> layOut(
                    bold, FontFallback.NONE, "abc", EVERYTHING, plans)).getMessage()); // glyph 3 is malformed
            assertUnaffected(bold, FontFallback.NONE, "ab", EVERYTHING, plans);
        }
        assertThrows(NullPointerException.class, () -> layOut(bold, null, "a", EVERYTHING, plans));
        assertThrows(NullPointerException.class, () -> new LayoutSettings(null, SMALL_CAPS, MarkPositioning.NONE));
        assertThrows(NullPointerException.class, () -> new LayoutSettings(Kerning.NONE, null, MarkPositioning.NONE));
        assertThrows(NullPointerException.class, () -> new LayoutSettings(Kerning.NONE, SMALL_CAPS, null));
        for (String tag : List.of("de", "latin", "de\u00E9 ")) {
            assertThrows(IllegalArgumentException.class, () -> new LayoutSettings(
                    Kerning.NONE, Substitutions.NONE, MarkPositioning.NONE, tag, "dflt"));
            assertThrows(IllegalArgumentException.class, () -> new LayoutSettings(
                    Kerning.NONE, Substitutions.NONE, MarkPositioning.NONE, "latn", tag));
        }
    }

    /** Each malformed feature is left out without affecting the others, no matter where the lookups come from. */
    @Test
    void malformedFeaturesStayUnavailable() throws FontFormatException {
        byte[] kerning = GposKerningTest.pairs(1, 2, -3);
        byte[] single = new Data().bytes(words(1, 8, 4, 5)).bytes(coverage(1)).toArray(); // advance of glyph 1
        byte[] marks = MarkAttachmentTest.simple(4, -2, 9, 1, 3, 8);
        byte[] malformed = words(9);
        for (int broken = 0; broken < 5; broken++) {
            Map<String, byte[]> tables = TextLineTest.tables();
            tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 2, -1)));
            tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1, 2))),
                    list(tagged("kern", feature(0)), tagged("liga", feature(1)), tagged("mark", feature(2))),
                    offsets(lookup(2, 0, broken == 0 ? malformed : kerning),
                            lookup(1, 0, broken == 1 ? malformed : single),
                            lookup(4, 0, broken == 2 ? malformed : marks))));
            tables.put("GSUB", gsub(broken == 3
                    ? lookup(1, 0, malformed) : lookup(4, 0, ligatures(new int[] { 6, 2, 1 }))));
            ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
            LayoutPlanCache plans = new LayoutPlanCache(1);
            LayoutSettings settings =
                    new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS);
            for (String text : List.of("bj", "jb" + ACUTE, "b" + ACUTE + "j", "bj")) {
                assertUnaffected(font, FontFallback.NONE, text, settings, plans);
            }
            TextLine line = TextLine.layOut(font, "bj jb" + ACUTE, settings, plans, Optional.empty());
            assertEquals(broken == 0 ? Kerning.LEGACY : Kerning.GPOS, line.kerning());
            assertEquals(broken == 0 ? -1 : -3, line.glyphs().getFirst().kerning());
            assertEquals(broken == 1 ? 0 : 5, line.glyphs().getFirst().positioning().xAdvance());
            assertEquals(broken == 2 ? MarkPositioning.NONE : MarkPositioning.GPOS, line.runs().getFirst().marks());
            assertEquals(broken == 3 ? 6 : 5, line.glyphs().size());
        }
    }

    // Retention

    @Test
    void dropsThePlansThatWereNotUsedForTheLongestTime() throws FontFormatException {
        FontFace face = FontFaceTest.face(TextLineTest.tables());
        LayoutSettings[] settings = Arrays.stream(Kerning.values())
                .map(kerning -> new LayoutSettings(kerning, Substitutions.NONE, MarkPositioning.NONE))
                .toArray(LayoutSettings[]::new);
        LayoutPlanCache plans = new LayoutPlanCache(2);
        LayoutPlan first = plans.plan(face, settings[0]);
        LayoutPlan second = plans.plan(face, settings[1]);
        assertSame(first, plans.plan(face, new LayoutSettings(
                Kerning.NONE, Substitutions.STANDARD.withStandardLigatures(false), MarkPositioning.NONE)));
        plans.plan(face, settings[2]); // replaces the second one
        assertEquals(2, plans.size());
        assertSame(first, plans.plan(face, settings[0]));
        assertNotSame(second, plans.plan(face, settings[1]));
        assertEquals(Kerning.NONE, second.positioning().kerning()); // still usable
        assertEquals(2, plans.size());

        LayoutPlanCache nothing = new LayoutPlanCache(0);
        assertNotSame(nothing.plan(face, settings[0]), nothing.plan(face, settings[0]));
        assertEquals(0, nothing.size());
        assertThrows(IllegalArgumentException.class, () -> new LayoutPlanCache(-1));
    }

    @Test
    void dropsThePlansOfOneFont() throws FontFormatException {
        FontFace face = FontFaceTest.face(TextLineTest.tables());
        FontFace same = FontFaceTest.face(TextLineTest.tables());
        LayoutPlanCache plans = new LayoutPlanCache(10);
        LayoutSettings kerned = new LayoutSettings(Kerning.AUTO, Substitutions.NONE, MarkPositioning.NONE);
        LayoutPlan kept = plans.plan(same, kerned);
        assertNotSame(kept, plans.plan(face, kerned));
        plans.plan(face, EVERYTHING);
        assertEquals(3, plans.size());
        plans.removeIf(key -> key == face.key());
        assertEquals(1, plans.size());
        assertSame(kept, plans.plan(same, kerned));
        plans.clear();
        assertEquals(0, plans.size());
    }

    // Helpers

    /** Compares a line and its trace to the one without a cache, and returns its description. */
    private static String assertUnaffected(
            ScaledFont font, FontFallback fallback, String text, LayoutSettings settings, LayoutPlanCache plans)
            throws FontFormatException {
        List<PairAdjustment> trace = new ArrayList<>();
        String expected = describe(TextLine.layOut(font, fallback, text, settings.kerning(), settings.substitutions(),
                settings.marks(), settings.script(), settings.language(), trace::add)) + trace;
        String actual = layOut(font, fallback, text, settings, plans);
        assertEquals(expected, actual, () -> text + " " + settings);
        return expected.substring(0, expected.length() - trace.toString().length());
    }

    private static String layOut(
            ScaledFont font, FontFallback fallback, String text, LayoutSettings settings, LayoutPlanCache plans)
            throws FontFormatException {
        List<PairAdjustment> trace = new ArrayList<>();
        return describe(TextLine.layOut(font, fallback, text, settings, trace::add, plans, Optional.empty())) + trace;
    }

    private static String describe(TextLine line) {
        StringBuilder text = new StringBuilder();
        for (TextLine.Run run : line.runs()) {
            text.append(List.of(run.font().instance().coordinates(), run.font().pixelsPerEm(), run.substitutions(),
                    run.kerning(), run.start(), run.end(), run.x(), run.substitutionLimitReached(),
                    run.positioningFeatures().stream().sorted().toList(),
                    run.effectivePositioning().stream().sorted().toList(), run.marks())).append('\n');
        }
        for (LineGlyph glyph : line.glyphs()) {
            text.append(List.of(line.runs().indexOf(glyph.run()), glyph.characters().stream().map(character ->
                                    character.textIndex() + ":" + character.codePoint() + ":" + character.glyphId())
                            .toList(), glyph.isExpanded(), glyph.glyphId(), glyph.outline().bounds(),
                    glyph.x(), glyph.advanceWidth(), glyph.kerning(), glyph.xPlacement(), glyph.yPlacement(),
                    glyph.positioning(), glyph.isZeroWidthMark(), glyph.attachment())).append('\n');
        }
        return text.append(line.kerning()).append(' ').append(line.advanceWidth()).toString();
    }

    private static FontFace face(byte[] data) throws FontFormatException {
        return new FontFile(new FontReader(data)).face(0);
    }

    /** Clears the language systems of both layout tables in place, but not what the lookups refer to. */
    private static void removeFeatures(byte[] collection) {
        ByteBuffer data = ByteBuffer.wrap(collection);
        int directory = data.getInt(12);
        int cleared = 0;
        for (int i = 0; i < data.getShort(directory + 4); i++) {
            int tableRecord = directory + 12 + 16 * i;
            String tag = new String(collection, tableRecord, 4, StandardCharsets.US_ASCII);
            if (tag.equals("GPOS") || tag.equals("GSUB")) {
                int table = data.getInt(tableRecord + 8);
                int scripts = table + data.getShort(table + 4);
                // One script, whose table extends to the list of features
                Arrays.fill(collection, scripts + 2 + 6, table + data.getShort(table + 6), (byte) 0);
                cleared++;
            }
        }
        assertEquals(2, cleared);
    }
}
