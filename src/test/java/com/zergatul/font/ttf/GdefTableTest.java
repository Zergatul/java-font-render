package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static org.junit.jupiter.api.Assertions.*;

class GdefTableTest {

    @Test
    void readsClassesAndSets() throws FontFormatException {
        GdefTable table = read(GposKerningTest.gdef());
        int[] classes = { 0, GdefTable.BASE, GdefTable.LIGATURE, GdefTable.MARK, GdefTable.MARK, 0 };
        int[] attachmentClasses = { 0, 0, 0, 1, 2, 0 };
        for (int i = 0; i < classes.length; i++) {
            assertEquals(classes[i], table.classOf(2 + i));
            assertEquals(attachmentClasses[i], table.markAttachmentClassOf(2 + i));
        }
        assertEquals(0, CoverageTable.read(table.markGlyphSet(0)).size());
        assertEquals(0, CoverageTable.read(table.markGlyphSet(1)).index(6));
        assertThrows(FontFormatException.class, () -> table.markGlyphSet(2));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3, 0xFFFF })
    void partsAreOptional(int minorVersion) throws FontFormatException {
        GdefTable table = read(words(1, minorVersion, 0, 0, 0, 0, 0, 0, 0));
        assertFalse(table.hasGlyphClasses());
        assertEquals(0, table.classOf(1));
        assertEquals(0, table.markAttachmentClassOf(1));
        assertThrows(FontFormatException.class, () -> table.markGlyphSet(0));
    }

    /** Before version 1.2, the classes can start where the offset of the sets is in later versions. */
    @Test
    void sizeOfTheHeaderDependsOnTheVersion() throws FontFormatException {
        byte[] data = words(1, 0, 12, 0, 0, 0, 1, 7, 1, GdefTable.MARK);
        assertEquals(GdefTable.MARK, read(data).classOf(7));
        assertTrue(read(data).hasGlyphClasses());
        for (int minorVersion : new int[] { 2, 3 }) {
            ByteBuffer.wrap(data).putShort(2, (short) minorVersion);
            assertThrows(FontFormatException.class, () -> read(data));
        }
    }

    @Test
    void ignoresUnusedOffsets() throws FontFormatException {
        assertEquals(0, read(words(1, 3, 0, 1, 0xFFFF, 0, 0, 0xFFFF, 0xFFFF)).classOf(1));
    }

    @Test
    void rejectsMalformedData() throws FontFormatException {
        assertThrows(FontFormatException.class, () -> read(words(2, 0, 0, 0, 0, 0)));
        assertThrows(FontFormatException.class, () -> read(words(1, 0, 99, 0, 0, 0)));
        assertThrows(FontFormatException.class, () -> read(words(1, 0, 0, 0, 0, 11, 1, 0, 0)));

        GdefTable wrongFormat = read(words(1, 2, 0, 0, 0, 0, 14, 2, 1, 0, 8, 1, 0));
        assertThrows(FontFormatException.class, () -> wrongFormat.markGlyphSet(0));
        GdefTable wrongOffset = read(words(1, 2, 0, 0, 0, 0, 14, 1, 1, 0, 7, 1, 0));
        assertThrows(FontFormatException.class, () -> wrongOffset.markGlyphSet(0));

        byte[] data = GposKerningTest.gdef();
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class,
                    () -> CoverageTable.read(read(truncated).markGlyphSet(1)), "length " + length);
        }
    }

    private static GdefTable read(byte[] data) throws FontFormatException {
        return GdefTable.read(new FontReader(data));
    }
}
