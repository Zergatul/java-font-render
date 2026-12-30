package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Decides which glyphs a lookup skips, as if they were not in the text.
 *
 * @param flags   see {@link LayoutTable.Lookup#flags()}
 * @param gdef    source of glyph classes, if present
 * @param markSet the only marks that are not skipped, if there is such a set
 */
record GlyphFilter(int flags, int markAttachmentClass, Optional<GdefTable> gdef, Optional<CoverageTable> markSet) {

    static GlyphFilter create(LayoutTable.Lookup lookup, Optional<GdefTable> gdef, LayoutBudget budget)
            throws FontFormatException {
        int flags = lookup.flags();
        boolean ignoreMarks = (flags & LayoutTable.Lookup.IGNORE_MARKS) != 0;
        Optional<CoverageTable> markSet = !ignoreMarks && gdef.isPresent() && lookup.markFilteringSet().isPresent()
                ? Optional.of(budget.readCoverage(
                        gdef.get().markGlyphSet(lookup.markFilteringSet().getAsInt())))
                : Optional.empty();
        return new GlyphFilter(flags, lookup.markAttachmentClass(), gdef, markSet);
    }

    /** Returns the class of a glyph in {@code GDEF}, or 0 if the font does not specify it. */
    int classOf(int glyphId) {
        return gdef.isPresent() ? gdef.get().classOf(glyphId) : 0;
    }

    boolean skips(int glyphId) {
        return switch (classOf(glyphId)) {
            case GdefTable.BASE -> (flags & LayoutTable.Lookup.IGNORE_BASE_GLYPHS) != 0;
            case GdefTable.LIGATURE -> (flags & LayoutTable.Lookup.IGNORE_LIGATURES) != 0;
            case GdefTable.MARK -> skipsMark(glyphId);
            default -> false;
        };
    }

    /** GPOS can also identify marks from their anchors when GDEF has no glyph classes. */
    boolean skipsMark(int glyphId) {
        return (flags & LayoutTable.Lookup.IGNORE_MARKS) != 0 || excludesMark(glyphId);
    }

    /** Only the attachment class or filtering set applies when looking for the preceding mark. */
    boolean excludesMark(int glyphId) {
        if (markSet.isPresent()) { // takes precedence over the attachment class
            return markSet.get().index(glyphId) == CoverageTable.NOT_COVERED;
        }
        return markAttachmentClass != 0
                && (gdef.isPresent() ? gdef.get().markAttachmentClassOf(glyphId) : 0) != markAttachmentClass;
    }
}
