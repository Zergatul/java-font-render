package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Describes which characters of a line come from the fallback font, and which ones are in no font at all.
 */
final class FallbackText {

    /** Number of missing characters that are listed. */
    private static final int MAX_LISTED = 6;

    private FallbackText() {}

    /** Counts the glyphs from the fallback font, or returns empty if there are none. */
    static Optional<String> used(TextRender render) {
        long count = render.glyphs().stream().filter(render::isFallback).count();
        return count == 0 ? Optional.empty() : Optional.of(String.format(Locale.US, "%,d %s from %s",
                count, count == 1 ? "glyph" : "glyphs", render.fallback().orElseThrow().name()));
    }

    /** Lists the characters that appear as .notdef, or returns empty if there are none. */
    static Optional<String> missing(TextRender render) {
        List<Integer> codePoints = render.missingCodePoints();
        if (codePoints.isEmpty()) {
            return Optional.empty();
        }
        boolean hasFallback = render.fallback().isPresent();
        if (!hasFallback && !render.line().line().font().face().hasCharacterMap()) {
            return Optional.of(
                    "This font has no supported Unicode mapping, so all characters appear as .notdef (glyph 0).");
        }
        String list = codePoints.stream().limit(MAX_LISTED).map(GlyphInput::describe)
                .collect(Collectors.joining(", "));
        String more = codePoints.size() > MAX_LISTED ? " and " + (codePoints.size() - MAX_LISTED) + " more" : "";
        // Substitutions can replace even this glyph.
        boolean isNotdef = render.glyphs().stream().filter(TextRender::isMissing)
                .allMatch(glyph -> glyph.glyph().glyphId() == 0);
        return Optional.of((hasFallback ? "Neither in this font nor in the fallback" : "Not in this font")
                + (isNotdef ? ", shown as .notdef (glyph 0)" : "") + ": " + list + more
                + used(render).map(text -> "  ·  " + text).orElse(""));
    }

    /**
     * Explains how the fonts were selected, how many base characters are in the same font as their marks, and why the
     * selected glyph is where it is. The text has the same form for both strategies, to make them easy to compare.
     */
    static String strategy(TextRender render, OptionalInt selected) {
        return strategy(render) + (selected.isEmpty() ? "" : reason(render, render.glyphs().get(selected.getAsInt()))
                .map(reason -> "\nSelected:  " + reason).orElse(""));
    }

    private static String strategy(TextRender render) {
        String rule = switch (render.settings().fallbackStrategy()) {
            case CHARACTER -> "Every character uses the first font that has it.";
            case COMBINING_SEQUENCE -> "A base character and its marks use the first font that has all of them.";
        };
        if (render.fallback().isEmpty()) {
            return rule + "\nNo effect without a fallback font.";
        }
        FontFace primary = render.line().line().font().face();
        List<List<ResolvedGlyph>> sequences = markedSequences(render);
        int inPrimary = 0;
        int inFallback = 0;
        int split = 0;
        int incomplete = 0;
        for (List<ResolvedGlyph> sequence : sequences) {
            FontFace face = sequence.getFirst().face();
            if (sequence.stream().anyMatch(character -> character.glyphId() == 0)) {
                incomplete++;
            } else if (sequence.stream().anyMatch(character -> character.face() != face)) {
                split++;
            } else if (face == primary) {
                inPrimary++;
            } else {
                inFallback++;
            }
        }
        if (sequences.isEmpty()) {
            return rule + "\nThis text has no separate marks after a base character.";
        }
        List<String> parts = new ArrayList<>();
        addCount(parts, inPrimary, "primary");
        addCount(parts, inFallback, "fallback");
        addCount(parts, split, "split");
        addCount(parts, incomplete, "incomplete");
        return rule + String.format(Locale.US, "\n%,d %s with marks:  %s.", sequences.size(),
                sequences.size() == 1 ? "base character" : "base characters", String.join(", ", parts));
    }

    private static void addCount(List<String> parts, int count, String place) {
        if (count > 0) {
            parts.add(String.format(Locale.US, "%,d %s", count, place));
        }
    }

    /**
     * Explains why a glyph is not in the font that its character would have on its own, or why a mark is apart from its
     * base character. Returns empty if there is nothing special about it.
     */
    private static Optional<String> reason(TextRender render, PlacedGlyph glyph) {
        if (render.fallback().isEmpty()) {
            return Optional.empty();
        }
        List<ResolvedGlyph> characters = glyph.glyph().characters();
        FontFace primary = render.line().line().font().face();
        FontFallback fallback = FontFallback.of(render.fallback().get().face());
        for (ResolvedGlyph character : characters) {
            if (character.face() != primary && primary == character.variation()
                    .map(variation -> fallback.select(primary, character.codePoint(), variation.selector()))
                    .orElseGet(() -> fallback.select(primary, character.codePoint()))) {
                return Optional.of("also in the primary font, but kept together with its sequence.");
            }
        }
        ResolvedGlyph first = characters.getFirst();
        if (!CharacterResolver.isMark(first.codePoint()) || first.glyphId() == 0) {
            return Optional.empty();
        }
        return markedSequences(render).stream().filter(sequence -> sequence.contains(first))
                .map(List::getFirst).filter(base -> base.face() != first.face() && base.glyphId() != 0).findFirst()
                .map(base -> "uses a different font from " + GlyphInput.describe(List.of(base))
                        + ", so it cannot attach to it.");
    }

    /** Returns every base character of the line that has marks, together with them. */
    private static List<List<ResolvedGlyph>> markedSequences(TextRender render) {
        // Substitutions can move, combine and repeat characters.
        TreeMap<Integer, ResolvedGlyph> characters = new TreeMap<>();
        render.glyphs().forEach(glyph -> glyph.glyph().characters().forEach(
                character -> characters.put(character.textIndex(), character)));
        List<List<ResolvedGlyph>> sequences = new ArrayList<>();
        List<ResolvedGlyph> current = new ArrayList<>(); // starts with a base character, or is empty
        for (ResolvedGlyph character : characters.values()) {
            if (CharacterResolver.isMark(character.codePoint())) {
                if (!current.isEmpty()) {
                    current.add(character);
                }
                continue;
            }
            if (current.size() > 1) {
                sequences.add(current);
            }
            current = new ArrayList<>();
            if (CharacterResolver.isBase(character.codePoint())) {
                current.add(character);
            }
        }
        if (current.size() > 1) {
            sequences.add(current);
        }
        return sequences;
    }

    /** Returns the font of a glyph for the side panel. */
    static String source(TextRender render, PlacedGlyph glyph) {
        return render.isFallback(glyph) ? render.fallback().orElseThrow().name() + " (fallback)" : "Primary font";
    }
}
