package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Consecutive glyphs of a line from the same font, before any outline is read.
 *
 * @param substitutions the ones that were applied. If the font has nothing usable, or if applying them would take too
 *                      long, this is {@link Substitutions#NONE}.
 * @param substitutionLimitReached whether the run was left unchanged because matching took too many steps
 */
record ResolvedRun(
        FontFace face, Substitutions substitutions, boolean substitutionLimitReached, List<SubstitutedGlyph> glyphs) {

    /**
     * Selects the fonts and glyphs for a line of text, see {@link ResolvedGlyph#resolve}, and applies substitutions to
     * the glyphs of each run. They never combine glyphs of different runs, even if these have the same font.
     *
     * @param script   see {@link LayoutTable#languageSystem}
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if the text cannot be a line, or if a tag is not valid
     */
    static List<ResolvedRun> resolve(
            FontFace primary, FontFallback fallback, String text, Substitutions requested, String script,
            String language) {
        List<ResolvedGlyph> characters = ResolvedGlyph.resolve(primary, fallback, text);
        // The substitutions are read only once for each face, no matter how many runs it has.
        Map<FontFace, Optional<GsubSubstitution>> substitutionByFace = new HashMap<>();
        List<ResolvedRun> runs = new ArrayList<>();
        int end;
        for (int start = 0; start < characters.size(); start = end) {
            FontFace face = characters.get(start).face();
            end = start + 1;
            while (end < characters.size() && characters.get(end).face() == face) {
                end++;
            }
            List<SubstitutedGlyph> glyphs = characters.subList(start, end).stream().map(SubstitutedGlyph::of).toList();
            Optional<GsubSubstitution> rules = requested == Substitutions.NONE
                    ? Optional.empty()
                    : substitutionByFace.computeIfAbsent(face, _ -> face.gsubSubstitution(script, language));
            Optional<List<SubstitutedGlyph>> substituted = rules.flatMap(substitution -> substitution.apply(glyphs));
            runs.add(new ResolvedRun(face, substituted.isPresent() ? requested : Substitutions.NONE,
                    rules.isPresent() && substituted.isEmpty(), substituted.orElse(glyphs)));
        }
        return runs;
    }
}
