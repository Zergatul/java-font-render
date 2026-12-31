package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SegmentedTextTest {

    private static final String GRIN = "\uD83D\uDE00";

    @Test
    void mapsTheJoinedTextToSegments() {
        SegmentedText text = new SegmentedText(List.of("", "ab", "", "", GRIN + "c", "d", ""));
        assertEquals("ab" + GRIN + "cd", text.text());
        assertEquals(List.of(1, 1, 4, 4, 4, 5), IntStream.range(0, 6).mapToObj(text::segmentAt).toList());
        assertEquals(List.of(0, 0, 2, 2, 2, 5, 6), IntStream.range(0, 7).mapToObj(text::start).toList());
        assertEquals(List.of(0, 2, 2, 2, 5, 6, 6), IntStream.range(0, 7).mapToObj(text::end).toList());
        assertThrows(IndexOutOfBoundsException.class, () -> text.segmentAt(6));
        assertThrows(IndexOutOfBoundsException.class, () -> text.segmentAt(-1));
    }

    @Test
    void canBeEmpty() {
        assertEquals("", new SegmentedText(List.of()).text());
        assertEquals("", new SegmentedText(List.of("", "")).text());
        assertEquals(List.of(""), SegmentedText.of("").segments());
    }

    @Test
    void doesNotChange() {
        List<String> segments = new ArrayList<>(List.of("a", "b"));
        SegmentedText text = new SegmentedText(segments);
        segments.set(0, "c");
        assertEquals(List.of("a", "b"), text.segments());
        assertThrows(UnsupportedOperationException.class, () -> text.segments().add("c"));
        assertEquals(new SegmentedText(List.of("a", "b")), text);
        assertEquals(new SegmentedText(List.of("a", "b")).hashCode(), text.hashCode());
        // The boundary matters, although the text is the same.
        assertNotEquals(SegmentedText.of("ab"), text);
        assertThrows(NullPointerException.class, () -> new SegmentedText(Arrays.asList("a", null)));
        assertThrows(NullPointerException.class, () -> SegmentedText.of(null));
    }

    static Stream<Arguments> dividedCharacters() {
        return Stream.of(
                Arguments.of("a\uD83D", "\uDE00", "a surrogate pair"),
                Arguments.of("e", "\u0301", "a combining sequence, before the mark U+0301"),
                Arguments.of("e\u0301", "\u0302x", "a combining sequence, before the mark U+0302"),
                Arguments.of("\u0915", "\u093E", "a combining sequence, before the mark U+093E"), // spacing
                Arguments.of("a", "\u20DD", "a combining sequence, before the mark U+20DD"), // enclosing
                Arguments.of("\u200B", "\u0301", "a combining sequence, before the mark U+0301"), // format character
                Arguments.of("\uD83D", "\u0301", "a combining sequence, before the mark U+0301"), // unpaired
                Arguments.of("\u2764", "\uFE0F", "a variation sequence, before the selector U+FE0F"),
                Arguments.of("\u8FBB", "\uDB40\uDD00", "a variation sequence, before the selector U+E0100"),
                Arguments.of("a", "\u200Db", "a grapheme cluster, before U+200D"), // joiner
                Arguments.of("\uD83D\uDC69\u200D", "\uD83D\uDCBB", "a grapheme cluster, before U+1F4BB"),
                Arguments.of("\uD83D\uDC4D", "\uD83C\uDFFD", "a grapheme cluster, before U+1F3FD"), // skin tone
                Arguments.of("\uD83C\uDDE9", "\uD83C\uDDEA", "a grapheme cluster, before U+1F1EA"), // flag
                Arguments.of("\u1100", "\u1161", "a grapheme cluster, before U+1161")); // Hangul
    }

    @ParameterizedTest
    @MethodSource("dividedCharacters")
    void rejectsBoundariesWithinCharacters(String before, String after, String divided) {
        // The index is that of the joined text. An empty segment in between makes no difference.
        for (List<String> segments : List.of(List.of("xy", before, after), List.of("xy" + before, "", after))) {
            String message = assertThrows(
                    IllegalArgumentException.class, () -> new SegmentedText(segments)).getMessage();
            assertEquals("Segment boundary at index " + (2 + before.length()) + " of the text divides " + divided,
                    message);
        }
        assertDoesNotThrow(() -> new SegmentedText(List.of("xy", before + after, "z")));
    }

    @Test
    void reportsTheFirstInvalidBoundary() {
        String message = assertThrows(IllegalArgumentException.class,
                () -> new SegmentedText(List.of("a", "e", "\u0301", "o", "\u0302"))).getMessage();
        assertEquals("Segment boundary at index 2 of the text divides a combining sequence, before the mark U+0301",
                message);
    }

    @Test
    void acceptsBoundariesBetweenCharacters() {
        for (List<String> segments : List.of(
                List.of(GRIN, GRIN), List.of("e\u0301", "e"), List.of("\uDE00", "\uD83D"), List.of("a", "\uDE00"),
                List.of("\uD83C\uDDE9\uD83C\uDDEA", "\uD83C\uDDEB\uD83C\uDDF7"), // two flags
                List.of("f", "i"), List.of("a", " ", "b"), List.of("\u200B", "a"),
                // Nothing is divided at the start of the text.
                List.of("\u0301", "a"), List.of("", "\u0301a"), List.of("", "\uFE0F"))) {
            assertEquals(segments, new SegmentedText(segments).segments());
        }
    }

    @Test
    void manyBoundariesTakeLinearTime() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(200_000, new SegmentedText(Collections.nCopies(200_000, "a")).segmentAt(199_999) + 1);
            assertThrows(IllegalArgumentException.class,
                    () -> new SegmentedText(List.of("a" + "\u0301".repeat(500_000), "\u0301")));
        });
    }
}
