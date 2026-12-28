package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Finds the structures that the dictionaries of a CFF table of either version refer to.
 *
 * @param table    reader that is bounded to the table, because offsets are relative to its start
 * @param fixedEnd end of the structures at the start of the table. All others follow them and are found by offset.
 */
record CffOffsets(FontReader table, int fixedEnd) {

    /** Returns a reader from the offset in the dictionary to the end of the table. */
    FontReader open(CffDict dict, int operator) throws FontFormatException {
        int offset = dict.integer(operator, 0, 1);
        String name = CffDict.name(operator);
        check(offset, name);
        return table.sliceFrom(offset, name);
    }

    /** Returns a reader that is bounded to the Private DICT of a font. The operator is required, but it can be empty. */
    FontReader openPrivate(CffDict fontDict) throws FontFormatException {
        int size = fontDict.integer(CffDict.PRIVATE, 0, 2);
        int offset = fontDict.integer(CffDict.PRIVATE, 1, 2);
        if (size == 0) { // The font has only default values, and the offset has no meaning.
            return table.slice(0, 0, "Private DICT");
        }
        check(offset, "Private");
        return table.slice(offset, size, "Private DICT");
    }

    /** Returns a reader from the start of the local subroutines to the end of the table, if a font has any. */
    Optional<FontReader> openLocalSubrs(CffDict fontDict, CffDict privateDict) throws FontFormatException {
        if (!privateDict.has(CffDict.SUBRS)) {
            return Optional.empty();
        }
        // Unlike all other offsets, this one is relative to the Private DICT.
        int offset = privateDict.integer(CffDict.SUBRS, 0, 1);
        if (offset < fontDict.integer(CffDict.PRIVATE, 0, 2)) {
            throw table.error("offset " + offset + " of local subroutines is inside the Private DICT");
        }
        long start = (long) fontDict.integer(CffDict.PRIVATE, 1, 2) + offset;
        return Optional.of(table.sliceFrom(start, "local subroutines"));
    }

    private void check(int offset, String name) throws FontFormatException {
        if (offset < fixedEnd || offset > table.length()) {
            throw table.error("offset " + offset + " of " + name + " is not between the end of the global "
                    + "subroutines at " + fixedEnd + " and the end of the table at " + table.length());
        }
    }
}
