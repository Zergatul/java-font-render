package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Adjustments of horizontal metrics from the {@code HVAR} table, for all positions in the design space other than the
 * default one. They are differences in font units to the metrics of the default instance and are not rounded.
 *
 * <p>The header, the regions and the size of the maps are checked up front. A malformed map only makes the values that
 * it is for unavailable. Everything else is checked when a glyph needs it, so a malformed part does not affect others.
 */
final class HvarTable {

    static final String TAG = "HVAR";

    /**
     * Map for one kind of metrics, which is optional.
     *
     * @param problem why there is a map, but no usable one
     */
    private record Mapping(Optional<DeltaSetIndexMap> map, Optional<String> problem) {}

    private final ItemVariationStore store;
    private final Mapping advanceWidths;
    private final Mapping leftSideBearings;
    private final Mapping rightSideBearings;

    private HvarTable(
            ItemVariationStore store, Mapping advanceWidths, Mapping leftSideBearings, Mapping rightSideBearings) {
        this.store = store;
        this.advanceWidths = advanceWidths;
        this.leftSideBearings = leftSideBearings;
        this.rightSideBearings = rightSideBearings;
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param axisCount number of axes in {@code fvar}, which has to be the same if there are any regions
     */
    static HvarTable read(FontReader table, int axisCount) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        long storeOffset = table.readUInt32();
        long advanceWidthsOffset = table.readUInt32();
        long leftSideBearingsOffset = table.readUInt32();
        long rightSideBearingsOffset = table.readUInt32();
        ItemVariationStore store = ItemVariationStore.read(open(table, storeOffset, "item variation store"));
        // Some fonts whose metrics do not vary have an empty list of regions for no axes.
        if (store.regionCount() > 0 && store.axisCount() != axisCount) {
            throw table.error("there are regions for " + store.axisCount() + " axes, but the font has " + axisCount);
        }
        return new HvarTable(store, readMapping(table, advanceWidthsOffset, "map of advance widths"),
                readMapping(table, leftSideBearingsOffset, "map of left side bearings"),
                readMapping(table, rightSideBearingsOffset, "map of right side bearings"));
    }

    private static Mapping readMapping(FontReader table, long offset, String name) {
        if (offset == 0) {
            return new Mapping(Optional.empty(), Optional.empty());
        }
        try {
            return new Mapping(Optional.of(DeltaSetIndexMap.read(open(table, offset, name))), Optional.empty());
        } catch (FontFormatException e) {
            return new Mapping(Optional.empty(), Optional.of(e.getMessage()));
        }
    }

    /** Opens a part of the table, given that the reader is at the end of the header. */
    private static FontReader open(FontReader table, long offset, String name) throws FontFormatException {
        if (offset < table.position()) {
            throw table.error("offset " + offset + " of the " + name + " is inside the header");
        }
        return table.sliceFrom(offset, name);
    }

    /** Whether any of the metrics can vary, without decoding individual glyphs. */
    boolean hasVariations() {
        return store.regionCount() > 0 && store.dataCount() > 0
                && (advanceWidths.problem.isEmpty() || leftSideBearings.map.isPresent()
                || rightSideBearings.map.isPresent());
    }

    /**
     * Returns the scalars that the other methods need. Keep them for all glyphs.
     *
     * @throws FontFormatException if the coordinates are for another number of axes
     */
    RegionScalars scalars(NormalizedCoordinates coordinates) throws FontFormatException {
        return store.regionCount() == 0 ? store.defaultScalars() : store.scalars(coordinates);
    }

    /**
     * Checks that advance widths can be adjusted. Those of single glyphs can still be malformed.
     *
     * @throws FontFormatException with the reason, if their map is malformed or not supported
     */
    void checkAdvanceWidths() throws FontFormatException {
        check(advanceWidths);
    }

    /** Returns the adjustment of an advance width. Without a map, the glyphs use the first list in their order. */
    double advanceWidthDelta(int glyphId, RegionScalars scalars) throws FontFormatException {
        checkAdvanceWidths();
        return advanceWidths.map.isPresent()
                ? delta(advanceWidths.map.get(), glyphId, scalars) : scalars.delta(0, glyphId);
    }

    /** Returns the adjustment of a left side bearing, or empty if there is no map for it. */
    OptionalDouble leftSideBearingDelta(int glyphId, RegionScalars scalars) throws FontFormatException {
        return sideBearingDelta(leftSideBearings, glyphId, scalars);
    }

    /** Returns the adjustment of a right side bearing, or empty if there is no map for it. */
    OptionalDouble rightSideBearingDelta(int glyphId, RegionScalars scalars) throws FontFormatException {
        return sideBearingDelta(rightSideBearings, glyphId, scalars);
    }

    private static OptionalDouble sideBearingDelta(Mapping mapping, int glyphId, RegionScalars scalars)
            throws FontFormatException {
        check(mapping);
        return mapping.map.isEmpty() ? OptionalDouble.empty()
                : OptionalDouble.of(delta(mapping.map.get(), glyphId, scalars));
    }

    private static void check(Mapping mapping) throws FontFormatException {
        if (mapping.problem.isPresent()) {
            throw new FontFormatException(mapping.problem.get());
        }
    }

    private static double delta(DeltaSetIndexMap map, int glyphId, RegionScalars scalars) throws FontFormatException {
        DeltaSetIndexMap.Entry entry = map.get(glyphId);
        return scalars.delta(entry.outer(), entry.inner());
    }
}
