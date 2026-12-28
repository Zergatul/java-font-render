package com.zergatul.font.ttf;

import java.util.BitSet;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Directory of an OpenType Layout table: its scripts, language systems, features and lookups. {@code GPOS} and
 * {@code GSUB} share this structure and differ only in the meaning of lookup types and subtables, which are not
 * interpreted here.
 *
 * <p>Offsets can be shared or overlap, so a small table could describe an enormous amount of data. Only the header and
 * the three top-level lists are therefore read in advance. Everything else is read on request, so a malformed part only
 * causes an error when it is used. Work for one request is limited as well, see {@link #lookupIndexes}.
 *
 * <p>Variations of features (version 1.1) are ignored, and the features from the main list always apply. The
 * specification prescribes this for implementations without support for them.
 */
final class LayoutTable {

    static final String GPOS_TAG = "GPOS";
    static final String GSUB_TAG = "GSUB";

    /** Tag of the script with features that are not specific to any script. */
    static final String DEFAULT_SCRIPT = "DFLT";

    /** Selects the default language system of a script. This reserved tag never stands for a language. */
    static final String DEFAULT_LANGUAGE = "dflt";

    /** Limit for one request. It allows for several features with the greatest possible number of lookups. */
    private static final int MAX_LOOKUP_REFERENCES = 1 << 18;

    private final TagList scripts;
    private final TagList features;
    private final OffsetList lookups;

    private LayoutTable(TagList scripts, TagList features, OffsetList lookups) {
        this.scripts = scripts;
        this.features = features;
        this.lookups = lookups;
    }

    /** Reads the table from a reader positioned at its start. A list with a null offset is empty. */
    static LayoutTable read(FontReader table) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        int scriptsOffset = table.readUInt16();
        int featuresOffset = table.readUInt16();
        int lookupsOffset = table.readUInt16();
        if (minorVersion > 0) {
            table.skip(4); // offset of the feature variations
        }
        int headerSize = table.position();
        return new LayoutTable(
                TagList.read(openList(table, scriptsOffset, headerSize, "script list")),
                TagList.read(openList(table, featuresOffset, headerSize, "feature list")),
                OffsetList.read(openList(table, lookupsOffset, headerSize, "lookup list")));
    }

    private static FontReader openList(FontReader table, int offset, int headerSize, String name)
            throws FontFormatException {
        return offset == 0 ? new FontReader(new byte[2]) : open(table, offset, headerSize, name);
    }

    /**
     * Opens a nested table that is referenced from the header of another one. It extends to the end of the data,
     * because its length is not stored.
     *
     * @param parent     reader that starts at the table the offset is relative to
     * @param headerSize size of the header, which the nested table cannot overlap
     */
    static FontReader open(FontReader parent, long offset, int headerSize, String name)
            throws FontFormatException {
        if (offset < headerSize) {
            throw parent.error("offset " + offset + " of " + name + " points into the header");
        }
        return parent.sliceFrom(offset, name);
    }

    /**
     * Selects the features for a script and language.
     *
     * <ol>
     * <li>The script is the one with the given tag, or else {@link #DEFAULT_SCRIPT}.
     * <li>Within this script, the language system is the one with the given tag, or else the default one.
     * </ol>
     *
     * <p>The result is empty if there is no such script, or if it has neither language system. A script that exists
     * never falls back to another one. If a tag is repeated, its first record counts.
     *
     * @param script   four-character script tag, such as {@code "latn"}
     * @param language four-character language system tag padded with spaces, such as {@code "DEU "}, or
     *                 {@link #DEFAULT_LANGUAGE}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<LanguageSystem> languageSystem(String script, String language) throws FontFormatException {
        int scriptTag = parseTag(script);
        int languageTag = parseTag(language);
        int scriptIndex = scripts.find(scriptTag);
        if (scriptIndex < 0) {
            scriptIndex = scripts.find(parseTag(DEFAULT_SCRIPT));
        }
        if (scriptIndex < 0) {
            return Optional.empty();
        }
        FontReader reader = scripts.open(scriptIndex, "script");
        int defaultOffset = reader.readUInt16();
        TagList languages = TagList.read(reader);
        int languageIndex = language.equals(DEFAULT_LANGUAGE) ? -1 : languages.find(languageTag);
        if (languageIndex >= 0) {
            return Optional.of(new LanguageSystem(languages.open(languageIndex, "language system")));
        }
        return defaultOffset == 0
                ? Optional.empty()
                : Optional.of(new LanguageSystem(
                        open(reader, defaultOffset, languages.list.headerSize, "default language system")));
    }

    /**
     * Returns the lookups of a feature for a script and language, or an empty set if there are none. This is a shortcut
     * for {@link #languageSystem} and {@link LanguageSystem#lookupIndexes}, so it does not include the required feature
     * unless that is the one with the given tag.
     */
    BitSet lookupIndexes(String script, String language, String feature) throws FontFormatException {
        int tag = parseTag(feature);
        Optional<LanguageSystem> system = languageSystem(script, language);
        return system.isPresent() ? system.get().lookupIndexes(tag) : new BitSet();
    }

    int lookupCount() {
        return lookups.offsets.length;
    }

    /**
     * Reads the header of a lookup.
     *
     * @throws IndexOutOfBoundsException if there is no such lookup
     */
    Lookup lookup(int index) throws FontFormatException {
        return Lookup.read(lookups.open(index, "lookup"));
    }

    /**
     * Packs a tag in the same way as it is stored.
     *
     * @throws IllegalArgumentException if the tag does not consist of four printable ASCII characters
     */
    static int parseTag(String tag) {
        if (tag.length() != 4) {
            throw new IllegalArgumentException("a tag must have four characters: '" + tag + "'");
        }
        int packed = 0;
        for (int i = 0; i < 4; i++) {
            char c = tag.charAt(i);
            if (c < ' ' || c > '~') {
                throw new IllegalArgumentException("non-printable or non-ASCII character in tag '" + tag + "'");
            }
            packed = packed << 8 | c;
        }
        return packed;
    }

    /** Features that a font provides for a script and language. */
    final class LanguageSystem {

        private static final int NO_REQUIRED_FEATURE = 0xFFFF;

        private final int requiredFeature;
        private final FontReader featureIndexes;

        private LanguageSystem(FontReader table) throws FontFormatException {
            table.skip(2); // reserved
            requiredFeature = table.readUInt16();
            if (requiredFeature != NO_REQUIRED_FEATURE) {
                checkFeature(table, requiredFeature);
            }
            int count = table.readUInt16();
            featureIndexes = table.readSlice(count * 2L, "feature indexes");
        }

        /**
         * Returns the lookups of the feature that applies regardless of which ones are requested, or an empty set if
         * there is none.
         */
        BitSet requiredLookupIndexes() throws FontFormatException {
            BitSet selected = new BitSet();
            if (requiredFeature != NO_REQUIRED_FEATURE) {
                selected.set(requiredFeature);
            }
            return collectLookups(selected);
        }

        /** Tells whether the feature that always applies has the given tag. */
        boolean isRequired(String feature) {
            return requiredFeature != NO_REQUIRED_FEATURE && features.tags[requiredFeature] == parseTag(feature);
        }

        /**
         * Returns the lookups of a feature, or an empty set if the language system does not have it. Iterating over the
         * set in ascending order gives the order in which to apply the lookups, each of them once.
         *
         * <p>To apply several features together, combine their sets with {@link BitSet#or}. This keeps both properties.
         * Add {@link #requiredLookupIndexes()} too. The required feature is only included here if it has the given tag.
         * If several features have this tag, all of them count.
         *
         * @param feature four-character feature tag, such as {@code "kern"}
         * @throws FontFormatException      if a feature index or a lookup index of the feature is out of range, or if
         *                                  the features list more than 262,144 lookups in total
         * @throws IllegalArgumentException if the tag is not valid
         */
        BitSet lookupIndexes(String feature) throws FontFormatException {
            return lookupIndexes(parseTag(feature));
        }

        private BitSet lookupIndexes(int tag) throws FontFormatException {
            BitSet selected = new BitSet();
            if (requiredFeature != NO_REQUIRED_FEATURE && features.tags[requiredFeature] == tag) {
                selected.set(requiredFeature);
            }
            FontReader reader = featureIndexes.sliceFrom(0, "feature indexes");
            while (reader.remaining() > 0) {
                int index = reader.readUInt16();
                checkFeature(reader, index);
                if (features.tags[index] == tag) {
                    selected.set(index);
                }
            }
            return collectLookups(selected);
        }

        private void checkFeature(FontReader reader, int index) throws FontFormatException {
            if (index >= features.tags.length) {
                throw reader.error(reader.position() - 2,
                        "feature index " + index + " is out of range, feature count is " + features.tags.length);
            }
        }

        private BitSet collectLookups(BitSet selected) throws FontFormatException {
            BitSet result = new BitSet();
            BitSet visitedOffsets = new BitSet(); // features often share a table
            int references = 0;
            for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
                int offset = features.list.offsets[i];
                if (visitedOffsets.get(offset)) {
                    continue;
                }
                visitedOffsets.set(offset);
                FontReader reader = features.open(i, "feature");
                reader.skip(2); // offset of the parameters
                int count = reader.readUInt16();
                references += count;
                if (references > MAX_LOOKUP_REFERENCES) {
                    throw reader.error("too many lookups in features with the same tag");
                }
                FontReader indexes = reader.readSlice(count * 2L, "lookup indexes");
                for (int j = 0; j < count; j++) {
                    int index = indexes.readUInt16();
                    if (index >= lookupCount()) {
                        throw indexes.error(j * 2,
                                "lookup index " + index + " is out of range, lookup count is " + lookupCount());
                    }
                    result.set(index);
                }
            }
            return result;
        }
    }

    /** Header of a lookup. Its subtables are tried in order, and the first that matches applies. */
    static final class Lookup {

        // Flags that control which glyphs are skipped, except for the first one, which is for cursive attachment.
        static final int RIGHT_TO_LEFT = 1;
        static final int IGNORE_BASE_GLYPHS = 1 << 1;
        static final int IGNORE_LIGATURES = 1 << 2;
        static final int IGNORE_MARKS = 1 << 3;
        static final int USE_MARK_FILTERING_SET = 1 << 4;

        private final int type;
        private final int flags;
        private final OptionalInt markFilteringSet;
        private final OffsetList subtables;

        private Lookup(int type, int flags, OptionalInt markFilteringSet, OffsetList subtables) {
            this.type = type;
            this.flags = flags;
            this.markFilteringSet = markFilteringSet;
            this.subtables = subtables;
        }

        private static Lookup read(FontReader table) throws FontFormatException {
            int type = table.readUInt16();
            int flags = table.readUInt16();
            int count = table.readUInt16();
            char[] offsets = OffsetList.readOffsets(table, count);
            OptionalInt markFilteringSet = (flags & USE_MARK_FILTERING_SET) != 0
                    ? OptionalInt.of(table.readUInt16())
                    : OptionalInt.empty();
            return new Lookup(type, flags, markFilteringSet, new OffsetList(table, table.position(), offsets));
        }

        /**
         * Returns the type as stored. Its meaning depends on the table. Extension types are not resolved: 9 in
         * {@code GPOS} and 7 in {@code GSUB}.
         */
        int type() {
            return type;
        }

        /** Returns all 16 flag bits as stored, including {@link #markAttachmentClass()} and reserved ones. */
        int flags() {
            return flags;
        }

        /** Returns the only class of marks that is not skipped, or 0 if marks are not filtered by class. */
        int markAttachmentClass() {
            return flags >>> 8;
        }

        /** Returns the index of the glyph set in {@code GDEF} with the only marks that are not skipped. */
        OptionalInt markFilteringSet() {
            return markFilteringSet;
        }

        int subtableCount() {
            return subtables.offsets.length;
        }

        /**
         * Opens a subtable. Offsets inside of it are relative to the start of the new reader, which extends to the end
         * of the whole layout table because the length of a subtable is not stored.
         *
         * <p>Several indexes or lookups can refer to the same data, so code that parses all subtables has to limit its
         * total work.
         *
         * @throws IndexOutOfBoundsException if there is no such subtable
         */
        FontReader subtable(int index) throws FontFormatException {
            FontReader reader = subtables.open(index, "lookup subtable");
            if (reader.length() < 2) {
                throw reader.error("truncated subtable format");
            }
            return reader;
        }
    }

    /**
     * 16-bit offsets of nested tables.
     *
     * @param base       reader that starts at the table the offsets are relative to
     * @param headerSize size of the part of this table that nested ones cannot overlap
     */
    private record OffsetList(FontReader base, int headerSize, char[] offsets) {

        /** Reads a table that consists of a count and offsets. */
        static OffsetList read(FontReader table) throws FontFormatException {
            char[] offsets = readOffsets(table, table.readUInt16());
            return new OffsetList(table, table.position(), offsets);
        }

        static char[] readOffsets(FontReader table, int count) throws FontFormatException {
            FontReader reader = table.readSlice(count * 2L, "offsets");
            char[] offsets = new char[count];
            for (int i = 0; i < count; i++) {
                offsets[i] = (char) reader.readUInt16();
            }
            return offsets;
        }

        FontReader open(int index, String name) throws FontFormatException {
            return LayoutTable.open(base, offsets[index], headerSize, name + " " + index);
        }
    }

    /**
     * Records of a tag and the offset of a nested table. They should be sorted by tag, but nothing depends on it.
     *
     * @param tags see {@link #parseTag}
     */
    private record TagList(int[] tags, OffsetList list) {

        private static final int RECORD_SIZE = 6;

        /** Reads a count and records from the current position. Offsets are relative to the start of the reader. */
        static TagList read(FontReader table) throws FontFormatException {
            int count = table.readUInt16();
            FontReader records = table.readSlice((long) count * RECORD_SIZE, "tag records");
            int[] tags = new int[count];
            char[] offsets = new char[count];
            for (int i = 0; i < count; i++) {
                tags[i] = records.readInt32();
                offsets[i] = (char) records.readUInt16();
            }
            return new TagList(tags, new OffsetList(table, table.position(), offsets));
        }

        /** Returns the index of the first record with the tag, or -1 if there is none. */
        int find(int tag) {
            for (int i = 0; i < tags.length; i++) {
                if (tags[i] == tag) {
                    return i;
                }
            }
            return -1;
        }

        FontReader open(int index, String name) throws FontFormatException {
            return list.open(index, name);
        }
    }
}
