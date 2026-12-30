package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Glyph classes from the {@code GDEF} table, which tell lookups what to skip, and the data for the variations of the
 * values in {@code GPOS}. Attachment points and ligature carets are ignored.
 */
final class GdefTable {

    static final String TAG = "GDEF";

    // Glyph classes. Any other glyph is in class 0 or a component of a ligature, which lookups never skip.
    static final int BASE = 1;
    static final int LIGATURE = 2;
    static final int MARK = 3;

    private final Optional<ClassDefTable> glyphClasses;
    private final Optional<ClassDefTable> markAttachmentClasses;
    private final Optional<FontReader> markGlyphSets;
    private final Optional<ItemVariationStore> variationStore;
    private final Optional<String> variationProblem; // why there is a store, but no usable one

    private GdefTable(
            Optional<ClassDefTable> glyphClasses, Optional<ClassDefTable> markAttachmentClasses,
            Optional<FontReader> markGlyphSets, Optional<ItemVariationStore> variationStore,
            Optional<String> variationProblem) {
        this.glyphClasses = glyphClasses;
        this.markAttachmentClasses = markAttachmentClasses;
        this.markGlyphSets = markGlyphSets;
        this.variationStore = variationStore;
        this.variationProblem = variationProblem;
    }

    /**
     * Reads the table from a reader positioned at its start. Sets of marks are only read on request. A malformed
     * variation store does not affect anything else, see {@link #variationProblem}.
     */
    static GdefTable read(FontReader table) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        int glyphClassesOffset = table.readUInt16();
        table.skip(4); // offsets of the attachment points and ligature carets
        int markAttachmentClassesOffset = table.readUInt16();
        int markGlyphSetsOffset = minorVersion >= 2 ? table.readUInt16() : 0;
        long variationStoreOffset = minorVersion >= 3 ? table.readUInt32() : 0;
        ItemVariationStore variationStore = null;
        String variationProblem = null;
        try {
            Optional<FontReader> store = open(table, variationStoreOffset, "item variation store");
            variationStore = store.isPresent() ? ItemVariationStore.read(store.get()) : null;
        } catch (FontFormatException e) {
            variationProblem = e.getMessage();
        }
        return new GdefTable(
                readClasses(table, glyphClassesOffset, "glyph classes"),
                readClasses(table, markAttachmentClassesOffset, "mark attachment classes"),
                open(table, markGlyphSetsOffset, "mark glyph sets"),
                Optional.ofNullable(variationStore), Optional.ofNullable(variationProblem));
    }

    private static Optional<ClassDefTable> readClasses(FontReader table, int offset, String name)
            throws FontFormatException {
        Optional<FontReader> reader = open(table, offset, name);
        return reader.isPresent() ? Optional.of(ClassDefTable.read(reader.get())) : Optional.empty();
    }

    private static Optional<FontReader> open(FontReader table, long offset, String name) throws FontFormatException {
        return offset == 0
                ? Optional.empty()
                : Optional.of(LayoutTable.open(table, offset, table.position(), name));
    }

    /** Returns the data for variations in {@code GPOS}, or empty if there is none or no usable one. */
    Optional<ItemVariationStore> variationStore() {
        return variationStore;
    }

    /** Explains why the {@link #variationStore} is not usable, or returns empty if it is or does not exist. */
    Optional<String> variationProblem() {
        return variationProblem;
    }

    /** Tells whether the font classifies its glyphs, even if it does so for none of them. */
    boolean hasGlyphClasses() {
        return glyphClasses.isPresent();
    }

    /** Returns the class of a glyph, such as {@link #MARK}, or 0 if the font does not specify it. */
    int classOf(int glyphId) {
        return glyphClasses.isPresent() ? glyphClasses.get().classOf(glyphId) : 0;
    }

    /** Returns the class that {@link LayoutTable.Lookup#markAttachmentClass()} refers to, or 0 if there is none. */
    int markAttachmentClassOf(int glyphId) {
        return markAttachmentClasses.isPresent() ? markAttachmentClasses.get().classOf(glyphId) : 0;
    }

    /**
     * Opens the coverage table with the set of marks that {@link LayoutTable.Lookup#markFilteringSet()} refers to.
     *
     * @throws FontFormatException if there is no such set
     */
    FontReader markGlyphSet(int index) throws FontFormatException {
        if (markGlyphSets.isEmpty()) {
            throw new FontFormatException("GDEF has no mark glyph sets");
        }
        FontReader sets = markGlyphSets.get().sliceFrom(0, "mark glyph sets");
        int format = sets.readUInt16();
        if (format != 1) {
            throw sets.error(0, "unsupported format " + format);
        }
        int count = sets.readUInt16();
        FontReader offsets = sets.readSlice(count * 4L, "offsets of mark glyph sets");
        if (index >= count) {
            throw sets.error("mark glyph set " + index + " is out of range, count is " + count);
        }
        offsets.seek(index * 4L);
        return LayoutTable.open(sets, offsets.readUInt32(), sets.position(), "mark glyph set " + index);
    }
}
