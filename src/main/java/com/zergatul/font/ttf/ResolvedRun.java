package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Consecutive glyphs of a line from the same font, before any outline is read.
 *
 * @param instance      the design that the glyphs are drawn and positioned with, which has no effect on their
 *                      selection. It is the same for all runs of a face.
 * @param substitutions the ones that were applied. If the font has nothing usable, or if applying them would take too
 *                      long, this is {@link Substitutions#NONE}. Some of the features can still be missing.
 * @param substitutionLimitReached whether the run was left unchanged because applying the substitutions exceeded any
 *                                 of the limits in {@link GsubSubstitution}
 * @param usableFeatures    tags of the requested features that the font supports, see
 *                          {@link GsubSubstitution#features()}
 * @param effectiveFeatures tags of those that changed any glyph of the run
 */
record ResolvedRun(
        FontInstance instance, Substitutions substitutions, boolean substitutionLimitReached,
        Set<String> usableFeatures, Set<String> effectiveFeatures, List<SubstitutedGlyph> glyphs) {

    /**
     * Selects the fonts and glyphs for a line of text, see {@link ResolvedGlyph#resolve}, and applies substitutions to
     * the glyphs of each run, which can change their number. They never combine glyphs of different runs, even
     * if these have the same font, nor those of different segments within a run.
     *
     * @param script   see {@link LayoutTable#languageSystem}
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if the text cannot be a line, or if a tag is not valid
     * @throws IllegalStateException    if the fallback returns an instance of another face than the requested one
     * @throws FontFormatException      if the fallback cannot provide the instance of a face
     */
    static List<ResolvedRun> resolve(
            FontInstance primary, FontFallback fallback, String text, Substitutions requested, String script,
            String language) throws FontFormatException {
        return resolve(primary, fallback, text,
                new LayoutSettings(Kerning.NONE, requested, MarkPositioning.NONE, script, language),
                new LayoutPlanCache(0));
    }

    /**
     * Resolves a single string, see {@link #resolve(FontInstance, FontFallback, SegmentedText, LayoutSettings,
     * LayoutPlanCache)}.
     */
    static List<ResolvedRun> resolve(
            FontInstance primary, FontFallback fallback, String text, LayoutSettings settings, LayoutPlanCache plans)
            throws FontFormatException {
        return resolve(primary, fallback, SegmentedText.of(text), settings, plans);
    }

    /**
     * Returns the same as {@link #resolve(FontInstance, FontFallback, String, Substitutions, String, String)}, also for
     * a text of several segments.
     *
     * @param settings only the {@linkplain LayoutSettings#appliedSubstitutions() applied substitutions}, script and
     *                 language affect the result. The others select the plans, so use the same for
     *                 {@link TextLine#layOutResolved}.
     * @param plans    has lookups of earlier lines, and receives those that are missing
     */
    static List<ResolvedRun> resolve(
            FontInstance primary, FontFallback fallback, SegmentedText text, LayoutSettings settings,
            LayoutPlanCache plans) throws FontFormatException {
        Substitutions requested = settings.appliedSubstitutions();
        List<ResolvedGlyph> characters = ResolvedGlyph.resolve(primary.face(), fallback, text);
        // Instances and lookups are requested only once for each face, no matter how many runs it has, whether the
        // answers would differ or what the cache keeps. The primary face is often the only one.
        FaceRules primaryRules = null;
        Map<FontFace, FaceRules> otherRules = new HashMap<>();
        GsubSubstitution.ExpansionBudget budget = new GsubSubstitution.ExpansionBudget();
        List<ResolvedRun> runs = new ArrayList<>(1);
        int end;
        for (int start = 0; start < characters.size(); start = end) {
            FontFace face = characters.get(start).face();
            end = start + 1;
            while (end < characters.size() && characters.get(end).face() == face) {
                end++;
            }
            boolean isPrimary = face == primary.face();
            FaceRules rules = isPrimary ? primaryRules : otherRules.get(face);
            if (rules == null) {
                rules = FaceRules.select(isPrimary ? primary : instance(fallback, face), settings, plans);
                if (isPrimary) {
                    primaryRules = rules;
                } else {
                    otherRules.put(face, rules);
                }
            }
            SubstitutedGlyph[] single = new SubstitutedGlyph[end - start];
            for (int i = 0; i < single.length; i++) {
                single[i] = SubstitutedGlyph.of(characters.get(start + i));
            }
            List<SubstitutedGlyph> glyphs = List.of(single);
            if (rules.substitution.isEmpty()) {
                runs.add(new ResolvedRun(rules.instance, Substitutions.NONE, false, Set.of(), Set.of(), glyphs));
                continue;
            }
            GsubSubstitution substitution = rules.substitution.get();
            List<String> effective = new ArrayList<>();
            Optional<List<SubstitutedGlyph>> substituted = substitution.apply(glyphs, effective::add, budget);
            runs.add(new ResolvedRun(rules.instance, substituted.isPresent() ? requested : Substitutions.NONE,
                    substituted.isEmpty(), substitution.featureSet(),
                    effective.isEmpty() ? Set.of() : Set.copyOf(effective), substituted.orElse(glyphs)));
        }
        return runs;
    }

    private static FontInstance instance(FontFallback fallback, FontFace face) throws FontFormatException {
        FontInstance instance = fallback.instance(face);
        if (instance.face() != face) {
            throw new IllegalStateException("The fallback returned an instance of another face");
        }
        return instance;
    }

    /** What all runs of a face have in common. */
    private record FaceRules(FontInstance instance, Optional<GsubSubstitution> substitution) {

        static FaceRules select(FontInstance instance, LayoutSettings settings, LayoutPlanCache plans) {
            return new FaceRules(instance, settings.appliedSubstitutions().equals(Substitutions.NONE)
                    ? Optional.empty() : plans.plan(instance.face(), settings).substitution());
        }
    }

    FontFace face() {
        return instance.face();
    }
}
