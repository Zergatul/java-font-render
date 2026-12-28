package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PairAdjustment.GposSource;
import com.zergatul.font.ttf.PairAdjustment.LegacySource;
import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Describes kerning pairs for the canvas and the side panel. Placement is positive to the right and up.
 */
final class KerningText {

    /** Number of steps that are explained. Any more would hardly be read. */
    static final int MAX_STEPS = 12;

    /** Number of characters in the name of a ligature. */
    private static final int MAX_CHARACTERS = 6;

    private KerningText() {}

    /** Describes the sum of all steps in one line. */
    static String summary(TextRender render, KerningPair pair) {
        ValueRecord left = pair.leftValue();
        ValueRecord right = pair.rightValue();
        String names = name(render, pair.left()) + " + " + name(render, pair.right()) + ":  ";
        if (!pair.isAdjusted()) {
            return names + "not adjusted";
        }
        if (left.xPlacement() == 0 && left.yPlacement() == 0 && right.equals(ValueRecord.ZERO)) {
            return names + distance(render, pair.left(), left.xAdvance()); // by far the most common case
        }
        List<String> parts = new ArrayList<>();
        if (!left.equals(ValueRecord.ZERO)) {
            parts.add(name(render, pair.left()) + " " + values(left));
        }
        if (!right.equals(ValueRecord.ZERO)) {
            parts.add(name(render, pair.right()) + " " + values(right));
        }
        return names + String.join("  ·  ", parts);
    }

    /** Lists the source and values of every step, and how they add up in the pair and in the line. */
    static String details(TextRender render, KerningPair pair) {
        String left = name(render, pair.left());
        String right = name(render, pair.right());
        List<String> lines = new ArrayList<>();
        PlacedGlyph leftGlyph = render.glyphs().get(pair.left());
        if (render.isFallback(leftGlyph)) { // The indices of lookups and subtables mean nothing without the font.
            lines.add("Font:  " + FallbackText.source(render, leftGlyph));
        }
        int count = pair.steps().size();
        for (int i = 0; i < Math.min(count, MAX_STEPS); i++) {
            PairAdjustment step = pair.steps().get(i);
            lines.add((count > 1 ? i + 1 + ". " : "") + source(step.source()));
            lines.add(left + ":  " + values(step.leftValue()));
            // An absent value is not the same as zero, because the right glyph can then start another pair.
            lines.add(right + ":  " + step.rightValue().map(KerningText::values).orElse("no values"));
            if (KerningPair.isOverride(step)) {
                lines.add("Replaces the values above.");
            }
            if (count > 1) {
                lines.add("Sum so far:  " + left + " " + values(pair.leftValue(i + 1))
                        + ",  " + right + " " + values(pair.rightValue(i + 1)));
            }
            lines.add("");
        }
        if (count > MAX_STEPS) {
            lines.add("… " + (count - MAX_STEPS) + " more, " + left + " " + values(pair.leftValue())
                    + ",  " + right + " " + values(pair.rightValue()) + " in total");
            lines.add("");
        }
        if (pair.right() > pair.left() + 1) {
            int skipped = pair.right() - pair.left() - 1;
            // The kern table cannot skip anything by itself.
            boolean isLegacy = pair.steps().getFirst().source() instanceof LegacySource;
            lines.add(skipped + (isLegacy ? " mark" : " glyph") + (skipped == 1 ? "" : "s") + " in between skipped"
                    + (isLegacy ? "." : " by the lookup."));
        }
        lines.add("All kerning before " + right + ":  " + kerningBefore(render, pair.right()));
        return String.join("\n", lines);
    }

    /** Describes how far the pen position of a glyph is from where it would be with the other features alone. */
    private static String kerningBefore(TextRender render, int index) {
        double scale = TextRender.scaleOf(render.glyphs().get(index));
        List<PlacedGlyph> kerned = render.glyphs().subList(0, index).stream()
                .filter(glyph -> glyph.kerning() != 0).toList();
        if (kerned.stream().allMatch(glyph -> TextRender.scaleOf(glyph) == scale)) {
            return distance(render, index, kerned.stream().mapToLong(glyph -> glyph.glyph().kerning()).sum());
        }
        // Units of fonts with different units per em cannot be added up.
        return String.format(Locale.US, "%+.2f px", kerned.stream().mapToDouble(PlacedGlyph::kerning).sum());
    }

    private static String source(PairAdjustment.Source source) {
        return switch (source) {
            case GposSource gpos -> "GPOS lookup " + gpos.lookup() + ", subtable " + gpos.subtable()
                    + (gpos.isExtension() ? " (extension)" : "") + "\n" + match(gpos.classes());
            case LegacySource legacy -> "kern table, subtable " + legacy.subtable()
                    + (legacy.isOverride() ? " (override)" : "") + "\nListed glyph pair";
        };
    }

    private static String match(Optional<PairAdjustment.ClassPair> classes) {
        return classes.map(pair -> "Class pair:  left " + pair.left() + ", right " + pair.right())
                .orElse("Listed glyph pair");
    }

    static String values(ValueRecord value) {
        List<String> parts = new ArrayList<>();
        if (value.xAdvance() != 0) {
            parts.add("advance " + signed(value.xAdvance()));
        }
        if (value.xPlacement() != 0) {
            parts.add("x " + signed(value.xPlacement()));
        }
        if (value.yPlacement() != 0) {
            parts.add("y " + signed(value.yPlacement()));
        }
        return parts.isEmpty() ? "0" : String.join(", ", parts);
    }

    /** Describes a distance in the units of a glyph. */
    private static String distance(TextRender render, int index, long units) {
        return units == 0 ? "0 units" : String.format(Locale.US, "%+,d %s (%+.2f px)",
                units, Math.abs(units) == 1 ? "unit" : "units",
                units * TextRender.scaleOf(render.glyphs().get(index)));
    }

    private static String signed(int value) {
        return String.format(Locale.US, "%+,d", value);
    }

    /**
     * Returns the character, or its code point if it is not visible on its own. A ligature has several of them. If the
     * character has several glyphs, their number tells them apart.
     */
    static String name(TextRender render, int index) {
        List<ResolvedGlyph> characters = render.glyphs().get(index).glyph().characters();
        StringBuilder name = new StringBuilder();
        for (ResolvedGlyph character : characters.subList(0, Math.min(characters.size(), MAX_CHARACTERS))) {
            int codePoint = character.codePoint();
            name.append(GlyphInput.isPrintable(codePoint)
                    ? Character.toString(codePoint) : GlyphInput.format(codePoint));
        }
        return (characters.size() > MAX_CHARACTERS ? name + "…" : name.toString())
                + render.part(index).map(part -> " (" + part + ")").orElse("");
    }
}
