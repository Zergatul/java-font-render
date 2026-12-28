package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class FontReaderTest {

    @Test
    void readsBigEndianIntegers() throws IOException {
        FontReader reader = reader(
                0xFE, 0xFE,
                0x80, 0x01, 0x80, 0x01,
                0x80, 0x00, 0x00, 0x01, 0x80, 0x00, 0x00, 0x01,
                0x12, 0x34, 0x56, 0x78,
                0xFE, 0xDC, 0xBA);
        assertEquals(254, reader.readUInt8());
        assertEquals(-2, reader.readInt8());
        assertEquals(0x8001, reader.readUInt16());
        assertEquals(-32767, reader.readInt16());
        assertEquals(0x80000001L, reader.readUInt32());
        assertEquals(-2147483647, reader.readInt32());
        assertEquals(0x12345678L, reader.readUInt32());
        assertEquals(0xFEDCBA, reader.readUInt24());
        assertEquals(0, reader.remaining());
    }

    @Test
    void readsFixedPointNumbers() throws IOException {
        FontReader fixed = reader(0x00, 0x01, 0x80, 0x00, 0xFF, 0xFF, 0x80, 0x00, 0x80, 0x00, 0x00, 0x00);
        assertEquals(1.5, fixed.readFixed());
        assertEquals(-0.5, fixed.readFixed());
        assertEquals(-32768.0, fixed.readFixed());

        // Examples from the OpenType specification.
        FontReader f2Dot14 = reader(0x7F, 0xFF, 0x70, 0x00, 0x00, 0x01, 0x00, 0x00, 0xFF, 0xFF, 0x80, 0x00);
        assertEquals(1 + 16383 / 16384.0, f2Dot14.readF2Dot14());
        assertEquals(1.75, f2Dot14.readF2Dot14());
        assertEquals(1 / 16384.0, f2Dot14.readF2Dot14());
        assertEquals(0.0, f2Dot14.readF2Dot14());
        assertEquals(-1 / 16384.0, f2Dot14.readF2Dot14());
        assertEquals(-2.0, f2Dot14.readF2Dot14());
    }

    @Test
    void failedReadReportsLocationAndKeepsPosition() throws IOException {
        FontReader reader = reader(1, 2, 3, 4, 5).slice(2, 3, "test data");
        reader.skip(1);
        FontFormatException e = assertThrows(FontFormatException.class, reader::readUInt32);
        assertEquals("test data, offset 1 (file offset 3): unexpected end of data, need 4 bytes, 2 remaining",
                e.getMessage());
        assertEquals(1, reader.position());
        assertEquals(0x0405, reader.readUInt16());
    }

    @Test
    void seeksAndSkipsWithinBounds() throws IOException {
        FontReader reader = reader(0, 1, 2, 3, 4, 5).slice(1, 4, "test data");
        reader.seek(2);
        assertEquals(3, reader.readUInt8());
        reader.seek(0);
        reader.skip(1);
        assertEquals(2, reader.readUInt8());
        reader.skip(2);
        assertEquals(4, reader.position());
        reader.seek(4);

        reader.seek(1);
        for (long position : new long[] { -1, 5, 1L << 32, Long.MIN_VALUE, Long.MAX_VALUE }) {
            assertThrows(FontFormatException.class, () -> reader.seek(position));
        }
        for (long count : new long[] { -1, 4, 1L << 32, Long.MIN_VALUE, Long.MAX_VALUE }) {
            assertThrows(FontFormatException.class, () -> reader.skip(count));
        }
        assertEquals(1, reader.position());
    }

    @Test
    void slicesAreIndependentAndShareData() throws IOException {
        byte[] data = { 0, 1, 2, 3, 4, 5 };
        FontReader parent = new FontReader(data);
        parent.seek(5);
        FontReader first = parent.slice(1, 4, "first");
        FontReader nested = first.slice(1, 2, "nested");
        assertEquals(1, first.readUInt8());
        assertEquals(0, nested.position());
        assertEquals(2, nested.length());

        data[2] = 42;
        assertEquals(42, nested.readUInt8());
        assertEquals(3, nested.readUInt8());
        assertThrows(FontFormatException.class, nested::readUInt8);
        assertEquals(1, first.position());
        assertEquals(5, parent.position());
    }

    @Test
    void checksSliceBoundsWithoutOverflow() throws IOException {
        FontReader reader = reader(0, 1, 2, 3).slice(1, 3, "parent");
        assertEquals(0, reader.slice(3, 0, "empty").length());
        long[][] ranges = {
                { -1, 1 }, { 0, -1 }, { 4, 0 }, { 0, 4 }, { 3, 1 },
                { 1L << 32, 0 }, { 0, 1L << 32 }, { 0xFFFFFFFFL, 0xFFFFFFFFL },
                { 1, Long.MAX_VALUE }, { Long.MAX_VALUE, Long.MAX_VALUE }
        };
        for (long[] range : ranges) {
            assertThrows(FontFormatException.class, () -> reader.slice(range[0], range[1], "child"),
                    () -> range[0] + ", " + range[1]);
        }
    }

    @Test
    void readsABoundedSliceAndAdvancesOnlyOnSuccess() throws IOException {
        FontReader reader = reader(0, 1, 2, 3, 4).slice(1, 3, "parent");
        reader.skip(1);
        assertThrows(FontFormatException.class, () -> reader.readSlice(3, "too long"));
        assertEquals(1, reader.position());
        FontReader child = reader.readSlice(2, "child");
        assertEquals(0, reader.remaining());
        assertEquals(0x0203, child.readUInt16());
        assertEquals(0, child.remaining());
    }

    @Test
    void slicesFromAnOffsetToTheEnd() throws IOException {
        FontReader reader = reader(0, 1, 2, 3, 4).slice(1, 3, "parent");
        reader.seek(1);
        FontReader slice = reader.sliceFrom(2, "child");
        assertEquals(1, slice.length());
        assertEquals(3, slice.readUInt8());
        assertEquals(0, reader.sliceFrom(3, "empty").length());
        for (long offset : new long[] { -1, 4, 1L << 32, Long.MIN_VALUE, Long.MAX_VALUE }) {
            assertThrows(FontFormatException.class, () -> reader.sliceFrom(offset, "child"));
        }
    }

    @Test
    void readsBytesWithinBounds() throws IOException {
        FontReader reader = reader(0, 1, 2, 3, 4).slice(1, 3, "test data");
        reader.skip(1);
        assertArrayEquals(new byte[] { 2, 3 }, reader.readBytes(2));
        assertArrayEquals(new byte[0], reader.readBytes(0));
        reader.seek(1);
        assertThrows(FontFormatException.class, () -> reader.readBytes(3));
        assertThrows(FontFormatException.class, () -> reader.readBytes(-1));
        assertEquals(1, reader.position());
    }

    @Test
    void opensFile(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("font.ttf");
        Files.write(path, new byte[] { 0x12, 0x34 });
        FontReader reader = FontReader.open(path);
        assertEquals(2, reader.length());
        assertEquals(0x1234, reader.readUInt16());
    }

    private static FontReader reader(int... values) {
        byte[] data = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            data[i] = (byte) values[i];
        }
        return new FontReader(data);
    }
}
