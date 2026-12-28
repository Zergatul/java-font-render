package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Decides which glyphs a lookup skips, as if they were not in the text.
 *
 * @param flags   see {@link LayoutTable.Lookup#flags()}
 * @param gdef    empty if no glyphs are skipped
 * @param markSet the only marks that are not skipped, if there is such a set
 */
record GlyphFilter(int flags, int markAttachmentClass, Optional<GdefTable> gdef, Optional<CoverageTable> markSet) {

    static GlyphFilter create(LayoutTable.Lookup lookup, Optional<GdefTable> gdef, LayoutBudget budget)
            throws FontFormatException {
        boolean ignoreMarks = (lookup.flags() & LayoutTable.Lookup.IGNORE_MARKS) != 0;
        Optional<CoverageTable> markSet = !ignoreMarks && gdef.isPresent() && lookup.markFilteringSet().isPresent()
                ? Optional.of(budget.readCoverage(
                        gdef.get().markGlyphSet(lookup.markFilteringSet().getAsInt())))
                : Optional.empty();
        return new GlyphFilter(lookup.flags(), lookup.markAttachmentClass(), gdef, markSet);
    }

    /** Returns the class of a glyph in {@code GDEF}, or 0 if the font does not specify it. */
    int classOf(int glyphId) {
        return gdef.map(table -> table.classOf(glyphId)).orElse(0);
    }

    boolean skips(int glyphId) {
        return switch (classOf(glyphId)) {
            case GdefTable.BASE -> (flags & LayoutTable.Lookup.IGNORE_BASE_GLYPHS) != 0;
            case GdefTable.LIGATURE -> (flags & LayoutTable.Lookup.IGNORE_LIGATURES) != 0;
            case GdefTable.MARK -> skipsMark(glyphId);
            default -> false;
        };
    }

    private boolean skipsMark(int glyphId) {
        if ((flags & LayoutTable.Lookup.IGNORE_MARKS) != 0) {
            return true;
        }
        if (markSet.isPresent()) { // takes precedence over the attachment class
            return markSet.get().index(glyphId) == CoverageTable.NOT_COVERED;
        }
        return markAttachmentClass != 0 && gdef.get().markAttachmentClassOf(glyphId) != markAttachmentClass;
    }
}
