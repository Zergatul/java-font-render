package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class FontFileTest {

    @Test
    void standaloneHasOneFace() throws FontFormatException {
        var file = read(ByteBuffer.allocate(12).putInt(0x00010000));
        assertEquals(1, file.faceCount());
        assertFalse(file.directory(0).isCff());
        assertThrows(IndexOutOfBoundsException.class, () -> file.directory(1));
    }

    @Test
    void facesCanShareTablesAndUseDifferentOutlineFormats() throws FontFormatException {
        for (int version : new int[] { 0x00010000, 0x00020000 }) {
            ByteBuffer buffer = header(92, version, 2).putInt(32).putInt(60);
            buffer.position(32); // Leave room for the v2 signature fields.
            for (int format : new int[] { 0x00010000, 0x4F54544F }) {
                buffer.putInt(format).putShort((short) 1).putShort((short) 0).putInt(0);
                buffer.putInt(0x6E616D65).putInt(0).putInt(88).putInt(4); // name
            }
            buffer.putInt(1234);
            FontFile file = read(buffer);
            assertEquals(2, file.faceCount());
            assertTrue(file.directory(1).isCff());
            assertFalse(file.directory(0).isCff());
            assertEquals(1234, file.directory(0).open("name").readInt32());
            assertEquals(1234, file.directory(1).open("name").readInt32());
        }
    }

    @Test
    void rejectsInvalidOrTruncatedHeadersBeforeReadingFaces() {
        assertThrows(FontFormatException.class, () -> read(header(16, 0x00030000, 1)));
        assertThrows(FontFormatException.class, () -> read(header(16, 0x00010001, 1)));
        assertThrows(FontFormatException.class, () -> read(header(12, 0x00010000, 0)));
        assertThrows(FontFormatException.class, () -> read(header(16, 0x00010000, -1)));
        assertThrows(FontFormatException.class, () -> read(header(19, 0x00010000, 2)));
        assertThrows(FontFormatException.class, () -> read(header(27, 0x00020000, 1)));
    }

    @Test
    void badOffsetsFailOnlyWhenThatFaceIsRead() throws FontFormatException {
        FontFile file = read(header(32, 0x00010000, 2).putInt(-1).putInt(20).putInt(0x00010000));
        assertThrows(FontFormatException.class, () -> file.directory(0));
        assertFalse(file.directory(1).isCff());
    }

    private static ByteBuffer header(int size, int version, int count) {
        return ByteBuffer.allocate(size).putInt(0x74746366).putInt(version).putInt(count);
    }

    private static FontFile read(ByteBuffer buffer) throws FontFormatException {
        return new FontFile(new FontReader(buffer.array()));
    }
}
