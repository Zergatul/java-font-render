package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Describes for the side panel how the marks of a line are attached to their base glyphs and to each other.
 */
final class MarkText {

    /** Number of glyphs at the end of a chain that are listed. */
    static final int MAX_CHAIN = 6;

    /** Number of components of a ligature that are listed, and of marks for each of them. */
    static final int MAX_COMPONENTS = 6;
    static final int MAX_COMPONENT_MARKS = 4;

    private MarkText() {}

    /** Explains whether marks are attached, and how many of them have anchors for their base glyph. */
    static String summary(TextRender render) {
        if (render.settings().marks() == MarkPositioning.NONE) {
            return "Off. Marks follow the glyph before them.";
        }
        List<PlacedGlyph> fallback = render.glyphs().stream().filter(render::isFallback).toList();
        if (fallback.isEmpty()) {
            return summary(render, render.glyphs());
        }
        List<PlacedGlyph> primary = render.glyphs().stream().filter(glyph -> !render.isFallback(glyph)).toList();
        return (primary.isEmpty() ? "" : "Primary  ·  " + summary(render, primary) + "\n")
                + "Fallback  ·  " + summary(render, fallback);
    }

    /** Describes the marks of all glyphs from one font. */
    private static String summary(TextRender render, List<PlacedGlyph> glyphs) {
        if (glyphs.isEmpty()) {
            return "There are no glyphs.";
        }
        if (glyphs.getFirst().glyph().run().marks() == MarkPositioning.NONE) {
            return "This font has no usable GPOS anchors of marks for Latin.";
        }
        long marks = glyphs.stream().map(PlacedGlyph::glyph)
                .filter(glyph -> glyph.isZeroWidthMark() || glyph.attachment().isPresent()).count();
        List<MarkAttachment> attached = glyphs.stream().flatMap(glyph -> glyph.glyph().attachment().stream()).toList();
        if (marks == 0) {
            return "No marks among the glyphs.";
        }
        String text = String.format(Locale.US, "%,d of %,d %s attached (GPOS)",
                attached.size(), marks, marks == 1 ? "mark" : "marks");
        long components = attached.stream().filter(attachment -> attachment.anchors().component().isPresent()).count();
        if (components > 0) {
            text += String.format(Locale.US, ", %,d of them to %s", components,
                    components == 1 ? "a component of a ligature" : "components of ligatures");
        }
        if (render.settings().marks() != MarkPositioning.GPOS_STACKED) {
            return text + ".";
        }
        if (glyphs.getFirst().glyph().run().marks() != MarkPositioning.GPOS_STACKED) {
            return text + ". This font has no usable anchors between marks for Latin.";
        }
        long stacked = attached.stream()
                .filter(attachment -> render.glyphs().get(attachment.base()).glyph().isZeroWidthMark()).count();
        return text + ", " + describeStacked(stacked) + ".";
    }

    private static String describeStacked(long count) {
        return count == 0 ? "none of them to another mark"
                : String.format(Locale.US, "%,d of them to %s", count, count == 1 ? "another mark" : "other marks");
    }

    /** Describes the attachment of a glyph and the marks attached to it, or returns empty if there is neither. */
    static Optional<String> details(TextRender render, int index) {
        LineGlyph glyph = render.glyphs().get(index).glyph();
        List<String> lines = new ArrayList<>();
        if (glyph.attachment().isPresent()) {
            MarkAttachment attachment = glyph.attachment().get();
            MarkAttachment.Anchors anchors = attachment.anchors();
            boolean isStacked = render.isStacked(index);
            lines.add("Attached to " + (isStacked ? "mark " : "") + name(render, attachment.base())
                    + ", glyph "
                    + String.format(Locale.US, "%,d of %,d", attachment.base() + 1, render.glyphs().size()) + ".");
            if (isStacked) {
                lines.add("Chain:  " + chain(render, index));
            }
            anchors.component().ifPresent(component -> lines.add(describe(render, index, component)));
            lines.add("Anchors:  "
                    + (isStacked ? "earlier mark " : anchors.component().isPresent() ? "component " : "base ")
                    + format(anchors.base())
                    + ", mark " + format(anchors.mark()));
            lines.add("Mark class " + anchors.markClass() + ", GPOS lookup " + anchors.lookup()
                    + ", subtable " + anchors.subtable() + (anchors.isExtension() ? " (extension)" : ""));
        } else if (glyph.isZeroWidthMark()) {
            lines.add(render.settings().marks() == MarkPositioning.GPOS_STACKED
                    ? "Mark without anchors for the base glyph or mark before it."
                    : "Mark without anchors for a base glyph before it.");
        }
        marksOf(render, index).ifPresent(lines::add);
        lines.addAll(components(render, index));
        return lines.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", lines));
    }

    /** Tells which component of a ligature a mark is attached to, and why it is this one. */
    private static String describe(TextRender render, int index, MarkAttachment.Component component) {
        String text = String.format(Locale.US, "Component %,d of %,d", component.number(), component.count());
        if (component.markNumber() == 0) {
            return text + ", the last one, because the mark follows the whole glyph.";
        }
        LineGlyph glyph = render.glyphs().get(index).glyph();
        // The mark was skipped, so the characters of the ligature are on both sides of it.
        Optional<ResolvedGlyph> followed = render.glyphs().get(glyph.attachment().orElseThrow().base()).glyph()
                .characters().stream().filter(character -> character.textIndex() < glyph.textIndex())
                .reduce((_, last) -> last);
        String name = followed.map(character -> " (" + GlyphInput.name(character.codePoint()) + ")").orElse("");
        return component.markNumber() == component.number()
                ? text + name + ", which the mark follows in the text."
                : text + String.format(Locale.US, ", the last one with anchors. The mark follows number %,d%s.",
                        component.markNumber(), name);
    }

    /** Lists the marks that are attached to each component of a ligature. */
    private static List<String> components(TextRender render, int index) {
        TreeMap<Integer, List<Integer>> marks = new TreeMap<>();
        for (int i = index + 1; i < render.glyphs().size(); i++) {
            int mark = i;
            render.glyphs().get(i).glyph().attachment().filter(attachment -> attachment.base() == index)
                    .flatMap(attachment -> attachment.anchors().component()).ifPresent(component ->
                            marks.computeIfAbsent(component.number(), _ -> new ArrayList<>()).add(mark));
        }
        List<String> lines = new ArrayList<>();
        for (var entry : marks.entrySet()) {
            if (lines.size() == MAX_COMPONENTS) {
                lines.add(String.format(Locale.US, "… and %,d more", marks.size() - MAX_COMPONENTS));
                break;
            }
            List<Integer> own = entry.getValue();
            StringBuilder line = new StringBuilder(String.format(Locale.US, "Component %,d:  ", entry.getKey()));
            for (int i = 0; i < Math.min(own.size(), MAX_COMPONENT_MARKS); i++) {
                line.append(i == 0 ? "" : ", ").append(name(render, own.get(i)));
            }
            lines.add(own.size() <= MAX_COMPONENT_MARKS ? line.toString() : line + String.format(
                    Locale.US, " and %,d more", own.size() - MAX_COMPONENT_MARKS));
        }
        return lines;
    }

    /** Tells how many marks are attached to a glyph. For the start of a chain, all of its marks count. */
    private static Optional<String> marksOf(TextRender render, int index) {
        if (render.glyphs().get(index).glyph().attachment().isPresent()) {
            long marks = render.glyphs().stream().filter(other -> other.glyph().attachment()
                    .filter(attachment -> attachment.base() == index).isPresent()).count();
            return marks == 0 ? Optional.empty() : Optional.of(String.format(
                    Locale.US, "%,d %s attached to this one.", marks, marks == 1 ? "mark" : "marks"));
        }
        int[] roots = render.attachmentRoots();
        int marks = 0;
        int stacked = 0;
        for (int i = index + 1; i < roots.length; i++) {
            if (roots[i] == index) {
                marks++;
                stacked += render.isStacked(i) ? 1 : 0;
            }
        }
        return marks == 0 ? Optional.empty() : Optional.of(
                String.format(Locale.US, "%,d %s attached", marks, marks == 1 ? "mark" : "marks")
                        + (stacked == 0 ? "" : ", " + describeStacked(stacked)) + ".");
    }

    /** Lists the glyphs that lead to a mark. If there are too many, only the start and the last ones are shown. */
    private static String chain(TextRender render, int index) {
        int[] last = new int[MAX_CHAIN];
        int count = 0;
        while (render.glyphs().get(index).glyph().attachment().isPresent()) {
            if (count < MAX_CHAIN) {
                last[count] = index;
            }
            count++;
            index = render.glyphs().get(index).glyph().attachment().orElseThrow().base();
        }
        StringBuilder text = new StringBuilder(name(render, index));
        if (count > MAX_CHAIN) {
            text.append(" → …");
        }
        for (int i = Math.min(count, MAX_CHAIN) - 1; i >= 0; i--) {
            text.append(" → ").append(name(render, last[i]));
        }
        return text.toString();
    }

    /** Returns the name of a glyph, where a mark appears as its code point. It could hardly be read on its own. */
    private static String name(TextRender render, int index) {
        LineGlyph glyph = render.glyphs().get(index).glyph();
        return glyph.isZeroWidthMark() && !glyph.isLigature()
                ? GlyphInput.format(glyph.codePoint())
                        + render.part(index).map(part -> " (" + part + ")").orElse("")
                : KerningText.name(render, index);
    }

    private static String format(MarkAttachment.Anchor anchor) {
        return String.format(Locale.US, "(%,d, %,d)", anchor.x(), anchor.y()).replace("-", "−");
    }
}
