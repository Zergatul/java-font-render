package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.FvarTableTest.Instance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Variation settings, their conversion into normalized coordinates, and the access through {@link FontFace}. */
class FontVariationsTest {

    private static final int ONE = NormalizedCoordinates.ONE;

    private static final Axis WEIGHT = new Axis("wght", 100, 400, 900, 0, 4); // The ID of the full name is invalid.
    private static final Axis WIDTH = new Axis("wdth", 50, 100, 100, 1, 257);
    private static final double[] WEIGHT_MAP = { -1, -1, 0, 0, 0.5, 0.25, 1, 1 };

    // Settings

    @Test
    void settingsAreImmutable() {
        Map<String, Double> values = new HashMap<>(Map.of("wght", 700.0));
        VariationSettings settings = new VariationSettings(values);
        values.put("wght", 1.0);
        assertEquals(Map.of("wght", 700.0), settings.values());
        assertThrows(UnsupportedOperationException.class, () -> settings.values().clear());

        VariationSettings changed = settings.with("wdth", 80).with("wght", 300);
        assertEquals(Map.of("wght", 700.0), settings.values());
        assertEquals(Map.of("wght", 300.0, "wdth", 80.0), changed.values());
        assertEquals(VariationSettings.DEFAULT.with("wght", 300).with("wdth", 80), changed);
        assertEquals(VariationSettings.DEFAULT.with("wght", 300).with("wdth", 80).hashCode(), changed.hashCode());
        assertEquals(Map.of(), VariationSettings.DEFAULT.values());
    }

    /** Units are 1/65536. The specification requires ties to go to the greater number. */
    @ParameterizedTest
    @CsvSource({ "0.49, 0", "0.5, 1", "1.5, 2", "-0.5, 0", "-0.51, -1", "-1.5, -1", "65535.5, 65536",
            "2147483646.5, 2147483647", "1e300, 2147483647", "-1e300, -2147483648" })
    void settingsAreRoundedToFixedPointNumbers(double units, long expected) {
        double value = VariationSettings.DEFAULT.with("wght", units / 65536).values().get("wght");
        assertEquals(expected / 65536.0, value);
    }

    @Test
    void rejectsInvalidSettings() {
        for (double value : new double[] { Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY }) {
            assertThrows(IllegalArgumentException.class, () -> VariationSettings.DEFAULT.with("wght", value));
        }
        for (String tag : List.of("", "wgt", "weight", "w\u00E4ht")) {
            assertThrows(IllegalArgumentException.class, () -> VariationSettings.DEFAULT.with(tag, 1));
        }
        assertThrows(NullPointerException.class, () -> VariationSettings.DEFAULT.with(null, 1));
    }

    // Coordinates

    @Test
    void coordinatesAreImmutable() {
        int[] values = { ONE, 0, -ONE / 2 };
        NormalizedCoordinates coordinates = new NormalizedCoordinates(values);
        values[0] = 0;
        assertEquals(3, coordinates.axisCount());
        assertEquals(ONE, coordinates.fixedValue(0));
        assertEquals(1, coordinates.value(0));
        assertEquals(-0.5, coordinates.value(2));
        assertFalse(coordinates.isDefault());
        assertTrue(new NormalizedCoordinates(0, 0).isDefault());
        assertEquals(new NormalizedCoordinates(ONE, 0, -ONE / 2), coordinates);
        assertEquals(new NormalizedCoordinates(ONE, 0, -ONE / 2).hashCode(), coordinates.hashCode());
        assertNotEquals(new NormalizedCoordinates(ONE, 0), coordinates);
        assertNotEquals(new NormalizedCoordinates(ONE, 0, 0), coordinates);
        assertThrows(IndexOutOfBoundsException.class, () -> coordinates.value(3));
        for (int invalid : new int[] { ONE + 1, -ONE - 1, 0x10000, Integer.MIN_VALUE }) {
            assertThrows(IllegalArgumentException.class, () -> new NormalizedCoordinates(0, invalid));
        }
    }

    /** Both sides of the default have their own scale, and everything beyond their ends is limited. */
    @ParameterizedTest
    @CsvSource({
            "100, 400, 900,  400, 0", "100, 400, 900,  100, -16384", "100, 400, 900,  900, 16384",
            "100, 400, 900,  250, -8192", "100, 400, 900,  650, 8192",
            "100, 400, 900,  99, -16384", "100, 400, 900,  -1e9, -16384",
            "100, 400, 900,  901, 16384", "100, 400, 900,  1e9, 16384",
            // Only one side
            "0, 0, 10,  -5, 0", "0, 0, 10,  0, 0", "0, 0, 10,  2.5, 4096", "0, 0, 10,  11, 16384",
            "0, 10, 10,  -5, -16384", "0, 10, 10,  7.5, -4096", "0, 10, 10,  10, 0", "0, 10, 10,  11, 0",
            // No extent
            "5, 5, 5,  4, 0", "5, 5, 5,  5, 0", "5, 5, 5,  6, 0",
            // The greatest possible range and the smallest one
            "-32768, -32768, 32767.99998474121,  0, 8192",
            "-32768, 32767.99998474121, 32767.99998474121,  0, -8192",
            "0, 0, 0.0000152587890625,  0.0000152587890625, 16384", "0, 0, 0.0000152587890625,  0.000007, 0",
    })
    void normalizesValues(double min, double defaultValue, double max, double value, int expected)
            throws FontFormatException {
        FontVariations variations = variations(List.of(new Axis("AXIS", min, defaultValue, max, 0, 256)), null);
        assertEquals(new NormalizedCoordinates(expected),
                variations.normalize(VariationSettings.DEFAULT.with("AXIS", value)));
    }

    /**
     * Each step rounds to 16.16, and only the last one to 2.14. For 6/16384 and an additional fraction of 0.4, the
     * number is 25.6/65536, so that rounding directly would yield 6 instead of 7.
     */
    @Test
    void roundsInTheRequiredSteps() throws FontFormatException {
        FontVariations variations = variations(List.of(new Axis("AXIS", -10, 0, 10, 0, 256)), null);
        // The input and its value in units of 1/65536 have a ratio of 1/10.
        int[][] expected = { { 254, 6 }, { 255, 7 }, { 256, 7 }, { 264, 7 }, { 15, 1 }, { 14, 0 }, { 5, 0 },
                { -14, 0 }, { -24, 0 }, { -25, -1 }, { -30, -1 }, { -64, -1 }, { -65, -2 } };
        for (int[] pair : expected) {
            assertEquals(new NormalizedCoordinates(pair[1]),
                    variations.normalize(VariationSettings.DEFAULT.with("AXIS", pair[0] / 65536.0)),
                    () -> "input " + pair[0]);
        }
    }

    @Test
    void appliesTheMapAfterTheDefaultNormalization() throws FontFormatException {
        FontVariations variations = variations(
                List.of(WEIGHT, WIDTH), AvarTableTest.table(WEIGHT_MAP, new double[0]));
        variations.checkMapping();
        VariationSettings settings = VariationSettings.DEFAULT.with("wght", 650).with("wdth", 75);
        assertEquals(new NormalizedCoordinates(ONE / 4, -ONE / 2), variations.normalize(settings));
        assertEquals(new NormalizedCoordinates(ONE * 5 / 8, 0),
                variations.normalize(VariationSettings.DEFAULT.with("wght", 775)));
        assertEquals(new NormalizedCoordinates(ONE, -ONE),
                variations.normalize(VariationSettings.DEFAULT.with("wght", 5000).with("wdth", 0)));
    }

    @Test
    void axesWithoutAValueUseTheirDefault() throws FontFormatException {
        FontVariations variations = variations(List.of(WEIGHT, WIDTH), null);
        assertEquals(new NormalizedCoordinates(0, 0), variations.defaultCoordinates());
        assertEquals(variations.defaultCoordinates(), variations.normalize(VariationSettings.DEFAULT));
        // Tags are case-sensitive.
        assertEquals(variations.defaultCoordinates(),
                variations.normalize(VariationSettings.DEFAULT.with("slnt", 5).with("WGHT", 900)));
        assertEquals(new NormalizedCoordinates(ONE, 0),
                variations.normalize(VariationSettings.DEFAULT.with("slnt", 5).with("wght", 900)));
    }

    /** Some fonts use several axes with one tag to move along a curve. */
    @Test
    void valuesApplyToAllAxesWithTheTag() throws FontFormatException {
        FontVariations variations = variations(List.of(
                WEIGHT, WIDTH, new Axis("wght", 0, 0, 1400, 1, 256)), null, new Instance(300, 0, 900, 100, 700));
        assertEquals(new NormalizedCoordinates(ONE, 0, ONE * 9 / 14 + 1), // 10532.57 is rounded up.
                variations.normalize(VariationSettings.DEFAULT.with("wght", 900)));
        assertEquals(new NormalizedCoordinates(ONE, 0, ONE / 2), variations.normalizeInstance(0));
    }

    @Test
    void normalizesNamedInstances() throws FontFormatException {
        FontVariations variations = variations(
                List.of(WEIGHT, WIDTH), AvarTableTest.table(WEIGHT_MAP, new double[0]),
                new Instance(300, 0, 650, 75), new Instance(301, 0, 1000, 1000), new Instance(2, 0, 400, 100));
        assertEquals(new NormalizedCoordinates(ONE / 4, -ONE / 2), variations.normalizeInstance(0));
        assertEquals(new NormalizedCoordinates(ONE, 0), variations.normalizeInstance(1)); // out of range
        assertEquals(variations.defaultCoordinates(), variations.normalizeInstance(2));
        for (int index : new int[] { -1, 3 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> variations.normalizeInstance(index));
        }
    }

    @Test
    void normalizesAValueForEveryAxis() throws FontFormatException {
        FontVariations variations = variations(
                List.of(WEIGHT, WIDTH, new Axis("wght", 0, 0, 1400, 1, 256)), null);
        assertEquals(new NormalizedCoordinates(ONE / 2, -ONE, 0), variations.normalize(List.of(650.0, -10.0, 0.0)));
        assertEquals(new NormalizedCoordinates(0, 0, ONE / 2), variations.normalize(List.of(400.0, 100.0, 700.0)));
        for (List<Double> wrong : List.of(List.<Double>of(), List.of(400.0, 100.0), List.of(1.0, 1.0, Double.NaN),
                List.of(Double.NEGATIVE_INFINITY, 1.0, 1.0), List.of(1.0, Double.POSITIVE_INFINITY, 1.0))) {
            assertThrows(IllegalArgumentException.class, () -> variations.normalize(wrong));
        }
    }

    // Tables that cannot be used

    @Test
    void unusableMappingsOnlyAffectCoordinates() throws FontFormatException {
        byte[] valid = AvarTableTest.table(WEIGHT_MAP);
        byte[] version2 = ByteBuffer.allocate(valid.length + 8).put(valid).putShort(0, (short) 2).array();
        Map<String, byte[]> problems = Map.of(
                "unsupported version 2.0", version2, "unexpected end of data", new byte[1],
                "there are maps for 2 axes, but the font has 1", AvarTableTest.table(WEIGHT_MAP, WEIGHT_MAP));
        for (var problem : problems.entrySet()) {
            FontVariations variations = variations(List.of(WEIGHT), problem.getValue(),
                    new Instance(300, 0, 900), new Instance(2, 0, 400));
            assertEquals(1, variations.axes().size());
            assertEquals(2, variations.instances().size());
            String message = assertThrows(FontFormatException.class, variations::checkMapping).getMessage();
            assertTrue(message.startsWith("table 'avar'") && message.contains(problem.getKey()), message);
            // Not even the ends of the range are certain in version 2.
            VariationSettings settings = VariationSettings.DEFAULT.with("wght", 900);
            assertEquals(message, assertThrows(
                    FontFormatException.class, () -> variations.normalize(settings)).getMessage());
            assertEquals(message, assertThrows(
                    FontFormatException.class, () -> variations.normalizeInstance(0)).getMessage());

            // The default instance does not depend on the mapping.
            assertEquals(new NormalizedCoordinates(0), variations.normalize(VariationSettings.DEFAULT));
            assertEquals(new NormalizedCoordinates(0),
                    variations.normalize(VariationSettings.DEFAULT.with("wght", 400).with("wdth", 1)));
            assertEquals(new NormalizedCoordinates(0), variations.normalizeInstance(1));
        }
    }

    @Test
    void mappingsOutsideOfTheFileOnlyAffectCoordinates() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        tables.put("avar", AvarTableTest.table(WEIGHT_MAP));
        byte[] file = FontFaceTest.collection(tables); // The table is last.
        FontFace face = new FontFile(new FontReader(Arrays.copyOf(file, file.length - 1))).face(0);
        assertThrows(FontFormatException.class, () -> face.variations().orElseThrow().checkMapping());
        assertEquals(1, face.outline(1).pointCount());
    }

    @Test
    void fontsAreOnlyVariableWithAUsableAxisTable() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("avar", AvarTableTest.table(WEIGHT_MAP));
        assertEquals(Optional.empty(), FontFaceTest.face(tables).variations());
        Axis unordered = new Axis("wght", 2, 1, 3, 0, 256);
        for (byte[] fvar : List.of(new byte[0], new byte[16], FvarTableTest.table(false, List.of()),
                FvarTableTest.table(false, List.of(WEIGHT, unordered)))) {
            tables.put("fvar", fvar);
            FontFace face = FontFaceTest.face(tables);
            assertEquals(Optional.empty(), face.variations());
            assertEquals(1, face.outline(1).pointCount());
            assertEquals(1, face.glyphId('A'));
        }
    }

    // Faces

    /** Names, coordinates and everything else work in the same way with every kind of outlines. */
    @ParameterizedTest
    @ValueSource(strings = { "glyf", "CFF ", "CFF2" })
    void facesProvideVariations(String tag) throws FontFormatException {
        Map<String, byte[]> tables = tag.equals("glyf") ? FontFaceTest.trueType() : FontFaceTest.cff(tag);
        if (tag.equals("CFF2")) {
            tables = CffFaceTest.tables(1000, tag, 1, Cff2FaceTest.builder("0 0 rmoveto 9 hlineto 9 vlineto").build());
        }
        FontFace fixed = FontFaceTest.face(tables);
        assertEquals(Optional.empty(), fixed.variations());
        tables.put("fvar", FvarTableTest.table(true, List.of(WEIGHT, WIDTH), new Instance(2, 4, 650, 100)));
        tables.put("avar", AvarTableTest.table(WEIGHT_MAP, new double[0]));
        FontFace face = FontFaceTest.face(tables);
        FontVariations variations = face.variations().orElseThrow();
        assertEquals(List.of("wght", "wdth"), variations.axes().stream().map(VariationAxis::tag).toList());
        assertEquals(List.of(false, true), variations.axes().stream().map(VariationAxis::hidden).toList());
        assertEquals(new NormalizedCoordinates(ONE / 4, 0), variations.normalizeInstance(0));

        // Nothing else changes.
        assertEquals(fixed.lineMetrics(), face.lineMetrics());
        assertEquals(fixed.metrics(0), face.metrics(0));
        if (!tag.equals("CFF ")) {
            assertEquals(CffFaceTest.path(fixed.outline(0)), CffFaceTest.path(face.outline(0)));
        }
        if (!tag.equals("glyf")) {
            assertSame(variations, face.withOutlines(CffFaceTest::empty).variations().orElseThrow());
        }
    }

    @Test
    void resolvesNames() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        ByteBuffer.wrap(tables.get("name")).putShort(12, (short) 300); // the only name
        tables.put("fvar", FvarTableTest.table(true, List.of(new Axis("wght", 0, 0, 1, 0, 300)),
                new Instance(300, 300, 1), new Instance(301, 301, 1)));
        FontVariations variations = FontFaceTest.face(tables).variations().orElseThrow();
        assertEquals(Optional.of("Test"), variations.axes().getFirst().name());
        assertEquals(Optional.of("Test"), variations.instances().getFirst().name());
        assertEquals(Optional.of("Test"), variations.instances().getFirst().postScriptName());
        assertEquals(Optional.empty(), variations.instances().getLast().name());

        tables.put("name", new byte[1]);
        variations = FontFaceTest.face(tables).variations().orElseThrow();
        assertEquals(Optional.empty(), variations.axes().getFirst().name());
        assertEquals(300, variations.axes().getFirst().nameId());
    }

    private static FontVariations variations(List<Axis> axes, byte[] avar, Instance... instances)
            throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, axes, instances));
        if (avar != null) {
            tables.put("avar", avar);
        }
        return FontFaceTest.face(tables).variations().orElseThrow();
    }
}
