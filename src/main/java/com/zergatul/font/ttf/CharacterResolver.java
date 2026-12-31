package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Selects the fonts and glyphs for the characters of one line, see {@link ResolvedGlyph#resolve}. Choices are only
 * remembered for this line, so it must not be used again.
 */
final class CharacterResolver {

    private static final int NO_SELECTOR = 0;

    /** Character with the selector that belongs to it, or a selector on its own, which is ignored. */
    private record Sequence(int codePoint, int selector) {

        static Sequence at(String text, int index) {
            int codePoint = text.codePointAt(index);
            return new Sequence(codePoint, selectorAfter(text, index, codePoint));
        }

        /** Returns the selector that belongs to the character at an index, or {@link #NO_SELECTOR}. */
        static int selectorAfter(String text, int index, int codePoint) {
            int next = index + Character.charCount(codePoint);
            boolean hasSelector = next < text.length() && Variation.isSelector(text.codePointAt(next))
                    && !Variation.isSelector(codePoint) && Character.getType(codePoint) != Character.SURROGATE;
            return hasSelector ? text.codePointAt(next) : NO_SELECTOR;
        }

        /** Returns the number of UTF-16 code units. */
        int length() {
            return length(codePoint, selector);
        }

        static int length(int codePoint, int selector) {
            return Character.charCount(codePoint) + (selector == NO_SELECTOR ? 0 : Character.charCount(selector));
        }

        boolean isIgnored() {
            return Variation.isSelector(codePoint);
        }
    }

    private record Choice(Optional<Variation> variation, FontFace face, int glyphId) {

        static Choice of(FontFace face, Sequence sequence) {
            if (sequence.selector() == NO_SELECTOR) {
                return new Choice(Optional.empty(), face, face.glyphId(sequence.codePoint()));
            }
            VariationGlyph glyph = face.variation(sequence.codePoint(), sequence.selector());
            return new Choice(
                    Optional.of(new Variation(sequence.selector(), glyph.support())), face, glyph.glyphId());
        }

        /** Tells whether any font supports the variation. It is false without a selector. */
        boolean isSupportedVariation() {
            return variation.isPresent() && variation.get().support() != Variation.Support.UNSUPPORTED;
        }
    }

    private final FontFace primary;
    private final FontFallback fallback;
    private final boolean keepsMarks;
    private int segmentIndex;
    private final Map<Sequence, Choice> choices = new HashMap<>(); // without most characters of the primary font

    // Only used if marks are kept with their base characters
    private final Map<Integer, Candidates> candidates;
    private final Map<List<Sequence>, Optional<FontFace>> sharedFaces;

    CharacterResolver(FontFace primary, FontFallback fallback) {
        this.primary = primary;
        keepsMarks = fallback.strategy() == FallbackStrategy.COMBINING_SEQUENCE;
        candidates = keepsMarks ? new HashMap<>() : Map.of();
        sharedFaces = keepsMarks ? new HashMap<>() : Map.of();
        // The same candidates are needed for single characters and for different sequences.
        this.fallback = !keepsMarks ? fallback : codePoint -> candidates.computeIfAbsent(
                codePoint, _ -> new Candidates(fallback.candidates(codePoint)));
    }

    /** Tells whether a character is a combining mark. Variation selectors are not, although Unicode counts them. */
    static boolean isMark(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK ->
                    !Variation.isSelector(codePoint);
            default -> false;
        };
    }

    /** Tells whether the marks after a character belong to it. */
    static boolean isBase(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK,
                 Character.FORMAT, Character.SURROGATE -> false;
            default -> true;
        };
    }

    /** @param input does not contain any control characters */
    List<ResolvedGlyph> resolve(SegmentedText input) {
        String text = input.text();
        List<ResolvedGlyph> glyphs = new ArrayList<>(text.length());
        int next;
        for (int index = 0; index < text.length(); index = next) {
            // A base, its selectors and its marks always belong to the same segment. Skip empty segments too.
            while (index >= input.end(segmentIndex)) {
                segmentIndex++;
            }
            int codePoint = text.codePointAt(index);
            int selector = Sequence.selectorAfter(text, index, codePoint);
            next = index + Sequence.length(codePoint, selector);
            if (Variation.isSelector(codePoint)) {
                continue;
            }
            if (keepsMarks && isBase(codePoint)) {
                int end = endOfMarks(text, next);
                if (end > next) {
                    resolveMarked(text, index, end, glyphs);
                    next = end;
                    continue;
                }
            }
            glyphs.add(glyph(codePoint, selector, index));
        }
        return glyphs;
    }

    /** Resolves a character without regard to others. */
    private ResolvedGlyph glyph(int codePoint, int selector, int index) {
        // A custom select() can choose a different face even for characters the primary has. Remember its first
        // answer. With combining sequences we use our own selector over the caller's candidates.
        if (selector == NO_SELECTOR && (fallback == FontFallback.NONE || keepsMarks)) {
            int glyphId = primary.glyphId(codePoint);
            if (glyphId != 0) {
                return new ResolvedGlyph(codePoint, Optional.empty(), index, primary, glyphId, segmentIndex);
            }
        }
        Sequence sequence = new Sequence(codePoint, selector);
        return glyph(sequence, index, choose(sequence));
    }

    /** Returns the index after the last mark that follows directly, where ignored selectors do not count. */
    private static int endOfMarks(String text, int start) {
        int end = start;
        int next;
        for (int index = start; index < text.length(); index = next) {
            Sequence sequence = Sequence.at(text, index);
            next = index + sequence.length();
            if (isMark(sequence.codePoint())) {
                end = next;
            } else if (!sequence.isIgnored()) {
                break;
            }
        }
        return end;
    }

    /** Resolves a base character with its marks, in the same font if there is one for all of them. */
    private void resolveMarked(String text, int start, int end, List<ResolvedGlyph> glyphs) {
        Set<Sequence> different = new LinkedHashSet<>(); // Repeated marks make no difference.
        Sequence sequence;
        for (int index = start; index < end; index += sequence.length()) {
            sequence = Sequence.at(text, index);
            if (!sequence.isIgnored()) {
                different.add(sequence);
            }
        }
        List<Sequence> key = List.copyOf(different);
        Optional<FontFace> shared = sharedFaces.get(key);
        if (shared == null) {
            shared = findShared(key);
            sharedFaces.put(key, shared);
        }
        for (int index = start; index < end; index += sequence.length()) {
            sequence = Sequence.at(text, index);
            if (!sequence.isIgnored()) {
                glyphs.add(glyph(sequence, index,
                        shared.isPresent() ? Choice.of(shared.get(), sequence) : choose(sequence)));
            }
        }
    }

    /** Finds the first font that covers all characters, starting with the primary one. */
    private Optional<FontFace> findShared(List<Sequence> sequences) {
        // Without a font that supports a variation, the selector has no effect on the selection.
        Set<Sequence> variations = new HashSet<>();
        for (Sequence sequence : sequences) {
            if (sequence.selector() != NO_SELECTOR && choose(sequence).isSupportedVariation()) {
                variations.add(sequence);
            }
        }
        if (covers(primary, sequences, variations)) {
            return Optional.of(primary);
        }
        Set<FontFace> tried = new HashSet<>();
        for (Sequence sequence : sequences) {
            for (FontFace face : fallback.candidates(sequence.codePoint())) {
                if (tried.add(face) && face.supportsTextLines() && covers(face, sequences, variations)) {
                    return Optional.of(face);
                }
            }
        }
        return Optional.empty();
    }

    /** @param variations those of the sequences that the face has to support, instead of only their characters */
    private static boolean covers(FontFace face, List<Sequence> sequences, Set<Sequence> variations) {
        for (Sequence sequence : sequences) {
            if (sequence.selector() == NO_SELECTOR) {
                if (face.glyphId(sequence.codePoint()) == 0) {
                    return false;
                }
            } else {
                // A candidate offered only for another character can map this variation without mapping the
                // ordinary character. Check the glyph we would actually use, even if support is not required.
                VariationGlyph glyph = face.variation(sequence.codePoint(), sequence.selector());
                if (glyph.glyphId() == 0 || (variations.contains(sequence) && !glyph.isSupported())) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Selects the font for a character without regard to others. */
    private Choice choose(Sequence sequence) {
        return choices.computeIfAbsent(sequence, _ -> Choice.of(sequence.selector() == NO_SELECTOR
                ? fallback.select(primary, sequence.codePoint())
                : fallback.select(primary, sequence.codePoint(), sequence.selector()), sequence));
    }

    private ResolvedGlyph glyph(Sequence sequence, int index, Choice choice) {
        return new ResolvedGlyph(
                sequence.codePoint(), choice.variation(), index, choice.face(), choice.glyphId(), segmentIndex);
    }

    /**
     * Candidates for one character. They can be iterated repeatedly, but are taken from the application only once, and
     * only as far as they are needed.
     */
    private static final class Candidates implements Iterable<FontFace> {

        private final Iterator<FontFace> source;
        private final List<FontFace> taken = new ArrayList<>();

        Candidates(Iterable<FontFace> faces) {
            source = faces.iterator();
        }

        @Override
        public Iterator<FontFace> iterator() {
            return new Iterator<>() {
                private int next;

                @Override
                public boolean hasNext() {
                    return next < taken.size() || source.hasNext();
                }

                @Override
                public FontFace next() {
                    if (next == taken.size()) {
                        taken.add(source.next());
                    }
                    return taken.get(next++);
                }
            };
        }
    }
}
