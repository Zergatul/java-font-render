package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Describes for the side panel how the marks of a line are attached to their base glyphs.
 */
final class MarkText {

    private MarkText() {}

    /** Explains whether marks are attached, and how many of them have anchors for their base glyph. */
    static String summary(TextRender render) {
        if (render.settings().marks() == MarkPositioning.NONE) {
            return "Off. Marks follow the glyph before them.";
        }
        List<PlacedGlyph> fallback = render.glyphs().stream().filter(render::isFallback).toList();
        if (fallback.isEmpty()) {
            return summary(render.glyphs());
        }
        List<PlacedGlyph> primary = render.glyphs().stream().filter(glyph -> !render.isFallback(glyph)).toList();
        return (primary.isEmpty() ? "" : "Primary  ·  " + summary(primary) + "\n")
                + "Fallback  ·  " + summary(fallback);
    }

    /** Describes the marks of all glyphs from one font. */
    private static String summary(List<PlacedGlyph> glyphs) {
        if (glyphs.isEmpty()) {
            return "There are no glyphs.";
        }
        if (glyphs.getFirst().glyph().run().marks() == MarkPositioning.NONE) {
            return "This font has no usable GPOS anchors of marks for Latin.";
        }
        long marks = glyphs.stream().map(PlacedGlyph::glyph)
                .filter(glyph -> glyph.isZeroWidthMark() || glyph.attachment().isPresent()).count();
        long attached = glyphs.stream().filter(glyph -> glyph.glyph().attachment().isPresent()).count();
        return marks == 0 ? "No marks among the glyphs."
                : String.format(Locale.US, "%,d of %,d %s attached (GPOS).",
                        attached, marks, marks == 1 ? "mark" : "marks");
    }

    /** Describes the attachment of a mark or the marks of a base glyph, or returns empty if there is neither. */
    static Optional<String> details(TextRender render, int index) {
        LineGlyph glyph = render.glyphs().get(index).glyph();
        if (glyph.attachment().isPresent()) {
            MarkAttachment attachment = glyph.attachment().get();
            MarkAttachment.Anchors anchors = attachment.anchors();
            return Optional.of("Attached to " + KerningText.name(render, attachment.base()) + ", glyph "
                    + String.format(Locale.US, "%,d of %,d", attachment.base() + 1, render.glyphs().size()) + ".\n"
                    + "Anchors:  base " + format(anchors.base()) + ", mark " + format(anchors.mark()) + "\n"
                    + "Mark class " + anchors.markClass() + ", GPOS lookup " + anchors.lookup()
                    + ", subtable " + anchors.subtable() + (anchors.isExtension() ? " (extension)" : ""));
        }
        if (glyph.isZeroWidthMark()) {
            return Optional.of("Mark without anchors for a base glyph before it.");
        }
        long marks = render.glyphs().stream().filter(other -> other.glyph().attachment()
                .filter(attachment -> attachment.base() == index).isPresent()).count();
        return marks == 0 ? Optional.empty()
                : Optional.of(String.format(Locale.US, "%,d %s attached.", marks, marks == 1 ? "mark" : "marks"));
    }

    private static String format(MarkAttachment.Anchor anchor) {
        return String.format(Locale.US, "(%,d, %,d)", anchor.x(), anchor.y()).replace("-", "−");
    }
}
