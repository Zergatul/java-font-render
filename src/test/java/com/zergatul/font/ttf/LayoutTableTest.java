package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.LayoutTable.LanguageSystem;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Optional;
import java.util.OptionalInt;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static org.junit.jupiter.api.Assertions.*;

class LayoutTableTest {

    static final int NONE = 0xFFFF;
    private static final int MARK_FILTERING_SET = 0xFEDC;
    private static final byte[] EMPTY_LIST = words(0);
    private static final byte[] LOOKUP = lookup(1, 0);

    @ParameterizedTest
    @CsvSource({
            "latn, DEU, 1", // both are listed
            "latn, FRA, 0", // default language
            "latn, dflt, 0",
            "cyrl, SRB, 2",
            "grek, DEU, 4", // default script, with its own languages
            "grek, FRA, 3",
            "DFLT, dflt, 3",
    })
    void selectsTheScriptAndThenTheLanguage(String script, String language, int lookup) throws FontFormatException {
        LayoutTable table = read(table(
                list(script("DFLT", langSys(NONE, 3), tagged("DEU ", langSys(NONE, 4))),
                        script("cyrl", null, tagged("SRB ", langSys(NONE, 2))),
                        script("latn", langSys(NONE, 0), tagged("DEU ", langSys(NONE, 1)))),
                kernFeatures(5), lookups(5)));
        assertEquals(set(lookup), table.lookupIndexes(script, String.format("%-4s", language), "kern"));
    }

    @Test
    void existingScriptNeverFallsBackToAnother() throws FontFormatException {
        LayoutTable table = read(table(
                list(script("DFLT", langSys(NONE, 0)), script("cyrl", null, tagged("SRB ", langSys(NONE, 0)))),
                kernFeatures(1), lookups(1)));
        assertEquals(Optional.empty(), table.languageSystem("cyrl", "RUS "));
        assertEquals(Optional.empty(), table.languageSystem("cyrl", LayoutTable.DEFAULT_LANGUAGE));
        assertEquals(set(), table.lookupIndexes("cyrl", "RUS ", "kern"));
        assertEquals(set(0), table.lookupIndexes("cyrl", "SRB ", "kern"));
    }

    @Test
    void scriptCanBeMissingWithoutADefault() throws FontFormatException {
        LayoutTable table = read(table(list(script("latn", langSys(NONE, 0))), kernFeatures(1), lookups(1)));
        assertEquals(Optional.empty(), table.languageSystem("grek", "dflt"));
        assertEquals(set(), table.lookupIndexes("grek", "dflt", "kern"));
        assertEquals(Optional.empty(), table.languageSystem("LATN", "dflt")); // tags are case-sensitive
    }

    @Test
    void recordsCanBeUnsortedAndRepeated() throws FontFormatException {
        LayoutTable table = read(table(
                list(script("latn", langSys(NONE, 2),
                                tagged("TRK ", langSys(NONE, 1)), tagged("DEU ", langSys(NONE, 0))),
                        script("DFLT", langSys(NONE)),
                        script("latn", langSys(NONE))),
                list(tagged("mark", feature(0)), tagged("kern", feature(1)), tagged("dist", feature(2))),
                lookups(3)));
        // Indexes refer to the features as stored, not in the order of their tags.
        assertEquals(set(2), table.lookupIndexes("latn", "dflt", "dist"));
        assertEquals(set(1), table.lookupIndexes("latn", "TRK ", "kern"));
        assertEquals(set(0), table.lookupIndexes("latn", "DEU ", "mark"));
    }

    @Test
    void ordersLookupsAndRemovesDuplicates() throws FontFormatException {
        LayoutTable table = read(table(
                list(script("latn", langSys(NONE, 3, 1, 0, 1))),
                list(tagged("kern", feature(4, 0, 4)), tagged("mark", feature(5, 1, 0)), tagged("kern", feature(3)),
                        tagged("kern", feature(2, 4))),
                lookups(6)));
        LanguageSystem system = table.languageSystem("latn", "dflt").orElseThrow();
        // Feature 2 has the same tag, but the language system does not list it.
        assertArrayEquals(new int[] { 0, 2, 4 }, system.lookupIndexes("kern").stream().toArray());
        assertEquals(set(), system.lookupIndexes("dist"));
        assertEquals(set(), system.requiredLookupIndexes());

        BitSet combined = system.lookupIndexes("kern");
        combined.or(system.lookupIndexes("mark"));
        assertArrayEquals(new int[] { 0, 1, 2, 4, 5 }, combined.stream().toArray());
        assertEquals(set(0, 2, 4), system.lookupIndexes("kern")); // results are independent
    }

    @Test
    void requiredFeatureIsSeparateUnlessItIsRequested() throws FontFormatException {
        LayoutTable table = read(table(
                list(script("latn", langSys(1, 0))),
                list(tagged("kern", feature(2)), tagged("dist", feature(1, 0))), lookups(3)));
        LanguageSystem system = table.languageSystem("latn", "dflt").orElseThrow();
        assertEquals(set(0, 1), system.requiredLookupIndexes());
        assertEquals(set(2), system.lookupIndexes("kern"));
        assertEquals(set(0, 1), system.lookupIndexes("dist"));
    }

    @Test
    void listsCanBeEmptyOrNull() throws FontFormatException {
        byte[] scripts = list(script("latn", langSys(NONE)));
        for (byte[] data : new byte[][] {
                table(scripts, EMPTY_LIST, EMPTY_LIST),
                words(1, 0, 10, 0, 0, 1, 0x6C61, 0x746E, 8, 4, 0, 0, NONE, 0) }) {
            LayoutTable table = read(data);
            assertTrue(table.languageSystem("latn", "dflt").isPresent());
            assertEquals(set(), table.lookupIndexes("latn", "dflt", "kern"));
            assertEquals(0, table.lookupCount());
            assertThrows(IndexOutOfBoundsException.class, () -> table.lookup(0));
        }
        assertEquals(Optional.empty(), read(words(1, 0, 0, 0, 0)).languageSystem("latn", "dflt"));
    }

    @Test
    void readsLookupsAndSubtables() throws FontFormatException {
        int flags = 0xAB00 | Lookup.USE_MARK_FILTERING_SET | Lookup.IGNORE_MARKS;
        LayoutTable table = read(table(EMPTY_LIST, EMPTY_LIST, offsets(
                lookup(2, Lookup.IGNORE_LIGATURES, words(11), words(12, 13)),
                lookup(9, flags | 0x8000, words(21)),
                lookup(0xFFFF, 0xE0))));
        assertEquals(3, table.lookupCount());

        Lookup first = table.lookup(0);
        assertEquals(2, first.type());
        assertEquals(Lookup.IGNORE_LIGATURES, first.flags());
        assertEquals(0, first.markAttachmentClass());
        assertEquals(OptionalInt.empty(), first.markFilteringSet());
        assertEquals(2, first.subtableCount());
        FontReader subtable = first.subtable(1);
        assertEquals(12, subtable.readUInt16());
        assertEquals(11, first.subtable(0).readUInt16());
        assertEquals(13, subtable.readUInt16()); // readers are independent
        assertEquals(12, first.subtable(1).readUInt16());
        assertThrows(IndexOutOfBoundsException.class, () -> first.subtable(2));
        assertThrows(IndexOutOfBoundsException.class, () -> first.subtable(-1));

        Lookup second = table.lookup(1);
        assertEquals(9, second.type()); // extensions are not resolved
        assertEquals(flags, second.flags());
        assertEquals(0xAB, second.markAttachmentClass());
        assertEquals(OptionalInt.of(MARK_FILTERING_SET), second.markFilteringSet());
        assertEquals(21, second.subtable(0).readUInt16());

        Lookup third = table.lookup(2);
        assertEquals(0xFFFF, third.type());
        assertEquals(0xE0, third.flags());
        assertEquals(0, third.subtableCount());
        assertThrows(IndexOutOfBoundsException.class, () -> table.lookup(3));
        assertThrows(IndexOutOfBoundsException.class, () -> table.lookup(-1));
    }

    @Test
    void subtablesExtendToTheEndOfTheTable() throws FontFormatException {
        byte[] data = table(EMPTY_LIST, EMPTY_LIST, offsets(lookup(1, 0, words(1), words(2)), lookup(1, 0, words(3))));
        byte[] file = new Data().bytes(new byte[7]).bytes(data).bytes(new byte[9]).toArray();
        LayoutTable table = LayoutTable.read(new FontReader(file).slice(7, data.length, "layout"));
        assertEquals(2, table.lookup(1).subtable(0).length());
        FontReader first = table.lookup(0).subtable(0);
        assertEquals(1, first.readUInt16());
        assertThrows(FontFormatException.class, () -> first.skip(first.remaining() + 1));
    }

    /** Version 1.1 adds an offset to the header, which is not followed. */
    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 0xFFFF })
    void ignoresFeatureVariations(int minorVersion) throws FontFormatException {
        byte[] scripts = list(script("latn", langSys(NONE, 0)));
        byte[] data = table(minorVersion, scripts, kernFeatures(1), lookups(1));
        for (int offset : new int[] { 0, 5, -1 }) {
            ByteBuffer.wrap(data).putInt(10, offset);
            assertEquals(set(0), read(data).lookupIndexes("latn", "dflt", "kern"));
        }
        assertThrows(FontFormatException.class, () -> read(words(1, minorVersion, 0, 0, 0, 0))); // truncated offset
        ByteBuffer.wrap(data).putShort(4, (short) 10); // fine only in version 1.0
        assertError("font file: offset 10 of script list points into the header", () -> read(data));
    }

    @ParameterizedTest
    @CsvSource({ "0, 0", "0, 1", "2, 0", "65535, 0" })
    void rejectsOtherMajorVersions(int major, int minor) {
        assertError("font file, offset 0: unsupported version " + major + "." + minor,
                () -> read(words(major, minor, 0, 0, 0, 0, 0)));
    }

    @Test
    void rejectsInvalidIndexes() throws FontFormatException {
        LayoutTable table = read(table(
                list(script("DFLT", langSys(NONE, 0, 2)), script("grek", langSys(2)),
                        script("latn", langSys(NONE, 1, 0))),
                list(tagged("kern", feature(0, 1)), tagged("mark", feature(0))), lookups(1)));
        // Without a tag, there is no telling whether this is the requested feature.
        assertError("feature indexes, offset 2: feature index 2 is out of range, feature count is 2",
                () -> table.lookupIndexes("DFLT", "dflt", "mark"));
        assertError("default language system, offset 2: feature index 2 is out of range, feature count is 2",
                () -> table.languageSystem("grek", "dflt"));
        assertError("lookup indexes, offset 2: lookup index 1 is out of range, lookup count is 1",
                () -> table.lookupIndexes("latn", "dflt", "kern"));
        assertEquals(set(0), table.lookupIndexes("latn", "dflt", "mark")); // malformed features are independent
    }

    @Test
    void rejectsOffsetsOutsideOfTheNestedData() throws FontFormatException {
        assertError("font file: offset 9 of lookup list points into the header", () -> read(words(1, 0, 0, 0, 9)));
        assertError("font file: feature list is out of bounds", () -> read(words(1, 0, 0, 99, 0)));

        for (int offset : new int[] { 0, 7, 0xFFFF }) {
            byte[] scriptRecord = new Data().int16(1).bytes("latn".getBytes(StandardCharsets.US_ASCII))
                    .int16(offset).toArray();
            LayoutTable scripts = read(table(scriptRecord, EMPTY_LIST, EMPTY_LIST));
            assertThrows(FontFormatException.class, () -> scripts.languageSystem("latn", "dflt"));
            assertEquals(Optional.empty(), scripts.languageSystem("grek", "dflt"));

            byte[] language = new Data().int16(offset).int16(1).bytes("DEU ".getBytes(StandardCharsets.US_ASCII))
                    .int16(offset).toArray();
            LayoutTable languages = read(table(list(tagged("latn", language)), EMPTY_LIST, EMPTY_LIST));
            assertThrows(FontFormatException.class, () -> languages.languageSystem("latn", "DEU "));
            if (offset != 0) { // no default language
                assertThrows(FontFormatException.class, () -> languages.languageSystem("latn", "dflt"));
            }

            LayoutTable lookups = read(table(EMPTY_LIST, EMPTY_LIST, words(1, offset % 4)));
            assertThrows(FontFormatException.class, () -> lookups.lookup(0));
            Lookup lookup = read(table(EMPTY_LIST, EMPTY_LIST, offsets(words(1, 0, 1, offset)))).lookup(0);
            assertThrows(FontFormatException.class, () -> lookup.subtable(0));
        }

        // The optional field belongs to the header as well.
        Lookup lookup = read(table(EMPTY_LIST, EMPTY_LIST, offsets(words(1, 16, 1, 8, 0)))).lookup(0);
        assertError("lookup 0: offset 8 of lookup subtable 0 points into the header", () -> lookup.subtable(0));
    }

    @Test
    void rejectsSubtableOffsetsWithoutRoomForTheFormat() throws FontFormatException {
        for (int length : new int[] { 0, 1 }) {
            LayoutTable table = read(table(EMPTY_LIST, EMPTY_LIST, offsets(lookup(2, 0, new byte[length]))));
            Lookup lookup = table.lookup(0);
            assertThrows(FontFormatException.class, () -> lookup.subtable(0));
        }
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        for (int minorVersion : new int[] { 0, 1 }) {
            byte[] data = table(minorVersion,
                    list(script("latn", langSys(0, 0), tagged("DEU ", langSys(NONE, 0)))),
                    kernFeatures(1), offsets(lookup(1, Lookup.USE_MARK_FILTERING_SET, words(1))));
            readEverything(data);
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> readEverything(truncated), "length " + length);
            }
        }
    }

    private static void readEverything(byte[] data) throws FontFormatException {
        LayoutTable table = read(data);
        table.lookupIndexes("latn", "dflt", "kern");
        table.lookupIndexes("latn", "DEU ", "kern");
        table.lookup(0).subtable(0).readUInt16();
    }

    /** Every record refers to the same feature with the greatest number of lookups. */
    @Test
    void sharedFeaturesAreReadOnce() throws FontFormatException {
        int count = 5000;
        byte[] features = new byte[2 + 6 * count + 4 + 2 * 0xFFFF];
        ByteBuffer buffer = ByteBuffer.wrap(features).putShort((short) count);
        int[] indexes = new int[count];
        for (int i = 0; i < count; i++) {
            buffer.put("kern".getBytes(StandardCharsets.US_ASCII)).putShort((short) (2 + 6 * count));
            indexes[i] = i;
        }
        buffer.putShort((short) 0).putShort((short) 0xFFFF); // all of the lookup indexes are 0
        // The feature list has to be the last, because its size exceeds a 16-bit offset.
        byte[] scripts = list(script("latn", langSys(NONE, indexes)));
        LayoutTable table = read(tableWithFeaturesLast(scripts, features, lookups(1)));
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertEquals(set(0), table.lookupIndexes("latn", "dflt", "kern")));
    }

    /** Features at different offsets can still overlap, so their total size is limited. */
    @Test
    void limitsTheTotalNumberOfLookups() throws FontFormatException {
        int lookupCount = 0x6001;
        for (int count : new int[] { 10, 11 }) {
            int[] indexes = new int[count];
            ByteBuffer features = ByteBuffer.allocate(2 + 6 * count + 4 * count + 2 * 0x6000).putShort((short) count);
            for (int i = 0; i < count; i++) {
                features.put("kern".getBytes(StandardCharsets.US_ASCII)).putShort((short) (2 + 6 * count + 4 * i));
                indexes[i] = i;
            }
            for (int i = 0; i < count; i++) {
                features.putShort((short) 0).putShort((short) 0x6000); // also an index in the previous features
            }
            byte[] lookups = ByteBuffer.allocate(2 + 2 * lookupCount).putShort((short) lookupCount).array();
            LayoutTable table = read(tableWithFeaturesLast(
                    list(script("latn", langSys(NONE, indexes))), features.array(), lookups));
            if (count * 0x6000 <= 1 << 18) {
                assertEquals(set(0, 0x6000), table.lookupIndexes("latn", "dflt", "kern"));
            } else {
                assertError("feature 10: too many lookups in features with the same tag",
                        () -> table.lookupIndexes("latn", "dflt", "kern"));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "DEU", "latin", "laté", "DEU\n" })
    void rejectsInvalidTags(String tag) throws FontFormatException {
        LayoutTable table = read(table(list(script("latn", langSys(NONE))), EMPTY_LIST, EMPTY_LIST));
        assertThrows(IllegalArgumentException.class, () -> table.languageSystem(tag, "dflt"));
        assertThrows(IllegalArgumentException.class, () -> table.languageSystem("latn", tag));
        assertThrows(IllegalArgumentException.class, () -> table.lookupIndexes("latn", "dflt", tag));
        assertThrows(IllegalArgumentException.class, () -> table.lookupIndexes("grek", "dflt", tag)); // no script
    }

    /** Creates a table with a lookup that a feature named {@code kern} uses for Latin text. */
    static byte[] kernTable() {
        return table(list(script("latn", langSys(NONE, 0))), kernFeatures(1), lookups(1));
    }

    record Tagged(String tag, byte[] data) {}

    static Tagged tagged(String tag, byte[] data) {
        return new Tagged(tag, data);
    }

    static byte[] table(byte[] scripts, byte[] features, byte[] lookups) {
        return table(0, scripts, features, lookups);
    }

    private static byte[] table(int minorVersion, byte[] scripts, byte[] features, byte[] lookups) {
        int offset = minorVersion == 0 ? 10 : 14;
        return new Data().int16(1).int16(minorVersion)
                .int16(offset).int16(offset + scripts.length).int16(offset + scripts.length + features.length)
                .bytes(new byte[offset - 10])
                .bytes(scripts).bytes(features).bytes(lookups).toArray();
    }

    private static byte[] tableWithFeaturesLast(byte[] scripts, byte[] features, byte[] lookups) {
        return new Data().int16(1).int16(0)
                .int16(10).int16(10 + scripts.length + lookups.length).int16(10 + scripts.length)
                .bytes(scripts).bytes(lookups).bytes(features).toArray();
    }

    static byte[] list(Tagged... records) {
        return records(new Data(), records);
    }

    /** Appends the number of records, the records and their data. */
    private static byte[] records(Data header, Tagged... records) {
        int offset = header.toArray().length + 2 + 6 * records.length;
        Data list = header.int16(records.length);
        Data data = new Data();
        for (Tagged record : records) {
            list.bytes(record.tag.getBytes(StandardCharsets.US_ASCII)).int16(offset + data.toArray().length);
            data.bytes(record.data);
        }
        return list.bytes(data.toArray()).toArray();
    }

    /** Creates a script, optionally without a default language system. */
    static Tagged script(String tag, byte[] defaultLanguage, Tagged... languages) {
        byte[] withoutDefault = records(new Data().int16(0), languages);
        if (defaultLanguage == null) {
            return tagged(tag, withoutDefault);
        }
        ByteBuffer.wrap(withoutDefault).putShort((short) withoutDefault.length);
        return tagged(tag, new Data().bytes(withoutDefault).bytes(defaultLanguage).toArray());
    }

    static byte[] langSys(int requiredFeature, int... features) {
        return new Data().int16(0).int16(requiredFeature).int16(features.length).bytes(words(features)).toArray();
    }

    static byte[] feature(int... lookups) {
        return new Data().int16(0).int16(lookups.length).bytes(words(lookups)).toArray();
    }

    /** Creates features with the same tag, each of them with the lookup of the same index. */
    private static byte[] kernFeatures(int count) {
        Tagged[] features = new Tagged[count];
        Arrays.setAll(features, i -> tagged("kern", feature(i)));
        return list(features);
    }

    private static byte[] lookups(int count) {
        byte[][] lookups = new byte[count][];
        Arrays.fill(lookups, LOOKUP);
        return offsets(lookups);
    }

    static byte[] offsets(byte[]... tables) {
        Data list = new Data().int16(tables.length);
        int offset = 2 + 2 * tables.length;
        for (byte[] table : tables) {
            list.int16(offset);
            offset += table.length;
        }
        for (byte[] table : tables) {
            list.bytes(table);
        }
        return list.toArray();
    }

    static byte[] lookup(int type, int flags, byte[]... subtables) {
        return lookup(type, flags, MARK_FILTERING_SET, subtables);
    }

    /** The mark filtering set is only stored if the flags require it. */
    static byte[] lookup(int type, int flags, int markFilteringSet, byte[]... subtables) {
        boolean hasMarkFilteringSet = (flags & Lookup.USE_MARK_FILTERING_SET) != 0;
        Data lookup = new Data().int16(type).int16(flags).int16(subtables.length);
        int offset = 6 + 2 * subtables.length + (hasMarkFilteringSet ? 2 : 0);
        for (byte[] subtable : subtables) {
            lookup.int16(offset);
            offset += subtable.length;
        }
        if (hasMarkFilteringSet) {
            lookup.int16(markFilteringSet);
        }
        for (byte[] subtable : subtables) {
            lookup.bytes(subtable);
        }
        return lookup.toArray();
    }

    private static LayoutTable read(byte[] table) throws FontFormatException {
        return LayoutTable.read(new FontReader(table));
    }

    private static BitSet set(int... values) {
        BitSet set = new BitSet();
        Arrays.stream(values).forEach(set::set);
        return set;
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}
