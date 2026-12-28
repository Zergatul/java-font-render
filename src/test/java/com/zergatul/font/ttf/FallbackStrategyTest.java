package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Variation.Support;
import com.zergatul.font.ttf.VariationSequencesTest.Selector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.FallbackStrategy.CHARACTER;
import static com.zergatul.font.ttf.FallbackStrategy.COMBINING_SEQUENCE;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Selection of fonts for base characters with combining marks. Fonts are compared by identity, so most of them only
 * differ in the characters they have. Their glyphs are those of {@link TextLineTest}.
 */
class FallbackStrategyTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int ACCENT = 4;
    private static final int MALFORMED = 8;

    private static final int ACUTE = 0x301;
    private static final int CIRCUMFLEX = 0x302;
    private static final int HEART = 0x2764;

    private static final FontFace PRIMARY = face("b");
    private static final FontFace MARKS = face("\u0301\u0302");
    private static final FontFace BOTH = face("b\u0301");
    private static final FontFace ALL = face("bj\u0301\u0302");

    // Sequences

    @Test
    void marksStayWithTheirBaseCharacter() {
        FontFallback fallback = FontFallback.of(MARKS, BOTH, ALL);
        String text = "bb\u0301b\u0302\u0301bj";
        assertFaces(fallback, text, PRIMARY, PRIMARY, MARKS, PRIMARY, MARKS, MARKS, PRIMARY, ALL);
        List<ResolvedGlyph> glyphs = assertFaces(fallback.with(COMBINING_SEQUENCE), text,
                PRIMARY, BOTH, BOTH, ALL, ALL, ALL, PRIMARY, ALL);
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7), glyphs.stream().map(ResolvedGlyph::textIndex).toList());
        assertEquals("bb\u0301b\u0302\u0301bj".codePoints().boxed().toList(),
                glyphs.stream().map(ResolvedGlyph::codePoint).toList());
        assertTrue(glyphs.stream().allMatch(glyph -> glyph.glyphId() == glyph.face().glyphId(glyph.codePoint())));
    }

    @Test
    void theStrategyHasToBeSelected() {
        FontFallback fallback = FontFallback.of(MARKS, BOTH);
        FontFallback lambda = _ -> List.of();
        for (FontFallback unchanged : List.of(fallback, lambda, FontFallback.NONE)) {
            assertEquals(CHARACTER, unchanged.strategy());
        }
        FontFallback keeping = fallback.with(COMBINING_SEQUENCE);
        assertEquals(COMBINING_SEQUENCE, keeping.strategy());
        assertEquals(CHARACTER, fallback.strategy());
        assertFaces(keeping.with(CHARACTER), "b\u0301", PRIMARY, MARKS);
        assertFaces(FontFallback.NONE.with(COMBINING_SEQUENCE), "b\u0301", PRIMARY, PRIMARY);
        assertThrows(NullPointerException.class, () -> fallback.with(null));
        // Single characters are not affected.
        assertSame(MARKS, keeping.select(PRIMARY, ACUTE));
    }

    @Test
    void thePrimaryFontComesFirst() {
        FontFallback unexpected = codePoint -> fail("asked for " + codePoint);
        assertFaces(ALL, unexpected.with(COMBINING_SEQUENCE), "b\u0301\u0302j\u0301\u0301\uD83D",
                ALL, ALL, ALL, ALL, ALL, ALL, ALL);
        assertThrows(IllegalArgumentException.class,
                () -> resolve(PRIMARY, unexpected.with(COMBINING_SEQUENCE), "b\u0301\n"));
    }

    @Test
    void charactersAreSeparateIfNoFontCoversAll() {
        // The hook and the circumflex are never in the same font, so every character uses its first font.
        FontFace hook = face("j\u0301");
        assertFaces(FontFallback.of(MARKS, hook).with(COMBINING_SEQUENCE), "j\u0301\u0302j\u0301b\u0302?\u0301b\u0303",
                hook, MARKS, MARKS, hook, hook, PRIMARY, MARKS, PRIMARY, MARKS, PRIMARY, PRIMARY);
    }

    @Test
    void allCategoriesOfMarksCount() {
        // Mn, Mc and Me, followed by U+1D165 (Mc) and U+1E8D0 (Mn)
        String marks = "\u0301\u0903\u20E3\uD834\uDD65\uD83A\uDCD0";
        marks.codePoints().forEach(mark -> {
            String text = Character.toString(mark);
            FontFace onlyMark = face(text);
            FontFace both = face("b" + text);
            assertFaces(FontFallback.of(onlyMark, both).with(COMBINING_SEQUENCE), "b" + text + "b",
                    both, both, PRIMARY);
        });
        FontFace all = face("\uD83D\uDE00" + marks);
        FontFace[] expected = new FontFace[6];
        Arrays.fill(expected, all);
        List<ResolvedGlyph> glyphs = assertFaces(
                FontFallback.of(face(marks), face("\uD83D\uDE00"), all).with(COMBINING_SEQUENCE),
                "\uD83D\uDE00" + marks, expected);
        assertEquals(List.of(0, 2, 3, 4, 5, 7), glyphs.stream().map(ResolvedGlyph::textIndex).toList());
    }

    /** Joiners, skin tones and modifier letters are not combining marks. Format characters are no base either. */
    @ParameterizedTest
    @ValueSource(strings = { "\u200D", "\u200C", "\uD83C\uDFFB", "\u02B0", "\uFF9E" })
    void otherCharactersEndTheSequence(String other) {
        FontFace separate = face(other + "\u0301");
        FontFace all = face("b\u0301" + other);
        boolean isFormat = Character.getType(other.codePointAt(0)) == Character.FORMAT;
        FontFallback fallback = FontFallback.of(MARKS, separate, all).with(COMBINING_SEQUENCE);
        assertFaces(fallback, "b" + other + "\u0301", PRIMARY, separate, isFormat ? MARKS : separate);
        assertFaces(fallback, "b\u0301" + other, all, all, separate);
    }

    @Test
    void marksWithoutABaseCharacterAreSeparate() {
        FontFace second = face("\u0301\u0302\uFFFD");
        FontFace acute = face("\u0301");
        FontFallback fallback = FontFallback.of(acute, second, ALL).with(COMBINING_SEQUENCE);
        assertFaces(fallback, "\u0301\u0302", acute, second);
        assertFaces(fallback, "\u0302\u0301b\u0302\u0301", second, acute, ALL, ALL, ALL);
        // Neither half of a surrogate pair is a character on its own.
        assertFaces(fallback, "\uD83D\u0302\u0301", PRIMARY, second, acute);
        assertFaces(fallback, "b\u0301\uDE00\u0301\u0302b\uD83D", ALL, ALL, PRIMARY, acute, second, PRIMARY, PRIMARY);
    }

    // Candidates

    /** The candidates of all characters count, starting with the base character, even if the primary font has it. */
    @Test
    void candidatesCanDependOnTheCharacter() {
        FontFace other = face("bj\u0301\u0302");
        Map<Integer, List<FontFace>> faces = new HashMap<>(Map.of(
                (int) 'b', List.of(BOTH, other), ACUTE, List.of(MARKS, ALL), CIRCUMFLEX, List.of(ALL)));
        FontFallback fallback = codePoint -> faces.getOrDefault(codePoint, List.of());
        assertFaces(fallback.with(COMBINING_SEQUENCE), "b\u0301b\u0301\u0302", BOTH, BOTH, other, other, other);
        faces.put((int) 'b', List.of());
        assertFaces(fallback.with(COMBINING_SEQUENCE), "b\u0301\u0302", ALL, ALL, ALL);
        faces.put(ACUTE, List.of(MARKS));
        assertFaces(fallback.with(COMBINING_SEQUENCE), "b\u0301\u0302b\u0301", ALL, ALL, ALL, PRIMARY, MARKS);
    }

    @Test
    void unusableFontsAreSkipped() {
        Map<String, byte[]> withoutMetrics = tables("b\u0301");
        withoutMetrics.remove("hmtx");
        Map<String, byte[]> withoutCharacters = tables("b\u0301");
        withoutCharacters.remove("cmap");
        Map<String, byte[]> cff = FontFaceTest.cff("CFF ");
        cff.put("cmap", TextLineTest.cmap(new int[][] { { 'b', 1 }, { ACUTE, 1 } }));
        FontFallback fallback = FontFallback.of(
                face(cff), face(withoutMetrics), face(withoutCharacters), MARKS, BOTH);
        assertFaces(fallback.with(COMBINING_SEQUENCE), "b\u0301", BOTH, BOTH);
    }

    /** A malformed glyph is as final as for a single character. */
    @Test
    void malformedGlyphsAreNotHidden() {
        FontFace broken = face(new int[][] { { 'b', MALFORMED }, { ACUTE, ACCENT } });
        FontFallback fallback = FontFallback.of(broken, BOTH).with(COMBINING_SEQUENCE);
        assertThrows(FontFormatException.class, () -> layOut(fallback, "b\u0301"));
    }

    /** Records which candidates are requested and loaded. */
    private static FontFallback recording(List<String> events, FontFace... faces) {
        return codePoint -> {
            events.add(Integer.toHexString(codePoint));
            return () -> IntStream.range(0, faces.length).mapToObj(i -> {
                events.add("load " + i);
                return faces[i];
            }).iterator();
        };
    }

    @Test
    void asksOnceAndOnlyAsFarAsNecessary() {
        List<String> events = new ArrayList<>();
        FontFallback fallback = recording(events, MARKS, BOTH, ALL).with(COMBINING_SEQUENCE);
        String text = "b\u0301bb\u0301\u0301\u0301";
        assertFaces(fallback, text, BOTH, BOTH, PRIMARY, BOTH, BOTH, BOTH, BOTH);
        assertEquals(List.of("62", "load 0", "load 1"), events);
        resolve(PRIMARY, fallback, text); // Nothing is remembered between lines.
        assertEquals(List.of("62", "load 0", "load 1", "62", "load 0", "load 1"), events);

        // Another sequence continues where the first one stopped.
        events.clear();
        assertFaces(fallback, "b\u0301b\u0302\u0301\u0301b\u0301j",
                BOTH, BOTH, ALL, ALL, ALL, ALL, BOTH, BOTH, ALL);
        assertEquals(List.of("62", "load 0", "load 1", "load 2", "6a", "load 0", "load 1", "load 2"), events);
    }

    @Test
    void triesEverythingOnceIfNothingCoversTheSequence() {
        List<String> events = new ArrayList<>();
        FontFallback fallback = recording(events, MARKS, BOTH).with(COMBINING_SEQUENCE);
        assertFaces(fallback, "j\u0301j\u0301\u0301j\u0302j", PRIMARY, MARKS, PRIMARY, MARKS, MARKS, PRIMARY, MARKS,
                PRIMARY);
        assertEquals(List.of("6a", "load 0", "load 1", "301", "load 0", "load 1", "302", "load 0", "load 1"), events);
    }

    @Test
    void failuresOfTheApplicationArePassedOn() {
        IllegalStateException failure = new IllegalStateException();
        FontFallback fallback = _ -> { throw failure; };
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> resolve(PRIMARY, fallback.with(COMBINING_SEQUENCE), "b\u0301")));
    }

    // Variation selectors

    private static final Selector EMOJI = new Selector(0xFE0F, null, new int[][] { { HEART, HOOK } });
    private static final Selector TEXT = new Selector(0xFE0E, new int[][] { { HEART, 0 } }, null);

    @Test
    void supportedVariationsHavePriority() {
        FontFace plain = face("❤\u0301");
        FontFace onlyVariation = face(new int[][] { { HEART, BOX } }, EMOJI);
        FontFace complete = face(new int[][] { { HEART, BOX }, { ACUTE, ACCENT } }, EMOJI);
        String text = "❤\uFE0F\u0301❤\u0301";
        List<ResolvedGlyph> glyphs = assertFaces(plain,
                FontFallback.of(onlyVariation, complete).with(COMBINING_SEQUENCE), text,
                complete, complete, plain, plain);
        assertEquals(List.of(HOOK, ACCENT, BOX, ACCENT), glyphs.stream().map(ResolvedGlyph::glyphId).toList());
        assertEquals(List.of(0, 2, 3, 4), glyphs.stream().map(ResolvedGlyph::textIndex).toList());
        assertEquals(new Variation(0xFE0F, Support.ALTERNATE), glyphs.getFirst().variation().orElseThrow());
        assertEquals(2, glyphs.getFirst().textEnd());

        // Keeping the mark in the primary font would lose the variation.
        FontFallback separate = FontFallback.of(onlyVariation);
        assertFaces(plain, separate, text, onlyVariation, plain, plain, plain);
        assertFaces(plain, separate.with(COMBINING_SEQUENCE), text, onlyVariation, plain, plain, plain);
    }

    @Test
    void aMarkCandidateCanHaveOnlyTheAlternateGlyphForTheBase() {
        FontFace alternate = face(new int[][] { { ACUTE, ACCENT } }, EMOJI);
        assertEquals(0, alternate.glyphId(HEART));
        FontFallback fallback = codePoint -> codePoint == ACUTE ? List.of(alternate) : List.of();
        List<ResolvedGlyph> glyphs = assertFaces(fallback.with(COMBINING_SEQUENCE),
                "❤\uFE0F\u0301", alternate, alternate);
        assertEquals(HOOK, glyphs.getFirst().glyphId());
        assertEquals(Support.ALTERNATE, glyphs.getFirst().variation().orElseThrow().support());
    }

    @Test
    void unsupportedVariationsDoNotSplitTheSequence() {
        FontFace both = face("❤\u0301");
        FontFace textOnly = face(new int[][] { { HEART, BOX }, { ACUTE, ACCENT } }, TEXT);
        FontFallback fallback = FontFallback.of(MARKS, both, textOnly).with(COMBINING_SEQUENCE);
        List<ResolvedGlyph> glyphs = assertFaces(fallback, "❤\uFE0F\u0301❤\uFE0E\u0301",
                both, both, textOnly, textOnly);
        assertEquals(new Variation(0xFE0F, Support.UNSUPPORTED), glyphs.getFirst().variation().orElseThrow());
        assertEquals(new Variation(0xFE0E, Support.DEFAULT), glyphs.get(2).variation().orElseThrow());
        assertFaces(both, FontFallback.NONE.with(COMBINING_SEQUENCE), "❤\uFE0F\u0301", both, both);
    }

    /** Selectors are marks in Unicode, but never count as such. Those without a character are ignored. */
    @Test
    void selectorsBelongToTheCharacterBeforeThem() {
        FontFace accent = face(new int[][] { { 'b', BOX }, { ACUTE, ACCENT } },
                new Selector(0xE0100, null, new int[][] { { ACUTE, HOOK } }));
        FontFallback fallback = FontFallback.of(BOTH, accent).with(COMBINING_SEQUENCE);
        String selector = "\uDB40\uDD00"; // U+E0100
        List<ResolvedGlyph> glyphs = assertFaces(
                fallback, "b\u0301" + selector + "b\u0301", accent, accent, BOTH, BOTH);
        assertEquals(HOOK, glyphs.get(1).glyphId());
        assertEquals(4, glyphs.get(1).textEnd());

        glyphs = assertFaces(fallback, "b\uFE0F\uFE0E" + selector + "\u0301\uFE0F\uFE0Fb\uFE0F\uFE0F",
                BOTH, BOTH, PRIMARY);
        assertEquals(List.of(0, 5, 8), glyphs.stream().map(ResolvedGlyph::textIndex).toList());
        assertFaces(fallback, "\uFE0F\u0301b\uFE0F", BOTH, PRIMARY);
        assertFaces(fallback, "\uFE0F" + selector);
    }

    // Layout

    /** Marks can only be attached and stacked within a run. */
    @ParameterizedTest
    @EnumSource(FallbackStrategy.class)
    void sharedFontsAllowAttachments(FallbackStrategy strategy) throws FontFormatException {
        Map<String, byte[]> tables = tables("bj\u0301");
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 1, GdefTable.MARK));
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(0)), tagged("mkmk", feature(1))), offsets(
                        lookup(4, 0, simple(ACCENT, -2, 9, BOX, 3, 8)),
                        lookup(6, 0, simple(ACCENT, -2, 9, ACCENT, -1, 12)))));
        FontFace fallback = face(tables);
        TextLine line = TextLine.layOut(new ScaledFont(PRIMARY, 16), FontFallback.of(fallback).with(strategy),
                "bb\u0301\u0301b", Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "latn", "dflt",
                _ -> {});
        boolean isShared = strategy == COMBINING_SEQUENCE;
        assertEquals(List.of(PRIMARY, fallback, PRIMARY),
                line.runs().stream().map(run -> run.font().face()).toList());
        assertEquals(isShared ? List.of(0, 1, 4) : List.of(0, 2, 4),
                line.runs().stream().map(TextLine.Run::start).toList());
        assertEquals(isShared ? List.of(-1, -1, 1, 2, -1) : List.of(-1, -1, -1, 2, -1), line.glyphs().stream()
                .map(glyph -> glyph.attachment().map(MarkAttachment::base).orElse(-1)).toList());
        assertEquals(18, line.advanceWidth());
        assertEquals(PRIMARY, line.font().face());
    }

    // Limits

    @Test
    void longSequencesAreResolvedInLinearTime() {
        int count = 200_000;
        List<String> events = new ArrayList<>();
        FontFallback fallback = recording(events, MARKS, BOTH, ALL).with(COMBINING_SEQUENCE);
        List<String> texts = List.of("b" + "\u0301".repeat(count), "b\u0301".repeat(count),
                "\u0301".repeat(count), "b" + "\uFE0F".repeat(count) + "\u0301", "b\u0301\uFE0F".repeat(count));
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (String text : texts) {
                events.clear();
                assertEquals(text.chars().filter(unit -> unit != 0xFE0F).count(),
                        resolve(PRIMARY, fallback, text).size());
                assertTrue(events.size() <= 8, events.toString());
            }
        });
    }

    /** The cost of each sequence depends on its different characters, not on what was tried for others. */
    @Test
    void manyDifferentSequencesAreResolved() {
        int[] marks = IntStream.rangeClosed(0x300, 0x34E).toArray();
        StringBuilder text = new StringBuilder();
        for (int first : marks) {
            for (int second : marks) {
                for (int i = 0; i < 10; i++) {
                    text.append((char) ('a' + i)).appendCodePoint(first).appendCodePoint(second);
                }
            }
        }
        int[] calls = new int[1];
        FontFallback fallback = _ -> {
            calls[0]++;
            return List.of(MARKS, BOTH);
        };
        List<ResolvedGlyph> glyphs = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> resolve(PRIMARY, fallback.with(COMBINING_SEQUENCE), text.toString()));
        assertEquals(text.length(), glyphs.size());
        assertEquals(marks.length + 10, calls[0]);
    }

    // Helpers

    private static List<ResolvedGlyph> resolve(FontFace primary, FontFallback fallback, String text) {
        return ResolvedGlyph.resolve(primary, fallback, text);
    }

    private static List<ResolvedGlyph> assertFaces(FontFallback fallback, String text, FontFace... expected) {
        return assertFaces(PRIMARY, fallback, text, expected);
    }

    private static List<ResolvedGlyph> assertFaces(
            FontFace primary, FontFallback fallback, String text, FontFace... expected) {
        List<ResolvedGlyph> glyphs = resolve(primary, fallback, text);
        assertEquals(Arrays.asList(expected), glyphs.stream().map(ResolvedGlyph::face).toList());
        return glyphs;
    }

    private static TextLine layOut(FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(new ScaledFont(PRIMARY, 16), fallback, text, Kerning.NONE);
    }

    /** Creates a font with these characters. Marks have the glyph of the accent, and others that of the box. */
    private static FontFace face(String characters) {
        return face(tables(characters));
    }

    private static Map<String, byte[]> tables(String characters) {
        int[][] mappings = characters.codePoints().sorted()
                .mapToObj(codePoint -> new int[] { codePoint, CharacterResolver.isMark(codePoint) ? ACCENT : BOX })
                .toArray(int[][]::new);
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(mappings));
        return tables;
    }

    private static FontFace face(int[][] characters, Selector... selectors) {
        Map<String, byte[]> tables = TextLineTest.tables();
        Arrays.sort(characters, (first, second) -> Integer.compare(first[0], second[0]));
        byte[] cmap = TextLineTest.cmap(characters);
        tables.put("cmap", selectors.length == 0
                ? cmap : VariationSequencesTest.cmap(cmap, VariationSequencesTest.subtable(selectors)));
        return face(tables);
    }

    private static FontFace face(Map<String, byte[]> tables) {
        try {
            return FontFaceTest.face(tables);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
