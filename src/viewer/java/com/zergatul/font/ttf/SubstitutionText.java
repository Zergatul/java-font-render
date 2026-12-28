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

    /**
     * Explains whether substitutions were applied and how many glyphs they changed. Selected features that a font does
     * not have are listed separately from those that make no difference for this text.
     */
    static String summary(TextRender render) {
        if (render.settings().substitutions().equals(Substitutions.NONE)) {
            return "Off. Every character has its own glyph.";
        }
        List<PlacedGlyph> fallback = render.glyphs().stream().filter(render::isFallback).toList();
        if (fallback.isEmpty()) {
            return summary(render, render.glyphs());
        }
        List<PlacedGlyph> primary = render.glyphs().stream().filter(glyph -> !render.isFallback(glyph)).toList();
        return (primary.isEmpty() ? "" : "Primary  ·  " + summary(render, primary) + "\n")
                + "Fallback  ·  " + summary(render, fallback);
    }

    /** Describes the substitutions of all glyphs from one font. */
    private static String summary(TextRender render, List<PlacedGlyph> glyphs) {
        Substitutions requested = render.settings().substitutions();
        boolean limited = glyphs.stream().anyMatch(glyph -> glyph.glyph().run().substitutionLimitReached());
        if (!limited && !glyphs.isEmpty() && glyphs.stream().allMatch(
                glyph -> glyph.glyph().run().substitutions().equals(Substitutions.NONE))) {
            return "This font has no usable " + (requested.equals(Substitutions.STANDARD)
                    ? "standard substitutions" : String.join(", ", requested.features())) + " for Latin.";
        }
        List<LineGlyph> expanded = glyphs.stream().map(PlacedGlyph::glyph).filter(LineGlyph::isExpanded).toList();
        long ligatures = glyphs.stream().map(PlacedGlyph::glyph)
                .filter(glyph -> glyph.isLigature() && !glyph.isExpanded()).count();
        long others = glyphs.stream().filter(glyph -> glyph.glyph().isSubstituted()).count()
                - ligatures - expanded.size();
        List<String> parts = new ArrayList<>();
        if (ligatures > 0) {
            parts.add(String.format(Locale.US, "%,d %s", ligatures, ligatures == 1 ? "ligature" : "ligatures"));
        }
        if (others > 0) {
            parts.add(String.format(Locale.US, "%,d single %s", others, others == 1 ? "glyph" : "glyphs"));
        }
        String substituted = parts.isEmpty() ? "" : String.join(" and ", parts) + " substituted";
        if (!expanded.isEmpty()) {
            substituted += (substituted.isEmpty() ? "" : ", ") + expansionSummary(expanded);
        }
        String changes = substituted.isEmpty() ? "No glyphs substituted (GSUB)." : substituted + " (GSUB).";
        if (!glyphs.isEmpty()) {
            FontFace face = glyphs.getFirst().glyph().font().face();
            List<ResolvedRun> runs = render.runs().stream().filter(run -> run.face() == face).toList();
            List<String> missing = new ArrayList<>(requested.features());
            missing.removeAll(runs.getFirst().usableFeatures()); // the same for all runs
            if (!missing.isEmpty()) {
                changes += " No usable " + String.join(", ", missing) + " in this font.";
            }
            List<String> ineffective = new ArrayList<>(requested.features());
            ineffective.removeAll(missing);
            runs.forEach(run -> ineffective.removeAll(run.effectiveFeatures()));
            // Without any changes, this is clear anyway. With the limit, it would only be a guess.
            if (!substituted.isEmpty() && !limited && !ineffective.isEmpty()) {
                changes += " No effect on this text: " + String.join(", ", ineffective) + ".";
            }
        }
        return limited ? changes + " Runs that exceeded the matching limit kept their original glyphs." : changes;
    }

    private static String expansionSummary(List<LineGlyph> expanded) {
        // A ligature may share only some of its characters. The output can even be shorter than the input.
        if (expanded.stream().anyMatch(LineGlyph::isLigature)) {
            return String.format(Locale.US, "%,d glyphs share source characters", expanded.size());
        }
        long characters = expanded.stream().mapToInt(LineGlyph::textIndex).distinct().count();
        return String.format(Locale.US, "%,d %s expanded into %,d glyphs",
                characters, characters == 1 ? "character" : "characters", expanded.size());
    }

    /** Lists the characters of a ligature, or of a glyph that comes from one, with their original glyphs. */
    static String ligature(LineGlyph glyph) {
        List<ResolvedGlyph> characters = glyph.characters();
        StringBuilder text = new StringBuilder(
                (glyph.isExpanded() ? "From a ligature of " : "Ligature of ") + characters.size() + " characters:");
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
