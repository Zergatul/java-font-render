package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ObjIntConsumer;

/**
 * Horizontal kerning of glyph pairs from the legacy {@code kern} table, version 0 as defined by OpenType.
 *
 * <p>Only subtables in format 0 that adjust the distance along a horizontal line are used. Vertical, cross-stream and
 * minimum values, other formats and unknown subtable versions are skipped. Subtables add up in file order, except that
 * one with the override flag replaces what the earlier ones say about the pairs it lists.
 *
 * <p>If the subtables cannot be told apart, or if a list of pairs is truncated or repeats a pair, reading fails instead
 * of returning a part of the kerning. Pairs that are not sorted are accepted. Glyph IDs are not checked, because pairs
 * with glyphs that do not exist are never looked up.
 */
final class KernTable {

    static final String TAG = "kern";
    static final ObjIntConsumer<PairAdjustment.LegacySource> NO_TRACE = (_, _) -> {};

    private static final int SUBTABLE_HEADER_SIZE = 6;
    private static final int PAIRS_HEADER_SIZE = SUBTABLE_HEADER_SIZE + 8;
    private static final int PAIR_SIZE = 6;

    private static final int FORMAT_PAIRS = 0;

    // Coverage flags. The format is in the high byte, and the remaining bits are reserved.
    private static final int HORIZONTAL = 1;
    private static final int MINIMUM = 1 << 1;
    private static final int CROSS_STREAM = 1 << 2;
    private static final int OVERRIDE = 1 << 3;

    private final List<Pairs> subtables; // only those that are used and not empty

    private KernTable(List<Pairs> subtables) {
        this.subtables = subtables;
    }

    /** Reads the table from a reader positioned at its start. */
    static KernTable read(FontReader table) throws FontFormatException {
        int version = table.readUInt16();
        if (version != 0) {
            throw table.error(0, "unsupported version " + version); // 1 is Apple's own layout
        }
        int count = table.readUInt16();
        List<Pairs> subtables = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int offset = table.position();
            int subtableVersion = table.readUInt16();
            int length = table.readUInt16();
            int coverage = table.readUInt16();
            if (subtableVersion != 0 || coverage >>> 8 != FORMAT_PAIRS) {
                if (length < SUBTABLE_HEADER_SIZE) {
                    throw table.error(offset, "subtable length " + length + " is too small");
                }
                table.seek(offset + (long) length);
                continue;
            }
            int pairCount = table.readUInt16();
            int size = PAIRS_HEADER_SIZE + pairCount * PAIR_SIZE;
            // Some common fonts have more pairs than the 16-bit length can describe. It is wrapped in Calibri and
            // saturated in Corbel Bold, but the number of pairs is right.
            if (size > 0xFFFF && (length == (size & 0xFFFF) || length == 0xFFFF)) {
                length = size;
            }
            if (length < size) {
                throw table.error(offset, "subtable length " + length + " is too small for " + pairCount + " pairs");
            }
            table.seek(offset + (long) length);
            // searchRange, entrySelector and rangeShift are derived from the count, so there is no need to trust them.
            if ((coverage & (HORIZONTAL | MINIMUM | CROSS_STREAM)) == HORIZONTAL && pairCount > 0) {
                FontReader pairs = table.slice(
                        offset + (long) PAIRS_HEADER_SIZE, (long) pairCount * PAIR_SIZE, "kern pairs");
                subtables.add(Pairs.read(pairs, i, (coverage & OVERRIDE) != 0));
            }
        }
        return new KernTable(List.copyOf(subtables));
    }

    /** Tells whether there are no pairs that could be used. */
    boolean isEmpty() {
        return subtables.isEmpty();
    }

    /**
     * Returns the change of the distance between two adjacent glyphs in font units, or 0 if the pair is not listed.
     * Negative values move the glyphs closer together.
     */
    int adjustment(int leftGlyphId, int rightGlyphId) {
        return adjustment(leftGlyphId, rightGlyphId, NO_TRACE);
    }

    /**
     * Returns the same as {@link #adjustment(int, int)}.
     *
     * @param trace receives the value of every subtable that lists the pair, in the order of application
     */
    int adjustment(int leftGlyphId, int rightGlyphId, ObjIntConsumer<PairAdjustment.LegacySource> trace) {
        int key = Pairs.key((long) leftGlyphId << 16 | rightGlyphId);
        int total = 0; // cannot overflow, even with the largest number of subtables
        for (Pairs pairs : subtables) {
            int index = Arrays.binarySearch(pairs.keys, key);
            if (index >= 0) {
                if (trace != NO_TRACE) {
                    trace.accept(new PairAdjustment.LegacySource(pairs.subtable, pairs.override), pairs.values[index]);
                }
                total = pairs.override ? pairs.values[index] : total + pairs.values[index];
            }
        }
        return total;
    }

    /**
     * Pairs of one subtable.
     *
     * @param subtable index among all subtables of the table
     * @param keys     see {@link #key}, in ascending order
     * @param values   adjustment for each key
     */
    private record Pairs(int subtable, int[] keys, short[] values, boolean override) {

        static Pairs read(FontReader reader, int subtable, boolean override) throws FontFormatException {
            long[] pairs = new long[reader.length() / PAIR_SIZE];
            for (int i = 0; i < pairs.length; i++) {
                pairs[i] = reader.readUInt32() << 16 | reader.readUInt16(); // both glyph IDs, then the value
            }
            Arrays.sort(pairs);
            int[] keys = new int[pairs.length];
            short[] values = new short[pairs.length];
            for (int i = 0; i < pairs.length; i++) {
                keys[i] = key(pairs[i] >>> 16);
                values[i] = (short) pairs[i];
                if (i > 0 && keys[i] == keys[i - 1]) {
                    throw reader.error("more than one value for glyphs "
                            + (pairs[i] >>> 32) + " and " + (pairs[i] >>> 16 & 0xFFFF));
                }
            }
            return new Pairs(subtable, keys, values, override);
        }

        /** Converts an unsigned pair, with the left glyph ID in the high half, to a signed key in the same order. */
        static int key(long pair) {
            return (int) pair ^ Integer.MIN_VALUE;
        }
    }
}
