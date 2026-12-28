package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Describes the substitutions of a line and of single glyphs for the side panel.
 */
final class SubstitutionText {

    /** Number of characters of a ligature that are listed. */
    static final int MAX_LISTED = 12;

    private SubstitutionText() {}

    /** Explains whether substitutions were applied and how many glyphs they changed. */
    static String summary(TextRender render) {
        if (render.settings().substitutions() == Substitutions.NONE) {
            return "Off. Every character has its own glyph.";
        }
        List<PlacedGlyph> fallback = render.glyphs().stream().filter(render::isFallback).toList();
        if (fallback.isEmpty()) {
            return summary(render.glyphs());
        }
        List<PlacedGlyph> primary = render.glyphs().stream().filter(glyph -> !render.isFallback(glyph)).toList();
        return (primary.isEmpty() ? "" : "Primary  ·  " + summary(primary) + "\n")
                + "Fallback  ·  " + summary(fallback);
    }

    /** Describes the substitutions of all glyphs from one font. */
    private static String summary(List<PlacedGlyph> glyphs) {
        boolean limited = glyphs.stream().anyMatch(glyph -> glyph.glyph().run().substitutionLimitReached());
        if (!limited && !glyphs.isEmpty() && glyphs.stream().allMatch(
                glyph -> glyph.glyph().run().substitutions() == Substitutions.NONE)) {
            return "This font has no usable standard substitutions for Latin.";
        }
        long ligatures = glyphs.stream().filter(glyph -> glyph.glyph().isLigature()).count();
        long others = glyphs.stream().filter(glyph -> glyph.glyph().isSubstituted()).count() - ligatures;
        List<String> parts = new ArrayList<>();
        if (ligatures > 0) {
            parts.add(String.format(Locale.US, "%,d %s", ligatures, ligatures == 1 ? "ligature" : "ligatures"));
        }
        if (others > 0) {
            parts.add(String.format(Locale.US, "%,d single %s", others, others == 1 ? "glyph" : "glyphs"));
        }
        String changes = parts.isEmpty() ? "No glyphs substituted (GSUB)."
                : String.join(" and ", parts) + " substituted (GSUB).";
        return limited ? changes + " Runs that exceeded the matching limit kept their original glyphs." : changes;
    }

    /** Lists the characters of a ligature with their original glyphs. */
    static String ligature(LineGlyph glyph) {
        List<ResolvedGlyph> characters = glyph.characters();
        StringBuilder text = new StringBuilder("Ligature of " + characters.size() + " characters:");
        for (ResolvedGlyph character : characters.subList(0, Math.min(characters.size(), MAX_LISTED))) {
            text.append("\n").append(GlyphInput.describe(character.codePoint(), character.variation()))
                    .append("  (").append(character.glyphId() == 0 ? "missing" : "glyph " + character.glyphId())
                    .append(")");
        }
        if (characters.size() > MAX_LISTED) {
            text.append("\n… and ").append(characters.size() - MAX_LISTED).append(" more");
        }
        return text.toString();
    }
}
