package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Cff2Builder.Font;
import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.FvarTableTest.Instance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CffFaceTest.path;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static org.junit.jupiter.api.Assertions.*;

/** Outlines of a {@link FontFace} for other settings than the default ones. */
class FontInstanceTest {

    private static final Axis WEIGHT = new Axis("wght", 100, 400, 900, 0, 256);
    private static final Axis WIDTH = new Axis("wdth", 50, 100, 100, 0, 257);

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);

    /** One region for each end of the weight, and one for the least width. */
    private static final byte[] STORE = Cff2Builder.store(2, new double[][] {
            { 0, 1, 1, 0, 0, 0 }, { -1, -1, 0, 0, 0, 0 }, { 0, 0, 0, -1, -1, 0 },
    }, new int[] { 0, 1, 2 });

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

    /** Advance widths and everything else that does not come from an instance stay as they are. */
    @Test
    void metricsAreThoseOfTheDefaultInstance() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        assertEquals(face.metrics(0), face.metrics(face.instance(BOLD).outline(0)));
        assertEquals(DEFAULT_PATH,
                path(TextLine.layOut(new ScaledFont(face, 10), "?").glyphs().getFirst().outline()));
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

    @Test
    void variationsOfTrueTypeOutlinesAreNotSupported() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, List.of(WEIGHT)));
        FontFace fixed = FontFaceTest.face(tables);
        assertEquals(path(fixed.outline(2)), path(fixed.instance(BOLD).outline(2))); // They do not vary.

        tables.put("gvar", new byte[1]);
        FontFace face = FontFaceTest.face(tables);
        assertError("variations of TrueType outlines ('gvar') are not supported", face, BOLD);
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
        assertTrue(FontFaceTest.face(trueType).hasVaryingOutlines()); // although they are not supported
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
