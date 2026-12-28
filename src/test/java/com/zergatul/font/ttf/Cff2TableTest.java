package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Cff2Builder.Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CffIndexTest.assertBytes;
import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static com.zergatul.font.ttf.CharStrings.encode;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static org.junit.jupiter.api.Assertions.*;

class Cff2TableTest {

    private static final int STD_HW = 10;
    private static final int BLUE_VALUES = 6;

    /** One axis with a region on either side, and one that applies everywhere. */
    private static final double[][] REGIONS = { { 0, 1, 1 }, { -1, -1, 0 }, { 0, 0, 0 } };

    /** The example at the end of the CFF2 chapter in the OpenType specification. */
    private static final String EXAMPLE = """
            02000500 07CF0C24 C3119B18 00000000 00260001 0000000C 00010000 001C0001
            0002C000 E0000000 C000C000 E0000000 00000002 00000001 00000002 01010305
            200A200A 00000001 010105F7 06DA1277 9FF86C9D AE9AF49A 959FB39F 8B8B8B8B
            859A8B8B 97738B8B 8C808B8B 8B8D8B8B 8C8A8B8B 971706FB 8E95869D 8B8B8D17
            07779FF8 6D9DAD9A F39A959F B39F08FB 8D95091E A0375F0C 098B0C0B C26E9E8C
            170ADB57 F7028C17 0BB39A77 9F828A8D 170C0CDB 9557F702 858B8D17 0C0DF706
            13000000 0101011B BDBDEF8C 108B15F8 8827FB5C 8C1006F8 8807FC88 EFF75C8C
            1006""".replaceAll("\\s", "");

    @Test
    void readsExampleOfTheSpecification() throws FontFormatException {
        Cff2Table table = read(HexFormat.of().parseHex(EXAMPLE), 2);
        ItemVariationStore store = table.variationStore().orElseThrow();
        assertEquals(1, store.axisCount());
        assertEquals(2, store.regionCount());
        assertEquals(1, store.dataCount());
        assertArrayEquals(new int[] { 0, 1 }, store.regions(0));
        assertArrayEquals(new double[] { 0, 0 }, store.defaultScalars().get(0));

        Cff2FontDict dict = table.fontDict(1);
        assertEquals(0, dict.vsindex());
        assertEquals(1, dict.localSubrs().count());
        assertValues(dict, 6, -20, 20, 472, 18, 35, 15, 105, 15, 10, 20, 40, 20);
        assertValues(dict, 7, -250, 10);
        assertValues(dict, 8, -20, 20, 473, 18, 34, 15, 104, 15, 10, 20, 40, 20);
        assertValues(dict, 0x0C09, 0.0375);
        assertValues(dict, 11, 80);
        assertValues(dict, 0x0C0C, 40, 15);
        assertTrue(dict.privateDict().values(0x0C0A).isEmpty());
        for (int glyphId = 0; glyphId < 2; glyphId++) {
            CharStringOutline outline = table.outline(glyphId);
            assertEquals("M 50 0 L 550 0 L 550 500 L 50 500 Z", CharStrings.Path.of(outline).toString());
            assertTrue(Double.isNaN(outline.width()));
        }
        // The regions have their peaks at -0.5 and -1.
        String[] expected = {
                "0.5", "M 50 0 L 550 0 L 550 500 L 50 500 Z", "-0.25", "M 75 0 L 525 0 L 525 500 L 75 500 Z",
                "-0.5", "M 100 0 L 500 0 L 500 500 L 100 500 Z", "-0.75", "M 125 0 L 475 0 L 475 500 L 125 500 Z",
                "-1", "M 150 0 L 450 0 L 450 500 L 150 500 Z",
        };
        for (int i = 0; i < expected.length; i += 2) {
            Cff2Table instance = table.instance(coordinates(Double.parseDouble(expected[i])));
            assertEquals(expected[i + 1], path(instance, 1));
        }
    }

    @Test
    void readsFontWithDefaults() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(bytes(1, 2), bytes()));
        assertEquals(2, table.numGlyphs());
        assertEquals(CffMatrix.DEFAULT, table.fontMatrix());
        assertTrue(table.variationStore().isEmpty());
        assertEquals(0, table.globalSubrs().count());
        assertBytes(table.charString(0), 1, 2);
        assertBytes(table.charString(1));
        assertEquals(0, table.outline(1).contourCount());
        assertEquals(0, table.fontDict(1).localSubrs().count());
        assertEquals(0, table.fontDict(1).vsindex());
        for (int glyphId : new int[] { -1, 2 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> table.charString(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> table.fontDict(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> table.outline(glyphId));
        }
    }

    @ParameterizedTest
    @CsvSource({ "5, 1", "5, 2", "6, 3", "255, 4" })
    void readsAllValues(int headerSize, int offsetSize) throws FontFormatException {
        byte[] data = new Cff2Builder(bytes(14), bytes(15)).headerSize(headerSize).offsetSize(offsetSize)
                .top(CffBuilder.FONT_MATRIX, 0.0005, 0, 0, 0.0005, 0, 0)
                .globalSubrs(bytes(1), bytes(2), bytes(3))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 }, new int[] { 1, 2 }))
                .fonts(null, new Font().value(Cff2Builder.VSINDEX, 1).value(STD_HW, 80).subrs(bytes(4), bytes(5, 6)))
                .build();
        data[1] = 9; // minor version
        Cff2Table table = read(data, 2);
        assertBytes(table.charString(1), 15);
        assertEquals(new CffMatrix(0.0005, 0, 0, 0.0005, 0, 0), table.fontMatrix());
        assertEquals(2, table.variationStore().orElseThrow().dataCount());
        Cff2FontDict dict = table.fontDict(0);
        assertSame(dict, table.fontDict(1));
        assertEquals(1, dict.vsindex());
        assertValues(dict, STD_HW, 80);
        assertEquals(3, table.globalSubrs().count());
        assertBytes(table.globalSubrs().get(-105), 3);
        assertBytes(dict.localSubrs().get(-107), 4);
        assertBytes(dict.localSubrs().get(-106), 5, 6);
    }

    // Font dictionaries

    @ParameterizedTest
    @ValueSource(strings = {
            "00" + "000101020202",
            "03" + "0003" + "000000" + "000101" + "000302" + "0006",
            "04" + "00000003" + "000000000000" + "000000010001" + "000000030002" + "00000006",
    })
    void selectsFontDictionariesOfGlyphs(String selection) throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(new byte[6][0]).fonts(HexFormat.of().parseHex(selection),
                new Font().value(STD_HW, 100), new Font().value(STD_HW, 200), new Font().value(STD_HW, 300)));
        int[] expected = { 100, 200, 200, 300, 300, 300 };
        for (int i = 0; i < 6; i++) {
            assertValues(table.fontDict(i), STD_HW, expected[i]);
        }
    }

    @Test
    void format4SupportsMoreThan256FontDictionaries() throws FontFormatException {
        Font[] fonts = new Font[700];
        Arrays.setAll(fonts, i -> new Font().value(STD_HW, i));
        byte[] selection = bytes(4, 0, 0, 0, 2, 0, 0, 0, 0, 2, 0xBB, 0, 0, 0, 1, 1, 0, 0, 0, 0, 2);
        Cff2Table table = read(new Cff2Builder(new byte[2][0]).fonts(selection, fonts));
        assertValues(table.fontDict(0), STD_HW, 699);
        assertValues(table.fontDict(1), STD_HW, 256);
        assertError("uses font dictionary 699, but there are 699", new Cff2Builder(new byte[2][0])
                .fonts(selection, Arrays.copyOf(fonts, 699)));
    }

    @Test
    void selectionIsOnlyRequiredForSeveralFontDictionaries() throws FontFormatException {
        Font font = new Font().value(STD_HW, 5);
        assertValues(read(new Cff2Builder(new byte[3][0]).fonts(null, font)).fontDict(2), STD_HW, 5);
        assertValues(read(new Cff2Builder(new byte[3][0]).fonts(bytes(0, 0, 0, 0), font)).fontDict(2), STD_HW, 5);
        assertError("FDSelect is missing", new Cff2Builder(new byte[3][0]).fonts(null, font, font));
        assertError("invalid number of font dictionaries 0", new Cff2Builder(new byte[3][0]).fonts(null));
    }

    @Test
    void rejectsInvalidSelections() {
        assertSelectionError("unsupported format 1", 1, 0, 0, 0);
        assertSelectionError("uses font dictionary 2, but there are 2", 0, 0, 2, 1);
        assertSelectionError("FDSelect, offset 1", 4, 0, 0, 0, 0, 0, 0, 0, 3); // no ranges
        assertSelectionError("has no ranges", 4, 0, 0, 0, 0, 0, 0, 0, 3);
        assertSelectionError("first range must start at glyph 0", 4, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 3);
        assertSelectionError("invalid end 4", 4, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4);
        assertSelectionError("invalid end 0", 4, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        assertSelectionError("invalid end 4294967295", 4, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 255, 255, 255, 255);
        assertSelectionError("ranges end at glyph 2", 4, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2);
        assertSelectionError("uses font dictionary 256", 4, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 3);
        // The number of ranges does not cause any work.
        assertSelectionError("range 1 from glyph 3 has invalid end",
                4, 255, 255, 255, 255, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0, 0, 0, 0, 0, 3);
    }

    private static void assertSelectionError(String message, int... selection) {
        assertError(message, new Cff2Builder(new byte[3][0]).fonts(bytes(selection), new Font(), new Font()));
    }

    @Test
    void malformedFontDictionariesOnlyAffectTheirGlyphs() throws FontFormatException {
        byte[] glyph = encode("5 hmoveto");
        Font good = new Font().value(STD_HW, 7);
        Font[] fonts = {
                good,
                new Font().dict(CffBuilder.PRIVATE, 5), // one operand
                new Font().dict(CffBuilder.PRIVATE, 1, 1_000_000),
                new Font().dict(CffBuilder.PRIVATE, 1, 6), // in the Top DICT
                new Font().value(CffBuilder.SUBRS, 1_000_000),
                new Font().value(CffBuilder.SUBRS, 1), // inside the dictionary itself
                new Font().value(Cff2Builder.BLEND, 5, 1), // without a variation store
                new Font().value(Cff2Builder.VSINDEX, 0.5),
                good,
        };
        byte[][] glyphs = new byte[fonts.length][];
        Arrays.fill(glyphs, glyph);
        byte[] selection = new byte[1 + fonts.length];
        for (int i = 0; i < fonts.length; i++) {
            selection[1 + i] = (byte) i;
        }
        Cff2Table table = read(new Cff2Builder(glyphs).fonts(selection, fonts));
        for (int i = 0; i < fonts.length; i++) {
            int glyphId = i;
            if (fonts[i] == good) {
                assertEquals("M 5 0 Z", CharStrings.Path.of(table.outline(i)).toString());
            } else {
                for (int j = 0; j < 2; j++) { // Errors do not depend on earlier requests.
                    assertThrows(FontFormatException.class, () -> table.fontDict(glyphId), "font " + i);
                    assertThrows(FontFormatException.class, () -> table.outline(glyphId), "font " + i);
                }
            }
        }
        assertError("blend: the font has no variation store", () -> table.fontDict(6));
        assertError("vsindex must be an integer", () -> table.fontDict(7));
    }

    @Test
    void privateDictionariesAreRequiredButCanBeEmpty() throws FontFormatException {
        assertEquals(0, read(new Cff2Builder(new byte[1][0])
                .fonts(null, new Font().dict(CffBuilder.PRIVATE, 0, 0))).fontDict(0).localSubrs().count());
        // Replaces the operator by another one.
        byte[] data = new Cff2Builder(new byte[1][0]).build();
        data[data.length - 1] = 5;
        Cff2Table table = read(data, 1);
        assertError("Private is missing", () -> table.fontDict(0));
    }

    @Test
    void sharedFontDictionariesAreReadOnDemand() {
        // 65,536 dictionaries refer to the same 65,535 bytes. Reading all of them would take 4 GB.
        int count = 0x10000;
        byte[] dict = CffBuilder.dict(CffBuilder.PRIVATE, 0xFFFF, 3_000_000);
        GlyfTableTest.Data dicts = new GlyfTableTest.Data();
        dicts.bytes(bytes(0, 1, 0, 0, 3));
        for (int i = 0; i <= count; i++) {
            int offset = 1 + i * dict.length;
            dicts.bytes(bytes(offset >> 16, offset >> 8, offset));
        }
        for (int i = 0; i < count; i++) {
            dicts.bytes(dict);
        }
        byte[] start = new Cff2Builder(new byte[2][0]).fonts(bytes(0, 0, 0)).top(CffBuilder.FD_ARRAY, 100_000).build();
        byte[] data = Arrays.copyOf(start, 4_000_000);
        byte[] array = dicts.toArray();
        System.arraycopy(array, 0, data, 100_000, array.length);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertTrue(read(data, 2).fontDict(1).privateDict().has(0));
        });
    }

    @Test
    void threadsShareFontDictionaries() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(new byte[4][0]).fonts(null, new Font().value(STD_HW, 1)));
        List<Cff2FontDict> dicts = IntStream.range(0, 1000).parallel().mapToObj(i -> {
            try {
                return table.fontDict(i % 4);
            } catch (FontFormatException e) {
                throw new AssertionError(e);
            }
        }).toList();
        dicts.forEach(dict -> assertSame(dicts.getFirst(), dict));
    }

    // Variations

    @Test
    void blendsValuesOfPrivateDictionaries() throws FontFormatException {
        byte[] store = Cff2Builder.store(1, REGIONS, new int[] { 0, 1 }, new int[] { 0, 2 });
        Cff2Table table = read(new Cff2Builder(new byte[2][0]).store(store).fonts(bytes(0, 0, 1),
                // The first list has no effect, and the last delta of the second one always applies.
                new Font().value(Cff2Builder.BLEND, 10, 20, 1, 2, 3, 4, 2).value(BLUE_VALUES, 30),
                new Font().value(Cff2Builder.VSINDEX, 1).value(Cff2Builder.BLEND, 5, 10, 20, 1, 2, 3, 4.5, 2)
                        .value(BLUE_VALUES, 30)));
        assertValues(table.fontDict(0), BLUE_VALUES, 10, 20, 30);
        assertValues(table.fontDict(1), BLUE_VALUES, 5, 12, 24.5, 30);
    }

    @Test
    void onlyBlendedValuesNeedTheirRegions() throws FontFormatException {
        // An invalid default does not matter to charstrings that select a list or have no variations.
        byte[] store = Cff2Builder.store(1, REGIONS, new int[] { 0 });
        Cff2Table table = read(new Cff2Builder(
                encode("5 hmoveto"), encode("0 vsindex 5 1 1 blend hmoveto"), encode("5 1 1 blend hmoveto"))
                .store(store).fonts(null, new Font().value(Cff2Builder.VSINDEX, 9)));
        assertEquals("M 5 0 Z", CharStrings.Path.of(table.outline(0)).toString());
        assertEquals("M 5 0 Z", CharStrings.Path.of(table.outline(1)).toString());
        assertError("variation data 9 does not exist", () -> table.outline(2));
        Cff2Table blended = read(new Cff2Builder(new byte[1][0]).store(store).fonts(null,
                new Font().value(Cff2Builder.VSINDEX, 9).value(Cff2Builder.BLEND, 5, 1, 1).value(STD_HW)));
        assertError("blend: item variation store: variation data 9 does not exist", () -> blended.fontDict(0));
    }

    @Test
    void instancesBlendPrivateDictionariesOnTheirOwn() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(encode("-107 callsubr"), encode("-107 callsubr"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 }, new int[] { 1, 2 }))
                .fonts(bytes(0, 0, 1),
                        new Font().value(Cff2Builder.BLEND, 10, 20, 4, -8, 2).value(BLUE_VALUES)
                                .subrs(encode("5 10 1 blend hmoveto")),
                        new Font().value(Cff2Builder.VSINDEX, 1).value(Cff2Builder.BLEND, 10, 4, 1, 1)
                                .value(STD_HW).subrs(encode("5 10 1 1 blend vmoveto"))));
        Cff2Table light = table.instance(coordinates(-1));
        Cff2Table bold = table.instance(coordinates(0.5));
        for (int i = 0; i < 2; i++) { // Later requests use cached dictionaries.
            assertValues(table.fontDict(0), BLUE_VALUES, 10, 20);
            assertValues(light.fontDict(0), BLUE_VALUES, 10, 20);
            assertValues(bold.fontDict(0), BLUE_VALUES, 12, 16);
            assertValues(table.fontDict(1), STD_HW, 11);
            assertValues(light.fontDict(1), STD_HW, 15);
            assertValues(bold.fontDict(1), STD_HW, 11);
            assertEquals(List.of("M 5 0 Z", "M 0 6 Z"), List.of(path(table, 0), path(table, 1)));
            assertEquals(List.of("M 5 0 Z", "M 0 16 Z"), List.of(path(light, 0), path(light, 1)));
            assertEquals(List.of("M 10 0 Z", "M 0 6 Z"), List.of(path(bold, 0), path(bold, 1)));
            assertSame(bold.fontDict(0), bold.fontDict(0));
        }
        // What does not vary is shared.
        assertSame(table.fontDict(1).localSubrs(), bold.fontDict(1).localSubrs());
        assertEquals(1, bold.fontDict(1).vsindex());
        assertSame(table.globalSubrs(), bold.globalSubrs());
        assertBytes(bold.charString(0), encode("-107 callsubr")[0], encode("-107 callsubr")[1]);
    }

    @Test
    void instancesDoNotDependOnEachOther() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(encode("5 8 1 blend hmoveto"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 })));
        assertSame(table, table.instance(coordinates(0)));
        Cff2Table bold = table.instance(coordinates(1));
        assertSame(table, bold.instance(coordinates(0)));
        assertEquals("M 9 0 Z", path(bold.instance(coordinates(0.5)), 0)); // not relative to the other one
        assertEquals("M 13 0 Z", path(bold, 0));
        assertEquals("M 5 0 Z", path(table, 0));

        List<Cff2Table> tables = IntStream.rangeClosed(0, 8).mapToObj(i -> {
            try {
                return table.instance(coordinates(i / 8.0));
            } catch (FontFormatException e) {
                throw new AssertionError(e);
            }
        }).toList();
        IntStream.range(0, 9000).parallel().forEach(i -> {
            try {
                assertEquals("M " + (5 + i % 9) + " 0 Z", path(tables.get(i % 9), 0));
            } catch (FontFormatException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void positionsNeedMatchingRegions() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(encode("5 8 1 blend hmoveto"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 })));
        assertSame(table, table.instance(coordinates()));
        assertSame(table, table.instance(coordinates(0, 0)));
        assertError("there are regions for 1 axes, but the font has 2", () -> table.instance(coordinates(0, 1)));
        assertEquals("M 5 0 Z", path(table, 0));
        // Nothing varies in a font without regions.
        Cff2Table fixed = read(new Cff2Builder(encode("5 hmoveto")));
        assertSame(fixed, fixed.instance(coordinates(0, 1)));
    }

    /** Blended offsets are not allowed. They work as long as their default value does, but never select other data. */
    @Test
    void positionsCannotMoveSubroutines() throws FontFormatException {
        // The builder writes the offset after the operands of the blend operator, which is the last one that counts.
        Font font = new Font().value(Cff2Builder.BLEND, 0, 3, 1).value(STD_HW).subrs(encode("5 hmoveto"));
        int size = 6 + CffBuilder.dict(Cff2Builder.BLEND, 0, 3, 1).length + CffBuilder.dict(STD_HW).length;
        int blended = CffBuilder.dict(Cff2Builder.BLEND, 99, 1, 1).length + CffBuilder.dict(CffBuilder.SUBRS).length;
        font.value(Cff2Builder.BLEND, size + blended, 1, 1).value(CffBuilder.SUBRS);
        Cff2Table table = read(new Cff2Builder(encode("-107 callsubr"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 })).fonts(null, font));
        assertEquals("M 5 0 Z", path(table, 0));
        for (double coordinate : new double[] { 0.5, 1 }) {
            Cff2Table instance = table.instance(coordinates(coordinate));
            assertEquals("M 5 0 Z", path(instance, 0));
            assertValues(instance.fontDict(0), STD_HW, 3 * coordinate);
        }
    }

    @Test
    void malformedDataOnlyAffectsItsGlyphsInInstances() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(encode("5 8 1 blend hmoveto"), encode("5 8 1 blend hmoveto"),
                encode("5 1 blend hmoveto"), encode("9 vsindex"), encode("5 8 1 blend hmoveto"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 }))
                .fonts(bytes(0, 0, 1, 0, 0, 2), new Font(),
                        new Font().value(Cff2Builder.VSINDEX, 7).value(Cff2Builder.BLEND, 1, 1, 1).value(STD_HW),
                        // too large, but only where the delta applies
                        new Font().value(Cff2Builder.BLEND, 1.5e308, 1.5e308, 1).value(STD_HW)));
        Cff2Table instance = table.instance(coordinates(1));
        for (int i = 0; i < 2; i++) {
            assertEquals("M 13 0 Z", path(instance, 0));
            assertError("variation data 7 does not exist", () -> instance.outline(1));
            assertError("cannot blend 1 values", () -> instance.outline(2));
            assertError("variation data 9 does not exist", () -> instance.outline(3));
            assertError("blended value is too large", () -> instance.outline(4));
            assertEquals("M 5 0 Z", path(table, 4));
        }
    }

    @Test
    void lengthOfVariationStoreIsChecked() throws FontFormatException {
        byte[] store = Cff2Builder.store(1, REGIONS, new int[] { 0 });
        assertError("unexpected end of data", new Cff2Builder(new byte[1][0]).store(store).storeLength(12));
        assertError("item variation store is out of bounds",
                new Cff2Builder(new byte[1][0]).store(store).storeLength(0xFFFE));
        // The largest value also stands for all larger ones.
        assertArrayEquals(new int[] { 0 }, read(new Cff2Builder(new byte[1][0]).store(store).storeLength(0xFFFF))
                .variationStore().orElseThrow().regions(0));
    }

    // Structure

    @Test
    void glyphCountHasToMatchTheProfile() throws FontFormatException {
        byte[] data = new Cff2Builder(new byte[3][0]).build();
        assertEquals(3, read(data, 3).numGlyphs());
        assertError("has 3 charstrings, but 'maxp' has 2 glyphs", () -> read(data, 2));
        assertError("has 3 charstrings, but 'maxp' has 4 glyphs", () -> read(data, 4));
    }

    @Test
    void rejectsInvalidHeaders() {
        byte[] cff = new Cff2Builder(new byte[1][0]).build();
        cff[0] = 1;
        assertError("unsupported major version 1", () -> read(cff, 1));
        assertError("invalid header size 4", new Cff2Builder(new byte[1][0]).headerSize(4));
        byte[] tooLong = new Cff2Builder(new byte[1][0]).build();
        tooLong[3] = 1;
        assertError("Top DICT is out of bounds", () -> read(tooLong, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, 5, 20, 1_000_000, Integer.MAX_VALUE })
    void rejectsInvalidOffsets(int offset) {
        assertError("CharStrings", new Cff2Builder(new byte[1][0]).top(CffBuilder.CHAR_STRINGS, offset));
        assertError("FDArray", new Cff2Builder(new byte[1][0]).top(CffBuilder.FD_ARRAY, offset));
        assertError("FDSelect", new Cff2Builder(new byte[1][0]).top(CffBuilder.FD_SELECT, offset));
        assertError("VariationStore", new Cff2Builder(new byte[1][0]).top(Cff2Builder.VARIATION_STORE, offset));
    }

    @Test
    void matrixHasToBeScale() throws FontFormatException {
        assertEquals(1, read(new Cff2Builder(new byte[1][0]).top(CffBuilder.FONT_MATRIX, 1, 0, 0, 1, 0, 0))
                .fontMatrix().a());
        Number[][] invalid = {
                { 0, 0, 0, 0, 0, 0 }, { -1, 0, 0, -1, 0, 0 }, { 0.5, 0, 0, 0.25, 0, 0 }, { 1, 0.5, 0, 1, 0, 0 },
                { 1, 0, 0.5, 1, 0, 0 }, { 1, 0, 0, 1, 3, 0 }, { 1, 0, 0, 1, 0, 3 },
        };
        for (Number[] matrix : invalid) {
            assertError("FontMatrix must be a positive scale",
                    new Cff2Builder(new byte[1][0]).top(CffBuilder.FONT_MATRIX, matrix));
        }
        assertError("FontMatrix must have 6 operands", new Cff2Builder(new byte[1][0]).top(CffBuilder.FONT_MATRIX, 1));
    }

    @Test
    void malformedCharstringOffsetsOnlyAffectTheirGlyphs() throws FontFormatException {
        // offsets 1, 2, 9, 3
        Cff2Table table = read(new Cff2Builder()
                .charStringsIndex(bytes(0, 0, 0, 3, 1, 1, 2, 9, 3, 14, 15)).build(), 3);
        assertBytes(table.charString(0), 14);
        assertThrows(FontFormatException.class, () -> table.outline(1));
        assertThrows(FontFormatException.class, () -> table.outline(2));
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        byte[] data = example();
        useAll(read(data, 3));
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> useAll(read(truncated, 3)), "length " + length);
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() {
        Random random = new Random(36);
        byte[] data = example();
        int accepted = 0;
        for (int i = 0; i < 40_000; i++) {
            byte[] damaged = data.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                Cff2Table table = read(damaged, 3);
                useAll(table);
                useAll(table.instance(coordinates(i % 2 == 0 ? 0.3 : -0.7)));
                accepted++;
            } catch (FontFormatException _) {
                // expected for most of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 39_000, accepted + " were accepted");
    }

    private static void useAll(Cff2Table table) throws FontFormatException {
        for (int glyphId = 0; glyphId < 3; glyphId++) {
            table.fontDict(glyphId);
            CharStrings.Path path = CharStrings.Path.of(table.outline(glyphId));
            assertTrue(path.coordinates().stream().allMatch(Double::isFinite));
        }
    }

    private static byte[] example() {
        return new Cff2Builder(encode("1 vsindex 5 1 2 1 blend -107 callsubr 3 hlineto"),
                encode("7 1 1 blend -107 callsubr -107 callgsubr"), encode("1 2 5 6 1 blend rmoveto -107 callgsubr"))
                .offsetSize(1).globalSubrs(encode("3 4 rlineto"))
                .store(Cff2Builder.store(1, REGIONS, new int[] { 0 }, new int[] { 1, 2 }))
                .fonts(bytes(4, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 1, 0, 0, 0, 3),
                        new Font().value(Cff2Builder.BLEND, 1, 2, 3, 4, 2).value(BLUE_VALUES)
                                .subrs(encode("hmoveto")),
                        new Font().value(Cff2Builder.VSINDEX, 1).subrs(encode("vmoveto")))
                .build();
    }

    @Test
    void opensFontsAndCollections() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF2");
        tables.put("CFF2", new Cff2Builder(new byte[4][0]).build());
        assertThrows(FontFormatException.class,
                () -> Cff2Table.read(FontFaceTest.file(tables).directory(0))); // The font has 5 glyphs.
        byte[][] glyphs = { {}, {}, {}, {}, encode("5 hmoveto") };
        tables.put("CFF2", new Cff2Builder(glyphs).build());
        FontFile file = new FontFile(new FontReader(FontFaceTest.collection(FontFaceTest.trueType(), tables)));
        assertEquals("M 5 0 Z", CharStrings.Path.of(Cff2Table.read(file.directory(1)).outline(4)).toString());
        assertError("required table 'CFF2' is missing", () -> Cff2Table.read(file.directory(0)));
        assertEquals("M 10.24 0 Z", CharStrings.Path.of(file.face(1).outline(4)).toString()); // 2048 units per em
    }

    private static String path(Cff2Table table, int glyphId) throws FontFormatException {
        return CharStrings.Path.of(table.outline(glyphId)).toString();
    }

    private static void assertValues(Cff2FontDict dict, int operator, double... expected) {
        assertArrayEquals(expected, dict.privateDict().values(operator).orElseThrow());
    }

    private static Cff2Table read(Cff2Builder builder) throws FontFormatException {
        return read(builder.build(), builder.glyphCount());
    }

    private static Cff2Table read(byte[] data, int numGlyphs) throws FontFormatException {
        return Cff2Table.read(new FontReader(data), new MaxpTable(numGlyphs));
    }

    private static void assertError(String message, Cff2Builder builder) {
        assertError(message, () -> read(builder));
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
