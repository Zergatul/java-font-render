package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class FvarTableTest {

    private static final Axis WEIGHT = new Axis("wght", 100, 400, 900, 0, 256);
    private static final Axis WIDTH = new Axis("wdth", 62.5, 100, 100, 1, 257);

    private static final Map<Integer, String> NAMES = Map.of(0, "Copyright", 2, "Regular", 6, "Font-Regular",
            17, "Book", 256, "Weight", 300, "Bold", 301, "Font-Bold", 32768, "Reserved", 65535, "Last");

    // Valid tables

    @Test
    void readsAxesAndInstances() throws FontFormatException {
        FvarTable table = read(table(true, List.of(WEIGHT, WIDTH),
                new Instance(2, 6, 400, 100), new Instance(300, 301, 700.25, 1000), new Instance(302, 0xFFFF, 0, -1)));
        assertEquals(List.of(
                new VariationAxis("wght", 100, 400, 900, false, 256, Optional.of("Weight")),
                new VariationAxis("wdth", 62.5, 100, 100, true, 257, Optional.empty())), table.axes());
        // Values outside of the range stay as they are.
        assertEquals(List.of(
                new NamedInstance(2, Optional.of("Regular"), OptionalInt.of(6), Optional.of("Font-Regular"),
                        List.of(400.0, 100.0)),
                new NamedInstance(300, Optional.of("Bold"), OptionalInt.of(301), Optional.of("Font-Bold"),
                        List.of(700.25, 1000.0)),
                new NamedInstance(302, Optional.empty(), OptionalInt.empty(), Optional.empty(),
                        List.of(0.0, -1.0))), table.instances());
        assertThrows(UnsupportedOperationException.class, () -> table.axes().clear());
        assertThrows(UnsupportedOperationException.class, () -> table.instances().clear());
        assertThrows(UnsupportedOperationException.class, () -> table.instances().getFirst().values().clear());
    }

    @Test
    void postScriptNamesAreOptional() throws FontFormatException {
        NamedInstance instance = read(table(false, List.of(WEIGHT), new Instance(17, 6, 400))).instances().getFirst();
        assertEquals(new NamedInstance(17, Optional.of("Book"), OptionalInt.empty(), Optional.empty(),
                List.of(400.0)), instance);
    }

    /** The specification only allows certain IDs. Others are still reported, but can belong to unrelated text. */
    @ParameterizedTest
    @CsvSource({ "0, false, false", "2, true, false", "6, false, true", "17, true, false", "32768, false, false",
            "300, true, true" })
    void namesNeedAValidId(int id, boolean validName, boolean validPostScriptName) throws FontFormatException {
        FvarTable table = read(table(true, List.of(new Axis("wght", 0, 0, 0, 0, id)), new Instance(id, id, 0)));
        assertEquals(id, table.axes().getFirst().nameId());
        assertEquals(id == 300, table.axes().getFirst().name().isPresent());
        NamedInstance instance = table.instances().getFirst();
        assertEquals(id, instance.nameId());
        assertEquals(validName ? Optional.of(NAMES.get(id)) : Optional.empty(), instance.name());
        assertEquals(OptionalInt.of(id), instance.postScriptNameId());
        assertEquals(validPostScriptName ? Optional.of(NAMES.get(id)) : Optional.empty(), instance.postScriptName());
    }

    @Test
    void usesTheStoredOffsetAndRecordSizes() throws FontFormatException {
        byte[] plain = table(true, List.of(WEIGHT, WIDTH), new Instance(300, 301, 700, 100), new Instance(2, 6, 1, 2));
        // Four more bytes in the header and six in each record, as in a later minor version
        ByteBuffer extended = ByteBuffer.allocate(20 + 2 * 26 + 2 * 20);
        extended.put(plain, 0, 16).putInt(-1);
        for (int offset : new int[] { 16, 36, 56, 70 }) {
            extended.put(plain, offset, offset < 56 ? 20 : 14).put(new byte[] { -1, -1, -1, -1, -1, -1 });
        }
        extended.putShort(2, (short) 1).putShort(4, (short) 20).putShort(10, (short) 26).putShort(14, (short) 20);
        assertEquals(read(plain), read(extended.array()));
    }

    @Test
    void ignoresReservedFieldsAndFlags() throws FontFormatException {
        byte[] data = table(false, List.of(new Axis("wght", 0, 0, 1, 0xFFFE, 256)), new Instance(300, 0, 0));
        FvarTable expected = read(data);
        assertFalse(expected.axes().getFirst().hidden());
        ByteBuffer.wrap(data).putShort(6, (short) -1).putShort(38, (short) -1);
        assertEquals(expected, read(data));
    }

    @Test
    void instanceSizeOnlyMattersIfThereAreInstances() throws FontFormatException {
        byte[] data = table(false, List.of(WEIGHT));
        ByteBuffer.wrap(data).putShort(14, (short) 0);
        assertEquals(List.of(), read(data).instances());
    }

    @Test
    void axesCanExtendInOneDirectionOrNone() throws FontFormatException {
        for (double[] range : new double[][] { { 0, 0, 1 }, { -1, 0, 0 }, { 5, 5, 5 }, { -32768, 0, 32767.5 } }) {
            VariationAxis axis = read(table(false, List.of(new Axis("AXIS", range[0], range[1], range[2], 0, 256))))
                    .axes().getFirst();
            assertArrayEquals(range, new double[] { axis.minValue(), axis.defaultValue(), axis.maxValue() });
        }
    }

    // Malformed tables

    @ParameterizedTest
    @CsvSource({
            "0, 0, unsupported version 0.0",
            "0, 2, unsupported version 2.0",
            "4, 15, offset 15 of the axes points into the header",
            "8, 0, there are no axes",
            "10, 19, invalid axis size 19",
            "14, 7, invalid instance size 7 for 1 axes",
    })
    void rejectsInvalidHeaders(int offset, int value, String message) {
        byte[] data = table(false, List.of(WEIGHT), new Instance(300, 0, 400));
        ByteBuffer.wrap(data).putShort(offset, (short) value);
        String actual = assertThrows(FontFormatException.class, () -> read(data)).getMessage();
        assertTrue(actual.endsWith(message), actual);
    }

    @ParameterizedTest
    @ValueSource(ints = { 4, 8, 10, 12, 14 })
    void rejectsRecordsOutOfBounds(int offset) {
        byte[] data = table(false, List.of(WEIGHT), new Instance(300, 0, 400));
        ByteBuffer.wrap(data).putShort(offset, (short) -1);
        assertThrows(FontFormatException.class, () -> read(data));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 31, 127, 255 })
    void rejectsTagsThatCannotBeSelected(int invalid) {
        byte[] data = table(false, List.of(WEIGHT, WIDTH));
        data[39] = (byte) invalid; // last byte of the second tag
        String message = assertThrows(FontFormatException.class, () -> read(data)).getMessage();
        assertTrue(message.startsWith("variation axis 1, offset 0"), message);
    }

    /** Other tables use the index of an axis, so it is not possible to leave out one of them. */
    @Test
    void rejectsUnorderedRanges() {
        for (double[] range : new double[][] { { 1, 0, 2 }, { 0, 3, 2 }, { 2, 1, 0 }, { 0, 1, -1 } }) {
            Axis unordered = new Axis("wdth", range[0], range[1], range[2], 0, 257);
            String message = assertThrows(FontFormatException.class,
                    () -> read(table(false, List.of(WEIGHT, unordered)))).getMessage();
            assertTrue(message.startsWith("variation axis 1, offset 4"), message);
            assertTrue(message.endsWith("are not in ascending order"), message);
        }
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] data = table(true, List.of(WEIGHT, WIDTH), new Instance(300, 301, 1, 2), new Instance(2, 6, 3, 4));
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    // Helpers

    record Axis(String tag, double min, double defaultValue, double max, int flags, int nameId) {}

    record Instance(int nameId, int postScriptNameId, double... values) {}

    private static FvarTable read(byte[] data) throws FontFormatException {
        return FvarTable.read(new FontReader(data), NAMES);
    }

    /** @param postScriptNames whether the instances have the optional field */
    static byte[] table(boolean postScriptNames, List<Axis> axes, Instance... instances) {
        int instanceSize = 4 + 4 * axes.size() + (postScriptNames ? 2 : 0);
        ByteBuffer table = ByteBuffer.allocate(16 + 20 * axes.size() + instanceSize * instances.length)
                .putInt(0x00010000).putShort((short) 16).putShort((short) 2)
                .putShort((short) axes.size()).putShort((short) 20)
                .putShort((short) instances.length).putShort((short) instanceSize);
        for (Axis axis : axes) {
            table.put(axis.tag.getBytes(StandardCharsets.US_ASCII));
            for (double value : new double[] { axis.min, axis.defaultValue, axis.max }) {
                table.putInt((int) Math.round(value * 65536));
            }
            table.putShort((short) axis.flags).putShort((short) axis.nameId);
        }
        for (Instance instance : instances) {
            table.putShort((short) instance.nameId).putShort((short) 0);
            for (double value : instance.values) {
                table.putInt((int) Math.round(value * 65536));
            }
            if (postScriptNames) {
                table.putShort((short) instance.postScriptNameId);
            }
        }
        return table.array();
    }
}
