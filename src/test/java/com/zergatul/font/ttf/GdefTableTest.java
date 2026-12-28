package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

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

    /** The number of axes is only compared with that of the font in {@link FontFace}. */
    @Test
    void readsTheVariationStore() throws FontFormatException {
        byte[] store = VariationBuilder.store(1, new double[][] { { 0, 1, 1 } },
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 7 }));
        GdefTable table = read(VariationBuilder.withStore(GposKerningTest.gdef(), store));
        assertEquals(7, table.variationStore().orElseThrow()
                .scalars(ItemVariationStoreTest.coordinates(1)).delta(0, 0));
        assertEquals(Optional.empty(), table.variationProblem());
        assertEquals(GdefTable.MARK, table.classOf(5));
        assertEquals(1, table.markAttachmentClassOf(5));
        assertEquals(0, CoverageTable.read(table.markGlyphSet(1)).index(6));

        // The field does not exist before version 1.3.
        for (byte[] other : List.of(GposKerningTest.gdef(), words(1, 3, 0, 0, 0, 0, 0, 0, 0),
                words(1, 2, 0, 0, 0, 0, 0, 0xFFFF, 0xFFFF))) {
            assertEquals(Optional.empty(), read(other).variationStore());
            assertEquals(Optional.empty(), read(other).variationProblem());
        }
    }

    @Test
    void malformedVariationStoresOnlyAffectVariations() throws FontFormatException {
        byte[] store = VariationBuilder.store(1, new double[][] { { 0, 1, 1 } });
        byte[] valid = VariationBuilder.withStore(GposKerningTest.gdef(), store);
        List<byte[]> malformed = new ArrayList<>();
        for (int offset : new int[] { 1, 17, valid.length, valid.length + 1, -1 }) {
            malformed.add(ByteBuffer.wrap(valid.clone()).putInt(14, offset).array());
        }
        for (int length = 1; length <= store.length; length++) {
            malformed.add(Arrays.copyOf(valid, valid.length - length));
        }
        for (byte[] data : malformed) {
            GdefTable table = read(data);
            assertEquals(Optional.empty(), table.variationStore());
            assertTrue(table.variationProblem().isPresent());
            assertEquals(GdefTable.MARK, table.classOf(5));
            assertEquals(2, table.markAttachmentClassOf(6));
            assertEquals(0, CoverageTable.read(table.markGlyphSet(1)).index(6));
        }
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
