package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Cff2Builder.Font;
import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.FvarTableTest.Instance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import static com.zergatul.font.ttf.CffFaceTest.path;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static org.junit.jupiter.api.Assertions.*;

/** Outlines and metrics of a {@link FontFace} for other settings than the default ones. */
class FontInstanceTest {

    private static final Axis WEIGHT = new Axis("wght", 100, 400, 900, 0, 256);
    private static final Axis WIDTH = new Axis("wdth", 50, 100, 100, 0, 257);

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);

    /** One region for each end of the weight, and one for the least width. */
    private static final double[][] REGIONS = {
            { 0, 1, 1, 0, 0, 0 }, { -1, -1, 0, 0, 0, 0 }, { 0, 0, 0, -1, -1, 0 },
    };
    private static final byte[] STORE = Cff2Builder.store(2, REGIONS, new int[] { 0, 1, 2 });

    /** A box with a width of 100. It is 200 at the greatest weight, 60 at the least one, and 50 less if narrow. */
    private static final String BOX = "0 0 rmoveto 100 100 -40 -50 1 blend hlineto 200 vlineto "
            + "-100 -100 40 50 1 blend hlineto";
    private static final String MALFORMED = "5 1 blend hmoveto";
    private static final String DEFAULT_PATH = box(100);

    // Selection

    @Test
    void settingsSelectOutlines() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        assertEquals(box(200), select(face, BOLD));
        assertEquals(box(150), select(face, VariationSettings.DEFAULT.with("wght", 650)));
        assertEquals(box(80), select(face, VariationSettings.DEFAULT.with("wght", 250)));
        assertEquals(box(50), select(face, VariationSettings.DEFAULT.with("wdth", 50)));
        assertEquals(box(175), select(face, BOLD.with("wdth", 75)));
        // Values are limited to the range, and unknown axes have no effect.
        assertEquals(box(60), select(face, VariationSettings.DEFAULT.with("wght", -5000)));
        assertEquals(box(200), select(face, BOLD.with("wdth", 200).with("slnt", 10)));
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT,
                VariationSettings.DEFAULT.with("wght", 400), VariationSettings.DEFAULT.with("slnt", 10))) {
            assertEquals(DEFAULT_PATH, select(face, settings));
            assertTrue(face.instance(settings).coordinates().isDefault());
        }
        assertEquals(DEFAULT_PATH, path(face.outline(0)));
    }

    @Test
    void coordinatesSelectOutlines() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT, WIDTH),
                new Instance(300, 0, 650, 75), new Instance(301, 0, 400, 100)));
        FontFace face = FontFaceTest.face(tables);
        FontVariations variations = face.variations().orElseThrow();
        FontInstance instance = face.instance(variations.normalizeInstance(0));
        assertSame(face, instance.face());
        assertEquals(coordinates(0.5, -0.5), instance.coordinates());
        assertEquals(box(125), path(instance.outline(0)));
        assertEquals(DEFAULT_PATH, path(face.instance(variations.normalizeInstance(1)).outline(0)));
        for (NormalizedCoordinates wrong : List.of(coordinates(), coordinates(0), coordinates(0, 0, 1))) {
            assertThrows(IllegalArgumentException.class, () -> face.instance(wrong));
        }
    }

    @Test
    void mappingsApply() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("avar", AvarTableTest.table(new double[] { -1, -1, 0, 0, 0.5, 0.25, 1, 1 }, new double[0]));
        FontFace face = FontFaceTest.face(tables);
        assertEquals(box(125), select(face, VariationSettings.DEFAULT.with("wght", 650)));
        assertEquals(box(200), select(face, BOLD));
    }

    @Test
    void instancesAreIndependent() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        FontInstance bold = face.instance(BOLD);
        FontInstance light = face.instance(VariationSettings.DEFAULT.with("wght", 100));
        for (int i = 0; i < 2; i++) {
            assertEquals(box(200), path(bold.outline(0)));
            assertEquals(box(60), path(light.outline(0)));
            assertEquals(DEFAULT_PATH, path(face.outline(0)));
        }
    }

    // Outlines

    @Test
    void outlinesAreInFontUnits() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.putAll(CffFaceTest.tables(2000, "CFF2", 2, Cff2FaceTest.builder(BOX, "").store(STORE).build()));
        FontInstance instance = FontFaceTest.face(tables).instance(BOLD);
        CffGlyphOutline outline = assertInstanceOf(CffGlyphOutline.class, instance.outline(0));
        assertEquals("M 0 0 L 400 0 L 400 400 L 0 400 Z", path(outline));
        assertEquals(box(200), path(outline.charString()));
        assertEquals(new OutlineBounds(0, 0, 400, 400), outline.bounds().orElseThrow());
        assertEquals(0, instance.outline(1).contourCount());
        assertEquals(1, instance.outline(1).metricsGlyphId());
        for (int glyphId : new int[] { -1, 2 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> instance.outline(glyphId));
        }
    }

    @Test
    void outlinesCanBeRendered() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        ScaledFont font = new ScaledFont(face, 10); // 100 units per pixel
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(4);
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) {
            CoverageMask mask = rasterizer.rasterize(face.instance(settings).outline(0), font.scale(), 0, 0);
            assertEquals(settings == BOLD ? 2 : 1, mask.width());
            assertEquals(2, mask.height());
        }
    }

    // Metrics

    /**
     * Adjusts glyph 0, whose advance width is 500 by default. The maximum weight adds 100 to it and 30 to its left side
     * bearing, the least weight subtracts 41 and 5, and the least width 51. The right side bearing changes by 7 at the
     * greatest weight.
     */
    private static byte[] hvar() {
        byte[] lists = VariationBuilder.store(2, REGIONS,
                VariationBuilder.list(0, new int[] { 0, 1, 2 }, new int[] { 100, -41, -51 }),
                VariationBuilder.list(0, new int[] { 0, 1 }, new int[] { 30, -5 }, new int[] { 7, 0 }));
        return VariationBuilder.hvar(lists, VariationBuilder.map(0, 1, 4, new int[] { 0, 0 }),
                VariationBuilder.map(0, 1, 4, new int[] { 1, 0 }), VariationBuilder.map(0, 1, 4, new int[] { 1, 1 }));
    }

    @Test
    void metricsAreInterpolated() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables("HVAR", hvar()));
        assertEquals(Optional.empty(), face.advanceVariationProblem());
        assertMetrics(600, 30, 7, face, BOLD);
        assertMetrics(550, 15, 3.5, face, VariationSettings.DEFAULT.with("wght", 650));
        assertMetrics(459, -5, 0, face, VariationSettings.DEFAULT.with("wght", 100));
        assertMetrics(549, 30, 7, face, BOLD.with("wdth", 50));
        // A tie goes to the greater number, also below 0: 500 - 20.5, 0 - 2.5 and 500 - 25.5
        assertMetrics(480, -2, 0, face, VariationSettings.DEFAULT.with("wght", 250));
        assertMetrics(475, 0, 0, face, VariationSettings.DEFAULT.with("wdth", 75));
        // The default instance is not affected, and neither is the face.
        assertMetrics(500, 0, 0, face, VariationSettings.DEFAULT);
        assertEquals(Optional.of(new GlyphMetrics(500, 0)), face.metrics(0));
        assertEquals(Optional.of(new GlyphMetrics(500, 0)), face.metrics(face.instance(BOLD).outline(0)));
        for (int glyphId : new int[] { -1, 1 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> face.instance(BOLD).metrics(glyphId));
        }
    }

    /** The metrics of a face have to stay the same, even if there are deltas that always apply. */
    @Test
    void defaultMetricsAreThoseInTheFont() throws FontFormatException {
        byte[] store = VariationBuilder.store(2, new double[][] { new double[6] },
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 9 }));
        FontFace face = FontFaceTest.face(tables("HVAR", VariationBuilder.hvar(store)));
        assertEquals(500, metrics(face, VariationSettings.DEFAULT).advanceWidth());
        assertEquals(509, metrics(face, BOLD).advanceWidth());
    }

    @Test
    void metricsStayInTheirRange() throws FontFormatException {
        int[][] deltas = {
                { -501, -32769 }, { 65035, 32767 }, { 65036, 32768 }, { Integer.MAX_VALUE, Integer.MIN_VALUE } };
        int[][] expected = { { 0, -32768 }, { 65535, 32767 }, { 65535, 32767 }, { 65535, -32768 } };
        for (int i = 0; i < deltas.length; i++) {
            byte[] store = VariationBuilder.store(2, REGIONS, VariationBuilder.list(VariationBuilder.LONG_WORDS | 1,
                    new int[] { 0 }, new int[] { deltas[i][0] }, new int[] { deltas[i][1] }));
            FontFace face = FontFaceTest.face(tables("HVAR", VariationBuilder.hvar(
                    store, null, VariationBuilder.map(0, 1, 1, new int[] { 0, 1 }))));
            assertEquals(new GlyphMetrics(expected[i][0], expected[i][1]), metrics(face, BOLD).values());
        }
    }

    @Test
    void bearingsAreOptional() throws FontFormatException {
        byte[] store = VariationBuilder.store(2, REGIONS, VariationBuilder.list(0, new int[] { 0 }, new int[] { 100 }));
        FontFace face = FontFaceTest.face(tables("HVAR", VariationBuilder.hvar(store)));
        assertEquals(Optional.empty(), face.advanceVariationProblem());
        assertEquals(new InstanceMetrics(new GlyphMetrics(600, 0), Optional.empty(),
                Optional.of("the font has no variations of left side bearings"), OptionalDouble.empty()),
                metrics(face, BOLD));
        assertEquals(InstanceMetrics.ofDefault(new GlyphMetrics(500, 0)), metrics(face, VariationSettings.DEFAULT));
    }

    /** Neither the outlines nor the default instance need them. */
    @Test
    void unusableAdjustmentsLeaveTheDefaultMetrics() throws FontFormatException {
        byte[] wrongAxes = VariationBuilder.hvar(VariationBuilder.store(1, new double[][] { { 0, 1, 1 } }));
        byte[] brokenMap = VariationBuilder.hvar(VariationBuilder.store(2, REGIONS), new byte[] { 0, 0, 0, 0 });
        Map<String, byte[]> problems = new LinkedHashMap<>();
        problems.put("the font has no 'HVAR' table", null);
        problems.put("table 'HVAR'", new byte[0]);
        problems.put("unsupported version 2.0", ByteBuffer.wrap(hvar()).putShort(0, (short) 2).array());
        problems.put("there are regions for 1 axes, but the font has 2", wrongAxes);
        problems.put("map of advance widths", brokenMap);
        for (var problem : problems.entrySet()) {
            Map<String, byte[]> tables = tables();
            if (problem.getValue() != null) {
                tables.put("HVAR", problem.getValue());
            }
            FontFace face = FontFaceTest.face(tables);
            assertTrue(face.advanceVariationProblem().orElseThrow().contains(problem.getKey()));
            assertEquals(box(200), select(face, BOLD));
            InstanceMetrics metrics = metrics(face, BOLD);
            assertEquals(new GlyphMetrics(500, 0), metrics.values());
            assertEquals(face.advanceVariationProblem(), metrics.advanceProblem());
            assertTrue(metrics.leftSideBearingProblem().isPresent());
            assertEquals(OptionalDouble.empty(), metrics.rightSideBearingDelta());
            assertMetrics(500, 0, 0, face, VariationSettings.DEFAULT);
        }
    }

    @Test
    void malformedAdjustmentsOnlyAffectTheirGlyphs() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.putAll(CffFaceTest.tables(
                1000, "CFF2", 3, Cff2FaceTest.builder(BOX, MALFORMED, BOX).store(STORE).build()));
        tables.put("HVAR", VariationBuilder.hvar(VariationBuilder.store(2, REGIONS,
                        VariationBuilder.list(0, new int[] { 9 }, new int[] { 1 }),
                        VariationBuilder.list(0, new int[] { 0 }, new int[] { 10 })),
                VariationBuilder.map(0, 1, 4, new int[] { 0, 0 }, new int[] { 1, 0 }, new int[] { 1, 0 }),
                VariationBuilder.map(0, 1, 4, new int[] { 1, 0 }, new int[] { 0, 0 }, new int[] { 1, 0 })));
        FontFace face = FontFaceTest.face(tables);
        assertEquals(Optional.empty(), face.advanceVariationProblem());
        FontInstance bold = face.instance(BOLD);
        InstanceMetrics first = bold.metrics(0).orElseThrow();
        assertEquals(new GlyphMetrics(500, 10), first.values()); // The bearing is not affected.
        assertTrue(first.advanceProblem().orElseThrow().contains("region 9 does not exist"));
        assertEquals(Optional.empty(), first.leftSideBearingProblem());
        InstanceMetrics second = bold.metrics(1).orElseThrow(); // CFF outlines are not read.
        assertEquals(new GlyphMetrics(610, -10), second.values());
        assertTrue(second.leftSideBearingProblem().orElseThrow().contains("region 9 does not exist"));
        assertEquals(new GlyphMetrics(710, 30), bold.metrics(2).orElseThrow().values());
        assertEquals(bold.metrics(2), bold.metrics(bold.outline(2)));
    }

    @Test
    void adjustmentsNeedMetricsAndAxes() throws FontFormatException {
        Map<String, byte[]> tables = tables("HVAR", hvar());
        tables.remove("hmtx");
        FontFace face = FontFaceTest.face(tables);
        assertEquals(Optional.of("the font has no usable horizontal metrics"), face.advanceVariationProblem());
        assertEquals(Optional.empty(), face.instance(BOLD).metrics(0));
        assertEquals(Optional.empty(), face.instance(BOLD).metrics(face.instance(BOLD).outline(0)));

        tables = tables("HVAR", hvar());
        tables.remove("fvar");
        face = FontFaceTest.face(tables);
        assertEquals(Optional.empty(), face.advanceVariationProblem());
        assertMetrics(500, 0, 0, face, BOLD);
    }

    /** The adjustment is that of the component, too. Its outline does not vary, but the metrics can. */
    @Test
    void componentsProvideAdjustedMetrics() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        tables.put("HVAR", VariationBuilder.hvar(VariationBuilder.store(1, new double[][] { { 0, 1, 1 } },
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 1 }, new int[] { 2 }, new int[] { 3 },
                        new int[] { 4 }))));
        FontInstance bold = FontFaceTest.face(tables).instance(BOLD);
        assertEquals(602, bold.metrics(1).orElseThrow().advanceWidth());
        assertEquals(703, bold.metrics(2).orElseThrow().advanceWidth());
        assertEquals(602, bold.metrics(3).orElseThrow().advanceWidth());
        assertEquals(bold.metrics(3), bold.metrics(bold.outline(3)));
        assertThrows(FontFormatException.class, () -> bold.metrics(4));
    }

    @Test
    void linesUseTheDefaultInstance() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables("HVAR", hvar()));
        face.instance(BOLD);
        TextLine.LineGlyph glyph = TextLine.layOut(new ScaledFont(face, 10), "?").glyphs().getFirst();
        assertEquals(DEFAULT_PATH, path(glyph.outline()));
        assertEquals(500, glyph.advanceWidth());
    }

    private static InstanceMetrics metrics(FontFace face, VariationSettings settings) throws FontFormatException {
        return face.instance(settings).metrics(0).orElseThrow();
    }

    private static void assertMetrics(int advanceWidth, int bearing, double rightSideBearingDelta, FontFace face,
                                      VariationSettings settings) throws FontFormatException {
        InstanceMetrics expected = new InstanceMetrics(new GlyphMetrics(advanceWidth, bearing), Optional.empty(),
                Optional.empty(), OptionalDouble.of(rightSideBearingDelta));
        FontInstance instance = face.instance(settings);
        assertEquals(expected, instance.metrics(0).orElseThrow());
        assertEquals(expected, instance.metrics(instance.outline(0)).orElseThrow());
    }

    // Errors

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.putAll(CffFaceTest.tables(1000, "CFF2", 4,
                Cff2FaceTest.builder(BOX, MALFORMED, BOX, "32000 1000 0 0 1 blend hmoveto").store(STORE)
                        .fonts(new byte[] { 0, 0, 0, 1, 0 }, new Font(),
                                new Font().dict(CffBuilder.PRIVATE, 10, 1_000_000)).build()));
        FontFace face = FontFaceTest.face(tables);
        FontInstance instance = face.instance(BOLD);
        for (int i = 0; i < 2; i++) {
            for (int glyphId = 1; glyphId < 4; glyphId++) {
                int id = glyphId;
                String message = assertThrows(FontFormatException.class, () -> instance.outline(id)).getMessage();
                assertTrue(message.startsWith("glyph " + id + ": "), message);
            }
            assertEquals(box(200), path(instance.outline(0)));
            assertEquals("M 32000 0 Z", path(face.outline(3))); // only too large in the other instance
        }
    }

    @Test
    void outlinesHaveToBeAvailable() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("CFF2", new byte[4]);
        FontFace face = FontFaceTest.face(tables);
        String expected = assertThrows(FontFormatException.class, face::checkOutlines).getMessage();
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) {
            assertError(expected, face, settings);
        }
    }

    // Axes

    @Test
    void axesHaveToMatchTheRegions() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        FontFace face = FontFaceTest.face(tables);
        assertEquals(DEFAULT_PATH, select(face, VariationSettings.DEFAULT));
        assertEquals(DEFAULT_PATH, select(face, VariationSettings.DEFAULT.with("wdth", 50))); // no such axis
        assertError("item variation store: there are regions for 2 axes, but the font has 1", face, BOLD);
        assertEquals(DEFAULT_PATH, path(face.outline(0)));
    }

    /** The specification requires that these fonts are not treated as variable, whatever other tables they have. */
    @Test
    void fontsWithoutAxesIgnoreSettings() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("fvar", FvarTableTest.table(false, List.of()));
        assertEquals(DEFAULT_PATH, select(FontFaceTest.face(tables), BOLD));
        tables.remove("fvar");
        FontFace face = FontFaceTest.face(tables);
        assertEquals(DEFAULT_PATH, select(face, BOLD));
        assertEquals(DEFAULT_PATH, path(face.instance(coordinates()).outline(0)));
        assertThrows(IllegalArgumentException.class, () -> face.instance(coordinates(1, 0)));
    }

    /** Using the default instance instead would hide that the settings have no effect. */
    @Test
    void malformedAxesOnlyAllowTheDefaultInstance() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        // Both headers have zero at offset 8, but neither declares a valid zero-axis font.
        byte[] truncated = ByteBuffer.allocate(10).putInt(0x00010000).array();
        byte[] unsupported = ByteBuffer.allocate(16).putInt(0x00020000).array();
        for (byte[] fvar : List.of(new byte[0], new byte[9], truncated, unsupported,
                FvarTableTest.table(false, List.of(WEIGHT, new Axis("wdth", 2, 1, 3, 0, 257))))) {
            tables.put("fvar", fvar);
            FontFace face = FontFaceTest.face(tables);
            assertEquals(Optional.empty(), face.variations());
            assertEquals(DEFAULT_PATH, select(face, VariationSettings.DEFAULT));
            assertEquals(DEFAULT_PATH, path(face.outline(0)));
            assertThrows(FontFormatException.class, () -> face.instance(BOLD));
        }
    }

    @Test
    void unsupportedMappingsOnlyAllowTheDefaultInstance() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        byte[] avar = AvarTableTest.table(new double[0], new double[0]);
        tables.put("avar", ByteBuffer.wrap(avar).putShort(0, (short) 2).array());
        FontFace face = FontFaceTest.face(tables);
        assertEquals(DEFAULT_PATH, select(face, VariationSettings.DEFAULT));
        assertEquals(DEFAULT_PATH, select(face, VariationSettings.DEFAULT.with("wght", 400).with("slnt", 1)));
        assertError("unsupported version 2.0", face, BOLD);
    }

    // Other outlines

    /** See {@link GvarFaceTest} for usable variations. */
    @Test
    void trueTypeOutlinesOnlyVaryWithATable() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        FontFace fixed = FontFaceTest.face(tables);
        assertEquals(path(fixed.outline(2)), path(fixed.instance(BOLD).outline(2))); // They do not vary.

        tables.put("gvar", new byte[1]);
        FontFace face = FontFaceTest.face(tables);
        assertError("table 'gvar'", face, BOLD);
        FontInstance instance = face.instance(VariationSettings.DEFAULT);
        assertInstanceOf(GlyphOutline.class, instance.outline(2));
        assertEquals(path(fixed.outline(2)), path(instance.outline(2)));
        assertThrows(FontFormatException.class, () -> instance.outline(4));
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void outlinesWithoutRegionsNeverVary(String tag) throws FontFormatException {
        String program = "10 hmoveto 20 hlineto 30 vlineto";
        byte[] table = tag.equals("CFF2") ? Cff2FaceTest.builder(program).build()
                : new CffBuilder(CharStrings.encode(program + " endchar")).build();
        Map<String, byte[]> tables = CffFaceTest.tables(1000, tag, 1, table);
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        FontInstance instance = FontFaceTest.face(tables).instance(BOLD);
        assertEquals(coordinates(1), instance.coordinates());
        assertEquals("M 10 0 L 30 0 L 30 30 Z", path(instance.outline(0)));
    }

    @Test
    void tellsWhetherOutlinesVary() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        assertTrue(FontFaceTest.face(tables).hasVaryingOutlines());
        assertFalse(FontFaceTest.face(tables).withOutlines(CffFaceTest::empty).hasVaryingOutlines());
        for (Cff2Builder table : List.of(Cff2FaceTest.builder("0 hmoveto"),
                Cff2FaceTest.builder("0 hmoveto").store(Cff2Builder.store(2, new double[0][], new int[0])))) {
            tables.put("CFF2", table.build());
            assertFalse(FontFaceTest.face(tables).hasVaryingOutlines());
        }
        tables.put("CFF2", new byte[4]);
        assertFalse(FontFaceTest.face(tables).hasVaryingOutlines());
        assertFalse(FontFaceTest.face(FontFaceTest.cff("CFF ")).hasVaryingOutlines());

        Map<String, byte[]> trueType = FontFaceTest.trueType();
        assertFalse(FontFaceTest.face(trueType).hasVaryingOutlines());
        trueType.put("gvar", new byte[1]);
        assertTrue(FontFaceTest.face(trueType).hasVaryingOutlines()); // although the table is malformed
    }

    @Test
    void providersOnlyHaveTheDefaultInstance() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables()).withOutlines(CffFaceTest::empty);
        assertEquals(0, face.instance(VariationSettings.DEFAULT).outline(0).contourCount());
        assertError("the application only provides outlines of the default instance", face, BOLD);
    }

    // Helpers

    private static Map<String, byte[]> tables() {
        Map<String, byte[]> tables = CffFaceTest.tables(
                1000, "CFF2", 1, Cff2FaceTest.builder(BOX).store(STORE).build());
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT, WIDTH)));
        return tables;
    }

    private static Map<String, byte[]> tables(String tag, byte[] table) {
        Map<String, byte[]> tables = tables();
        tables.put(tag, table);
        return tables;
    }

    private static String box(int width) {
        return "M 0 0 L %1$d 0 L %1$d 200 L 0 200 Z".formatted(width);
    }

    private static String select(FontFace face, VariationSettings settings) throws FontFormatException {
        return path(face.instance(settings).outline(0));
    }

    private static void assertError(String message, FontFace face, VariationSettings settings) {
        String actual = assertThrows(FontFormatException.class, () -> face.instance(settings)).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
