package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * Lookups of one face for one selection of features. The tables are read on the first request for each part, and then
 * only applied to one line after another. Get it from a {@link LayoutPlanCache} to use it for several lines.
 *
 * <p>It has the values of the default instance. {@link FontInstance#vary} adjusts them to any other without reading
 * them again, so all instances and sizes of the face can use the same plan. It has nothing that depends on a text, such
 * as glyphs, limits that were used up or the choice of fallback fonts.
 *
 * <p>The result of reading a malformed table is as if the font did not have the feature. This is remembered like any
 * other, since the data of the font does not change.
 *
 * <p>A plan refers to its face, and therefore to the data of the whole font. It must not be used by several threads at
 * the same time.
 */
final class LayoutPlan {

    /**
     * Selected source of the kerning and all lookups in {@code GPOS} together.
     *
     * @param kerning source that is used, never {@link Kerning#AUTO}
     * @param gpos    has the kerning and the marks only if it is their source, and the requested features in any case.
     *                The values are those of the default instance.
     */
    record Positioning(Kerning kerning, Optional<GposPositioning> gpos) {}

    private final FontFace face;
    private final LayoutSettings settings;
    private Optional<GsubSubstitution> substitution; // null until it is requested
    private Positioning positioning; // null until it is requested

    /** Creates a plan without reading anything. */
    LayoutPlan(FontFace face, LayoutSettings settings) {
        this.face = Objects.requireNonNull(face, "face");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** Returns the substitutions, see {@link FontFace#gsubSubstitution(String, String, Substitutions)}. */
    Optional<GsubSubstitution> substitution() {
        if (substitution == null) {
            substitution = face.gsubSubstitution(settings.script(), settings.language(), settings.substitutions());
        }
        return substitution;
    }

    /** Returns the kerning, the positions of marks and those of the selected features. */
    Positioning positioning() {
        if (positioning == null) {
            positioning = readPositioning();
        }
        return positioning;
    }

    private Positioning readPositioning() {
        Kerning requested = settings.kerning();
        MarkPositioning marks = settings.marks();
        String script = settings.script();
        String language = settings.language();
        Optional<GposPositioning> gposKerning = requested == Kerning.GPOS || requested == Kerning.AUTO
                ? face.gposKerning(script, language)
                : Optional.empty();
        // Other features do not replace a missing kerning.
        boolean usesLegacy = gposKerning.isEmpty() && (requested == Kerning.LEGACY || requested == Kerning.AUTO)
                && face.hasLegacyKerning();
        Optional<GposPositioning> gpos = GposPositioning.combine(
                gposKerning, face.gposPositioning(script, language, settings.substitutions()));
        if (marks != MarkPositioning.NONE) {
            gpos = GposPositioning.combine(gpos, face.gposMarks(script, language));
        }
        if (marks == MarkPositioning.GPOS_STACKED) {
            gpos = GposPositioning.combine(gpos, face.gposStackedMarks(script, language));
        }
        return new Positioning(
                gposKerning.isPresent() ? Kerning.GPOS : usesLegacy ? Kerning.LEGACY : Kerning.NONE, gpos);
    }
}
