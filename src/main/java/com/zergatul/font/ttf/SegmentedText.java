package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text of a line that consists of consecutive segments, for example to give each of them its own color. The line is
 * laid out as a whole, but no ligature combines characters of different segments, so that every glyph belongs to
 * exactly one of them.
 *
 * <p>This only has the positions of the boundaries. What a segment stands for is up to the application, and a boundary
 * has the same effect whether the segments next to it look different or not. It is not possible within characters that
 * belong together, see {@link #SegmentedText(List)}.
 *
 * <p>Instances do not change and compare by their segments.
 */
public final class SegmentedText {

    /** An extended grapheme cluster of Unicode, as far as this Java version knows its characters. */
    static final Pattern GRAPHEME = Pattern.compile("\\X");

    private final List<String> segments;
    private final String text;
    private final int[] starts; // of each segment in the text

    /**
     * Joins segments without anything between them. Each of them can be empty, and so can the list.
     *
     * <p>Every boundary between characters has to be one between extended grapheme clusters. Segments can therefore
     * not start in the middle of a surrogate pair, of a base character with its combining marks, of an emoji sequence
     * or a flag, or of a syllable that Unicode does not divide. They cannot start with a combining mark or a variation
     * selector either, whatever comes before it. Only the start of the text can have such characters, as in a single
     * string.
     *
     * @param segments consecutive parts of the line, copied in order
     * @throws IllegalArgumentException if a boundary is within characters that belong together. The message has its
     *                                  index in the joined text.
     */
    public SegmentedText(List<String> segments) {
        this.segments = List.copyOf(segments);
        text = this.segments.size() == 1 ? this.segments.getFirst() : String.join("", this.segments);
        starts = new int[this.segments.size()];
        int start = 0;
        for (int i = 0; i < starts.length; i++) {
            starts[i] = start;
            start += this.segments.get(i).length();
        }
        if (starts.length > 1) {
            checkBoundaries();
        }
    }

    /**
     * Creates a text with a single segment, which is laid out like the string alone.
     *
     * @param text complete line
     * @return a single segment containing the text
     */
    public static SegmentedText of(String text) {
        return new SegmentedText(List.of(text));
    }

    private void checkBoundaries() {
        Matcher grapheme = GRAPHEME.matcher(text);
        int boundary = 0; // between clusters, the first one that is not before the segment
        for (int i = 1; i < starts.length; i++) {
            int start = starts[i];
            if (start == 0 || start == text.length()) {
                continue; // Nothing is divided there.
            }
            while (boundary < start && grapheme.find()) {
                boundary = grapheme.end();
            }
            String divided = dividedAt(start, boundary != start);
            if (divided != null) {
                throw new IllegalArgumentException(
                        "Segment boundary at index " + start + " of the text divides " + divided);
            }
        }
    }

    /** Describes what a boundary divides, or returns null if it is allowed. */
    private String dividedAt(int index, boolean isInCluster) {
        if (Character.isLowSurrogate(text.charAt(index)) && Character.isHighSurrogate(text.charAt(index - 1))) {
            return "a surrogate pair";
        }
        int codePoint = text.codePointAt(index);
        if (Variation.isSelector(codePoint)) {
            return String.format("a variation sequence, before the selector U+%04X", codePoint);
        }
        // Unicode allows a boundary before a mark without a base character, for example after a format character.
        if (CharacterResolver.isMark(codePoint)) {
            return String.format("a combining sequence, before the mark U+%04X", codePoint);
        }
        return isInCluster ? String.format("a grapheme cluster, before U+%04X", codePoint) : null;
    }

    /** {@return the segments in the order of the text} The list is unmodifiable. */
    public List<String> segments() {
        return segments;
    }

    /** {@return all segments together, which is the text that is laid out} */
    public String text() {
        return text;
    }

    /**
     * {@return the index of the first UTF-16 code unit of a segment in the {@linkplain #text() joined text}}
     *
     * @param segmentIndex zero-based segment number
     * @throws IndexOutOfBoundsException if there is no such segment
     */
    public int start(int segmentIndex) {
        return starts[segmentIndex];
    }

    /** Returns the index after the last UTF-16 code unit of a segment in the text. */
    int end(int segmentIndex) {
        return starts[segmentIndex] + segments.get(segmentIndex).length();
    }

    /**
     * Returns the index of the segment that contains a UTF-16 code unit of the text, which is never an empty one.
     *
     * @throws IndexOutOfBoundsException if there is no such code unit
     */
    int segmentAt(int textIndex) {
        Objects.checkIndex(textIndex, text.length());
        int found = Arrays.binarySearch(starts, textIndex);
        if (found < 0) {
            return -found - 2;
        }
        while (found + 1 < starts.length && starts[found + 1] == textIndex) {
            found++; // Only the last segment with the same start is not empty.
        }
        return found;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SegmentedText that && segments.equals(that.segments);
    }

    @Override
    public int hashCode() {
        return segments.hashCode();
    }

    @Override
    public String toString() {
        return segments.toString();
    }
}
