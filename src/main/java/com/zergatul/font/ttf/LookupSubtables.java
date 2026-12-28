package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntPredicate;

/**
 * Subtables of a lookup, where extensions are replaced by the subtables that they refer to.
 *
 * @param type    type of all subtables, never an extension
 * @param readers one for each subtable, in the order of the lookup
 */
record LookupSubtables(int type, List<FontReader> readers) {

    /**
     * Opens all subtables of a lookup, or returns empty if the type is not supported. In that case, nothing but the
     * type is checked.
     *
     * @param extensionType type of extensions, which depends on the layout table
     */
    static Optional<LookupSubtables> open(
            LayoutTable.Lookup lookup, int extensionType, IntPredicate isSupported, LayoutBudget budget)
            throws FontFormatException {
        boolean isExtension = lookup.type() == extensionType;
        if (!isExtension && !isSupported.test(lookup.type())) {
            return Optional.empty();
        }
        int type = lookup.type();
        List<FontReader> readers = new ArrayList<>();
        for (int i = 0; i < lookup.subtableCount(); i++) {
            budget.useSubtable();
            FontReader reader = lookup.subtable(i);
            if (isExtension) {
                int format = reader.readUInt16();
                if (format != 1) {
                    throw reader.error(0, "unsupported extension format " + format);
                }
                int extendedType = reader.readUInt16(); // supposed to be the same for all subtables of a lookup
                if (i == 0) {
                    if (extendedType == extensionType || !isSupported.test(extendedType)) {
                        return Optional.empty();
                    }
                    type = extendedType;
                } else if (extendedType != type) {
                    throw reader.error(
                            2, "type " + extendedType + " differs from the other subtables of the lookup");
                }
                long offset = reader.readUInt32();
                budget.useBytes(reader.position());
                reader = LayoutTable.open(reader, offset, reader.position(), "extension subtable " + i);
            }
            readers.add(reader);
        }
        return Optional.of(new LookupSubtables(type, readers));
    }
}
