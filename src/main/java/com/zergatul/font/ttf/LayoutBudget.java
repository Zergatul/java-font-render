package com.zergatul.font.ttf;

/**
 * Limits how much data the lookups of some features can make the library read. Subtables can share data, so a small
 * table could otherwise describe an enormous amount of it. Data that is used several times counts each time.
 */
final class LayoutBudget {

    private final String name;
    private final int maxSubtables;
    private final int maxBytes;
    private int subtables;
    private long bytes;

    /** @param name description of the features for error messages */
    LayoutBudget(String name, int maxSubtables, int maxBytes) {
        this.name = name;
        this.maxSubtables = maxSubtables;
        this.maxBytes = maxBytes;
    }

    void useBytes(long count) throws FontFormatException {
        bytes += count;
        if (bytes > maxBytes) {
            throw new FontFormatException(name + " has more than " + maxBytes + " bytes of lookups");
        }
    }

    void useSubtable() throws FontFormatException {
        if (++subtables > maxSubtables) {
            throw new FontFormatException(name + " has more than " + maxSubtables + " subtables");
        }
    }

    /** Counts the header of a lookup, which has already been read. */
    void useHeader(LayoutTable.Lookup lookup) throws FontFormatException {
        useBytes(6 + 2L * lookup.subtableCount() + (lookup.markFilteringSet().isPresent() ? 2 : 0));
    }

    CoverageTable readCoverage(FontReader reader) throws FontFormatException {
        CoverageTable coverage = CoverageTable.read(reader);
        useBytes(reader.position());
        return coverage;
    }

    ClassDefTable readClasses(FontReader reader) throws FontFormatException {
        ClassDefTable classes = ClassDefTable.read(reader);
        useBytes(reader.position());
        return classes;
    }
}
