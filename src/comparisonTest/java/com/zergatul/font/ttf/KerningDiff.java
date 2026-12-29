package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Compares lines with the glyphs from HarfBuzz in font units, without any tolerance. Known differences in what both
 * use as the advance width of a glyph are calculated from the font, so even these glyphs are compared:
 *
 * <ul>
 * <li>The library takes the advance width from the component that a composite glyph selects with USE_MY_METRICS.
 *     HarfBuzz always uses the one of the glyph itself.
 * <li>HarfBuzz always sets the advance of marks to 0 after positioning, where {@code GDEF} decides what is a mark. The
 *     library only does so if it attaches marks, and otherwise keeps their advance.
 * </ul>
 *
 * <p>The placement of an attached mark makes up for all advances since its base glyph, so it changes together with
 * them. If it is attached to another mark, it follows the correction of that one.
 *
 * <p>HarfBuzz also divides legacy adjustments between both glyphs of a pair and moves the origin of the right one to
 * make up for it, while the library only adjusts the left advance. The result looks the same, so lines with legacy
 * kerning are compared by the origins of their glyphs. Marks between both glyphs that are not attached stay where the
 * pen is, which is a different place then. This is calculated from the pairs. In all other lines, the placement and
 * advance of every glyph have to be equal. The end of the line always has to be the same.
 *
 * <p>Every glyph also has to come from the same position in the text, which is the one of the first code point for a
 * ligature.
 */
final class KerningDiff {

    /** Values of one glyph. With legacy kerning, x and y are relative to the start of the line and the rest is 0. */
    private record Values(int glyphId, int cluster, long x, long y, long xAdvance, long yAdvance) {

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "glyph %5d  code point %3d  x %6d  y %6d  advance %6d%s",
                    glyphId, cluster, x, y, xAdvance, yAdvance == 0 ? "" : ", vertical " + yAdvance);
        }
    }

    private final HmtxTable hmtx;
    private final TableDirectory font;
    private final Optional<GdefTable> gdef;

    /** Reads the tables that explain the differences in advance widths. */
    KerningDiff(TableDirectory font) throws FontFormatException {
        FontReader profile = font.open(MaxpTable.TAG);
        MaxpTable maxp = font.isCff() ? MaxpTable.readCff(profile) : MaxpTable.read(profile);
        hmtx = HmtxTable.read(font.open(HmtxTable.TAG), HheaTable.read(font.open(HheaTable.TAG)), maxp);
        this.font = font;
        gdef = font.find(GdefTable.TAG).isPresent()
                ? Optional.of(GdefTable.read(font.open(GdefTable.TAG)))
                : Optional.empty();
    }

    /**
     * Describes all differences in one line, or returns an empty string if there are none.
     *
     * @param trace kerning of the line, which is listed next to the affected glyphs
     */
    String compare(String text, TextLine line, List<PairAdjustment> trace, List<HbShape.Glyph> reference)
            throws FontFormatException {
        boolean legacy = line.kerning() == Kerning.LEGACY;
        List<Values> actual = new ArrayList<>();
        long end = 0;
        long correction = 0; // of the pen position, due to different advance widths
        // HarfBuzz numbers code points, including selectors that have no glyph of their own. Use the
        // original text as the reference, independent of how the layout grouped or skipped characters.
        int[] clusters = new int[text.length()];
        for (int i = 0, cluster = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            clusters[i] = cluster++;
        }
        long[] origins = new long[line.glyphs().size()]; // corrections of the origins, those of marks follow the base
        for (int i = 0; i < origins.length; i++) {
            LineGlyph glyph = line.glyphs().get(i);
            int cluster = clusters[glyph.textIndex()];
            long advance = expectedAdvance(glyph);
            origins[i] = glyph.attachment().isPresent() ? origins[glyph.attachment().get().base()] : correction;
            if (legacy && glyph.isZeroWidthMark() && glyph.attachment().isEmpty()) {
                origins[i] -= shiftOfNextGlyph(i, trace);
            }
            actual.add(legacy
                    ? new Values(glyph.glyphId(), cluster, glyph.originX() + origins[i], glyph.yPlacement(), 0, 0)
                    : new Values(glyph.glyphId(), cluster, glyph.xPlacement() + origins[i] - correction,
                            glyph.yPlacement(), advance, 0));
            correction += advance - glyph.advance();
            end = glyph.x() + glyph.advance() + correction;
        }

        List<Values> expected = new ArrayList<>();
        long x = 0;
        long y = 0;
        for (HbShape.Glyph glyph : reference) {
            expected.add(legacy
                    ? new Values(glyph.id(), glyph.cluster(), x + glyph.xOffset(), y + glyph.yOffset(), 0, 0)
                    : new Values(glyph.id(), glyph.cluster(), glyph.xOffset(), glyph.yOffset(),
                            glyph.xAdvance(), glyph.yAdvance()));
            x += glyph.xAdvance();
            y += glyph.yAdvance();
        }

        List<String> rows = new ArrayList<>();
        for (int i = 0; i < Math.max(actual.size(), expected.size()); i++) {
            Values ours = i < actual.size() ? actual.get(i) : null;
            Values theirs = i < expected.size() ? expected.get(i) : null;
            if (ours != null && ours.equals(theirs)) {
                continue;
            }
            int codePoint = ours == null ? 0 : line.glyphs().get(i).codePoint();
            rows.add(String.format("  %d: %s", i, ours == null ? "after the end"
                    : Character.toString(codePoint) + String.format(" U+%04X", codePoint)));
            rows.add("      library   " + (ours == null ? "nothing" : ours));
            rows.add("      HarfBuzz  " + (theirs == null ? "nothing" : theirs));
            if (ours != null && !line.glyphs().get(i).positioning().equals(ValueRecord.ZERO)) {
                rows.add("      features  " + line.glyphs().get(i).positioning());
            }
            if (ours != null && line.glyphs().get(i).attachment().isPresent()) {
                rows.add("      attached  " + line.glyphs().get(i).attachment().get());
            }
            for (PairAdjustment pair : trace) {
                if (pair.left() == i || pair.right() == i) {
                    rows.add("      kerning   " + pair);
                }
            }
        }
        if (end != x || y != 0) {
            rows.add("  end of the line: library " + end + ", HarfBuzz " + x + (y == 0 ? "" : ", vertical " + y));
        }
        return rows.isEmpty() ? "" : (legacy ? "Origins from the start of the line" : "Placement and advance")
                + " in font units, " + line.kerning() + " kerning:\n" + String.join("\n", rows);
    }

    /**
     * Returns the part of the legacy kerning over a mark that HarfBuzz adds to the origin of the right glyph instead of
     * the advance of the left one. This is the larger half in each subtable.
     */
    private static long shiftOfNextGlyph(int mark, List<PairAdjustment> trace) {
        return trace.stream().filter(pair -> pair.left() < mark && pair.right() > mark)
                .mapToLong(pair -> pair.leftValue().xAdvance() - (pair.leftValue().xAdvance() >> 1)).sum();
    }

    /** Returns the advance that HarfBuzz should have if the adjustments are the same. */
    private long expectedAdvance(LineGlyph glyph) throws FontFormatException {
        if (glyph.run().marks() != MarkPositioning.NONE && glyph.isZeroWidthMark()) {
            return glyph.advance(); // supposed to be 0 as well
        }
        if (glyph.run().marks() == MarkPositioning.NONE && gdef.isPresent()
                && gdef.get().classOf(glyph.glyphId()) == GdefTable.MARK) {
            return 0;
        }
        if (glyph.outline().metricsGlyphId() == glyph.glyphId()) {
            return glyph.advance();
        }
        // HarfBuzz only takes the advance width from a component if it derives this width from the outline.
        NormalizedCoordinates coordinates = glyph.font().instance().coordinates();
        long delta = 0;
        if (!coordinates.isDefault() && font.find(HvarTable.TAG).isPresent()) {
            HvarTable hvar = HvarTable.read(font.open(HvarTable.TAG), coordinates.axisCount());
            delta = Math.round(hvar.advanceWidthDelta(glyph.glyphId(), hvar.scalars(coordinates)));
        } else if (!coordinates.isDefault() && font.find(GvarTable.TAG).isPresent()) {
            return glyph.advance();
        }
        long own = Math.max(0, hmtx.metrics(glyph.glyphId()).advanceWidth() + delta);
        return own + glyph.advance() - glyph.advanceWidth();
    }
}
