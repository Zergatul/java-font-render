package com.zergatul.font.ttf;

/**
 * Assigns the delta sets of an {@link ItemVariationStore} to consecutive items, such as the glyphs of a font. Entries
 * stay in the font and are only decoded on request, because a map can have far more of them than are ever needed.
 */
final class DeltaSetIndexMap {

    private static final int INNER_INDEX_BIT_COUNT_MASK = 0x0F;
    private static final int MAP_ENTRY_SIZE_MASK = 0x30;

    /**
     * Location of a delta set. Neither index has to exist, which means that the item does not vary. This includes the
     * pair of two values 0xFFFF that the specification reserves for this purpose, because no store has as many entries.
     *
     * @param outer list in the store
     * @param inner delta set in this list
     */
    record Entry(int outer, int inner) {}

    private final FontReader entries;
    private final int count;
    private final int entrySize;
    private final int innerBits;

    private DeltaSetIndexMap(FontReader entries, int count, int entrySize, int innerBits) {
        this.entries = entries;
        this.count = count;
        this.entrySize = entrySize;
        this.innerBits = innerBits;
    }

    /** Reads the map from a reader positioned at its start. The data can continue after its end. */
    static DeltaSetIndexMap read(FontReader map) throws FontFormatException {
        int format = map.readUInt8();
        if (format > 1) {
            throw map.error(0, "unsupported format " + format);
        }
        int entryFormat = map.readUInt8(); // The specification requires reserved bits to be ignored.
        long count = format == 0 ? map.readUInt16() : map.readUInt32();
        if (count == 0) {
            throw map.error(2, "there are no entries"); // The last one would apply to all items beyond the map.
        }
        int entrySize = ((entryFormat & MAP_ENTRY_SIZE_MASK) >> 4) + 1;
        FontReader entries = map.readSlice(count * entrySize, "entries");
        return new DeltaSetIndexMap(
                entries, (int) count, entrySize, (entryFormat & INNER_INDEX_BIT_COUNT_MASK) + 1);
    }

    /** Returns the entry of an item. The last one also applies to all items beyond the map. */
    Entry get(int index) throws FontFormatException {
        FontReader reader = entries.slice((long) Math.min(index, count - 1) * entrySize, entrySize, "entry " + index);
        long value = 0;
        while (reader.remaining() > 0) {
            value = value << 8 | reader.readUInt8();
        }
        return new Entry((int) (value >> innerBits), (int) (value & (1 << innerBits) - 1));
    }
}
