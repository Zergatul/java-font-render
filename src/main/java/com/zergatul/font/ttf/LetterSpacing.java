package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;

/**
 * Letter spacing around one glyph of a line in pixels, see {@link LayoutSettings#letterSpacing()}.
 *
 * <p>The same distance is added once between each two characters as a reader sees them, including spaces, but neither
 * before the first nor after the last one. These are the extended grapheme clusters of Unicode, with these exceptions:
 *
 * <ul>
 * <li>There is no gap within a glyph. A ligature that the font requires therefore stays as it is, and has a gap on each
 *     side. There is none between glyphs that stand for the same character either, or between a mark and the characters
 *     of a ligature that it follows.
 * <li>A glyph that is attached to another one stays with it, whatever Unicode says about its character.
 * <li>A combining mark belongs to what is before it, even after a format character, as in {@link SegmentedText}.
 * <li>Invisible format characters do not count, such as the zero-width space. The text has the same gaps as without
 *     them, and the gap comes after their glyphs. A soft hyphen is not one of them, because fonts show it.
 * </ul>
 *
 * <p>Kerning and other adjustments apply in addition, and segments, runs and fonts make no difference.
 *
 * @param before sum of all gaps between the start of the line and the pen position of the glyph. This is a multiple of
 *               the requested distance, not a sum of rounded ones.
 * @param after  gap between this glyph and the next one, or 0 if there is none
 */
record LetterSpacing(double before, double after) {

    static final LetterSpacing NONE = new LetterSpacing(0, 0);

    /** Stands for characters that do not count. */
    private static final int IGNORED = -1;

    /**
     * Adds spacing to a newly laid out line before the array is published. Use the original text for cluster
     * boundaries, since a character can have several glyphs or none, and some marks are out of order after shaping.
     *
     * @param distance size of each gap in pixels, can be negative
     */
    static void apply(String text, LineGlyph[] glyphs, double distance) {
        if (distance == 0 || glyphs.length < 2) {
            return;
        }
        boolean[] gaps = gaps(glyphs, units(text));
        int count = 0;
        for (int i = 0; i < gaps.length; i++) {
            count += gaps[i] ? 1 : 0;
            double after = i + 1 < gaps.length && gaps[i + 1] ? distance : 0;
            if (count != 0 || after != 0) {
                glyphs[i] = glyphs[i].with(new LetterSpacing(count == 0 ? 0 : count * distance, after));
            }
        }
    }

    /** Returns the sum of all gaps of a line. */
    static double total(List<LineGlyph> glyphs) {
        return glyphs.isEmpty() ? 0 : glyphs.getLast().spacing().before(); // There is no gap after the last glyph.
    }

    /** Tells for each glyph whether there is a gap directly before it. */
    private static boolean[] gaps(LineGlyph[] glyphs, int[] units) {
        // Glyphs can share characters, and marks can follow a ligature with later ones. There is only a gap where
        // everything before it belongs to earlier units than everything after it.
        boolean[] gaps = new boolean[glyphs.length];
        int first = Integer.MAX_VALUE; // unit from here on
        int base = Integer.MAX_VALUE; // first glyph that anything from here on is attached to
        int[] firstUnits = new int[gaps.length];
        for (int i = gaps.length - 1; i >= 0; i--) {
            LineGlyph glyph = glyphs[i];
            for (ResolvedGlyph character : glyph.characters()) {
                int unit = units[character.textIndex()];
                first = unit == IGNORED ? first : Math.min(first, unit);
            }
            base = Math.min(base, glyph.attachment().map(MarkAttachment::base).orElse(Integer.MAX_VALUE));
            firstUnits[i] = first;
            gaps[i] = base >= i;
        }
        int last = IGNORED; // unit before the glyph
        for (int i = 0; i < gaps.length; i++) {
            int own = IGNORED;
            for (ResolvedGlyph character : glyphs[i].characters()) {
                own = Math.max(own, units[character.textIndex()]);
            }
            gaps[i] &= own != IGNORED && last != IGNORED && firstUnits[i] > last;
            last = Math.max(last, own);
        }
        return gaps;
    }

    /** Numbers the units of the text, and returns the number for each index of a character. */
    private static int[] units(String text) {
        int[] units = new int[text.length()];
        int count = 0;
        Matcher cluster = SegmentedText.GRAPHEME.matcher(text);
        while (cluster.find()) {
            int first = firstVisible(text, cluster.start(), cluster.end());
            int unit = IGNORED;
            if (first >= 0) {
                boolean continues = count > 0 && CharacterResolver.isMark(text.codePointAt(first));
                unit = continues ? count - 1 : count++;
            }
            Arrays.fill(units, cluster.start(), cluster.end(), unit);
        }
        return units;
    }

    private static int firstVisible(String text, int start, int end) {
        int codePoint;
        for (int i = start; i < end; i += Character.charCount(codePoint)) {
            codePoint = text.codePointAt(i);
            if (!Variation.isSelector(codePoint) && !isInvisible(codePoint)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Tells whether a character only controls the ones around it. These are the format characters that Unicode ignores
     * by default, except for the soft hyphen, and the grapheme joiner. Others are visible, such as Arabic number signs.
     */
    private static boolean isInvisible(int codePoint) {
        return codePoint == 0x034F || codePoint == 0x061C || codePoint == 0x180E
                || codePoint >= 0x200B && codePoint <= 0x200F || codePoint >= 0x202A && codePoint <= 0x202E
                || codePoint >= 0x2060 && codePoint <= 0x206F || codePoint == 0xFEFF
                || codePoint >= 0x1BCA0 && codePoint <= 0x1BCA3 || codePoint >= 0x1D173 && codePoint <= 0x1D17A
                || codePoint >= 0xE0000 && codePoint <= 0xE007F;
    }
}
