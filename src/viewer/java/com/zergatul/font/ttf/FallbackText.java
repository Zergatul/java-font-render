package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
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

    /** Returns the font of a glyph for the side panel. */
    static String source(TextRender render, PlacedGlyph glyph) {
        return render.isFallback(glyph) ? render.fallback().orElseThrow().name() + " (fallback)" : "Primary font";
    }
}
