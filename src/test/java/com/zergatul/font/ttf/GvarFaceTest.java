package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposVariationsTest.attachment;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GvarOutlineTest.OWN;
import static com.zergatul.font.ttf.GvarOutlineTest.assertError;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.OutlineResolverTest.composite;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Instances of a {@link FontFace} whose TrueType outlines vary, on their own and in lines. In contrast to real fonts,
 * nearly every glyph moves its origin.
 *
 * <p>All fonts have 1000 units per em. These are the glyphs with their characters, horizontal extents and advances at
 * the default weight, how far their origin moves at the greatest one, and their extents from there with the advance.
 *
 * <pre>
 * 1  a      a box        10 to 110, 600    20     -10 to 190, 700
 * 2  space  empty        300               5      340
 * 3  b      1 as a component, with own metrics
 *                        60 to 160, 700    -30    97 to 297, 740
 * 4  c      1 as a component that provides the metrics
 *                        40 to 140, 600    20     20 to 220, 700
 * 5  acute  a small box  0 to 20, 200      8      -8 to 12, 200
 * 7  d      1 and 2 as components, the second of which provides the metrics
 *                        10 to 110, 300    5      5 to 205, 340
 * </pre>
 */
class GvarFaceTest {

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final VariationSettings MEDIUM = VariationSettings.DEFAULT.with("wght", 650);

    private static final int[] GLYPHS = { 0, 1, 2, 3, 4, 5, 6, 7 };
    private static final int SIZE = 100; // Ten units are one pixel.
    private static final String ACUTE = "\u0301";

    /** Points or components, followed by the origin and the end of the advance width. */
    private static final int[][] DELTAS = {
            {}, { 0, 100, 100, 0, 20, 120 }, { 5, 45 }, { 7, -30, 10 }, { 0, 100, 127 }, { 0, 0, 0, 0, 8, 8 }, {},
            { 0, 0, 100, 127 },
    };

    // Outlines and metrics

    @Test
    void outlinesAreRelativeToTheMovedOrigin() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD, VariationSettings.DEFAULT)) {
            FontInstance instance = face.instance(settings);
            boolean isBold = settings == BOLD;
            assertGlyph(isBold ? -10 : 10, isBold ? 190 : 110, isBold ? 700 : 600, isBold ? -10 : 10, instance, 1);
            assertGlyph(isBold ? 97 : 60, isBold ? 297 : 160, isBold ? 740 : 700, isBold ? 97 : 60, instance, 3);
            // The bearing is that of the component, regardless of its offset.
            assertGlyph(isBold ? 20 : 40, isBold ? 220 : 140, isBold ? 700 : 600, isBold ? -10 : 10, instance, 4);
            assertGlyph(isBold ? -8 : 0, isBold ? 12 : 20, 200, isBold ? -8 : 0, instance, 5);
            assertGlyph(isBold ? 5 : 10, isBold ? 205 : 110, isBold ? 340 : 300, isBold ? -5 : 0, instance, 7);
            assertEquals(0, instance.outline(2).contourCount());
            assertEquals(new GlyphMetrics(isBold ? 340 : 300, isBold ? -5 : 0),
                    instance.metrics(2).orElseThrow().values());
        }
        assertGlyph(0, 150, 650, 0, face.instance(MEDIUM), 1);
        assertGlyph(78.5, 228.5, 720, 79, face.instance(MEDIUM), 3); // 63.5 + 15
        // The other half of the axis does not vary.
        assertGlyph(10, 110, 600, 10, face.instance(VariationSettings.DEFAULT.with("wght", 100)), 1);
    }

    /** Only the horizontal position changes. */
    @Test
    void movingTheOriginKeepsEverythingElse() throws FontFormatException {
        FontInstance bold = FontFaceTest.face(tables()).instance(BOLD);
        GlyphOutline outline = (GlyphOutline) bold.outline(4);
        assertEquals("20.0,0.0 220.0,0.0 220.0,200.0 20.0,200.0", points(outline));
        assertEquals(1, outline.contourCount());
        assertEquals(3, outline.contourEnd(0));
        assertEquals(1, outline.metricsGlyphId());
        assertEquals(1, outline.componentCount());
    }

    /** Advances and bearings already count from the origin, whichever table they come from. */
    @Test
    void storedMetricsDoNotAffectTheOrigin() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        byte[] store = store(0, 70, 41, 42, 43, 44, 45, 46);
        tables.put("HVAR", VariationBuilder.hvar(store));
        FontInstance bold = FontFaceTest.face(tables).instance(BOLD);
        assertGlyph(-10, 190, 670, -10, bold, 1);
        assertGlyph(97, 297, 742, 97, bold, 3);
        assertGlyph(20, 220, 670, -10, bold, 4); // from the component
        assertGlyph(5, 205, 341, -5, bold, 7);

        byte[] bearings = VariationBuilder.map(0, 1, 4, Arrays.stream(GLYPHS)
                .mapToObj(glyphId -> new int[] { 0, glyphId }).toArray(int[][]::new));
        tables.put("HVAR", VariationBuilder.hvar(store, null, bearings));
        bold = FontFaceTest.face(tables).instance(BOLD);
        assertGlyph(-10, 190, 670, 80, bold, 1); // contradicts the outline
        assertGlyph(5, 205, 341, 41, bold, 7);
    }

    /** Nothing has to be read again for them, so they have to be the same in every case. */
    @Test
    void outlinesHaveTheirMetrics() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        FontFace face = FontFaceTest.face(tables);
        NormalizedCoordinates position = coordinates(1);
        GvarTable gvar = GvarTable.read(new FontReader(tables.get("gvar")), 1, GLYPHS.length);
        GlyfTable glyf = new GlyfTable(new FontReader(tables.get("glyf")),
                LocaTable.read(new FontReader(tables.get("loca")),
                        HeadTable.read(new FontReader(tables.get("head"))),
                        MaxpTable.read(new FontReader(tables.get("maxp"))), tables.get("glyf").length));
        GvarMetrics metrics = gvar.metrics(glyf, position);
        for (int glyphId : GLYPHS) {
            GlyphOutline outline = metrics.outline(glyphId);
            boolean hasPoints = outline.pointCount() > 0;
            assertEquals(hasPoints, outline.metricDeltas(metrics).isPresent());
            GvarMetrics.GlyphSource expected = metrics.glyph(outline.metricsGlyphId());
            assertEquals(expected.advanceWidthDelta(), metrics.glyph(outline).advanceWidthDelta());
            assertEquals(expected.leftSideBearingDelta(), metrics.glyph(outline).leftSideBearingDelta());
            // Those of another instance are not used, even at the same position.
            assertEquals(Optional.empty(), outline.metricDeltas(gvar.metrics(glyf, position)));
            assertEquals(Optional.empty(), gvar.outline(glyf, glyphId, position).metricDeltas(metrics));
        }
        FontInstance bold = face.instance(BOLD);
        for (int glyphId : GLYPHS) {
            InstanceMetrics expected = bold.metrics(glyphId).orElseThrow();
            for (FontInstance other : List.of(bold, face.instance(MEDIUM), face.defaultInstance())) {
                assertEquals(expected, bold.metrics(other.outline(glyphId)).orElseThrow());
            }
            assertEquals(face.metrics(glyphId), face.metrics(bold.outline(glyphId)));
        }
    }

    /** The default outline does not follow the bearing, so other instances only follow the difference. */
    @Test
    void originsAwayFromZeroDoNotMoveTheOutline() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        ByteBuffer.wrap(tables.get("hmtx")).putShort(4 + 2, (short) 3); // The origin is at 7 by default.
        FontFace face = FontFaceTest.face(tables);
        assertGlyph(10, 110, 600, 3, face.defaultInstance(), 1);
        assertGlyph(-10, 190, 700, -17, face.instance(BOLD), 1);
    }

    @Test
    void regionsWithoutAPeakDoNotAffectTheDefaultInstance() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        byte[][] glyphs = new byte[GLYPHS.length][0];
        glyphs[1] = GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 0 }, deltas(DELTAS[1])));
        tables.put("gvar", GvarBuilder.table(1, true, new double[0][], glyphs));
        FontFace face = FontFaceTest.face(tables);
        assertGlyph(10, 110, 600, 10, face.instance(VariationSettings.DEFAULT), 1);
        assertGlyph(-10, 190, 700, -10, face.instance(MEDIUM), 1);
    }

    // Availability

    @Test
    void missingMetricTablesAreReplaced() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        for (byte[] hvar : new byte[][] { null, new byte[3] }) {
            if (hvar != null) {
                tables.put("HVAR", hvar);
            }
            FontFace face = FontFaceTest.face(tables);
            assertTrue(face.hasVaryingOutlines() && face.hasVaryingMetrics());
            assertEquals(Optional.empty(), face.advanceVariationProblem());
            assertGlyph(-10, 190, 700, -10, face.instance(BOLD), 1);
        }
        tables.remove("hmtx");
        FontFace face = FontFaceTest.face(tables);
        assertFalse(face.hasVaryingMetrics());
        assertEquals(Optional.of("the font has no usable horizontal metrics"), face.advanceVariationProblem());
        assertEquals(Optional.empty(), face.instance(BOLD).metrics(1));
        assertEquals(Optional.empty(), face.instance(BOLD).metrics(face.instance(BOLD).outline(1)));
        assertEquals(-10, face.instance(BOLD).outline(1).bounds().orElseThrow().xMin());
    }

    /** The default instance never needs them. */
    @Test
    void brokenVariationsOnlyAffectOtherInstances() throws FontFormatException {
        Map<String, byte[]> valid = tables();
        byte[] otherAxes = GvarBuilder.table(2, true, new double[0][], new byte[GLYPHS.length][0]);
        byte[] version = ByteBuffer.wrap(valid.get("gvar").clone()).putShort(0, (short) 2).array();
        for (Map.Entry<String, byte[]> test : Map.of("table 'gvar'", new byte[1],
                "there are regions for 2 axes, but the font has 1", otherAxes,
                "unsupported version 2.0", version).entrySet()) {
            Map<String, byte[]> tables = tables();
            tables.put("gvar", test.getValue());
            FontFace face = FontFaceTest.face(tables);
            assertTrue(face.hasVaryingOutlines());
            assertFalse(face.hasVaryingMetrics());
            assertEquals(Optional.of("the font has no 'HVAR' table"), face.advanceVariationProblem());
            for (int i = 0; i < 2; i++) {
                assertError(test.getKey(), () -> face.instance(BOLD));
                assertError(test.getKey(), () -> face.instance(coordinates(0.5)));
                assertGlyph(10, 110, 600, 10, face.instance(VariationSettings.DEFAULT), 1);
                assertGlyph(10, 110, 600, 10, face.instance(coordinates(0)), 1);
                assertEquals(120, layOut(face.defaultInstance(), FontFallback.NONE, "aa").advanceWidth(), 1e-9);
            }
        }
        // Without axes, the font is not variable, and the table does not matter.
        valid.remove("fvar");
        assertGlyph(10, 110, 600, 10, FontFaceTest.face(valid).instance(BOLD), 1);
        valid.put("gvar", new byte[1]);
        assertGlyph(10, 110, 600, 10, FontFaceTest.face(valid).instance(BOLD), 1);
    }

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("gvar", gvar(3));
        FontFace face = FontFaceTest.face(tables);
        FontInstance bold = face.instance(BOLD);
        assertGlyph(-10, 190, 700, -10, bold, 1);
        assertError("variations of glyph 3", () -> bold.outline(3));
        assertError("variations of glyph 3", () -> layOut(bold, FontFallback.NONE, "ab"));
        assertEquals(new GlyphMetrics(700, 60), bold.metrics(3).orElseThrow().values()); // those of the default
        assertTrue(bold.metrics(3).orElseThrow().advanceProblem().isPresent());
        assertEquals(700, face.defaultInstance().metrics(3).orElseThrow().advanceWidth());
        assertEquals(1, layOut(face.defaultInstance(), FontFallback.NONE, "b").glyphs().size());
        for (int glyphId : new int[] { -1, GLYPHS.length }) {
            assertThrows(IndexOutOfBoundsException.class, () -> bold.outline(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> bold.metrics(glyphId));
        }
    }

    /** Its variations only have the metrics, so the contours of others are still correct. */
    @Test
    void malformedEmptyGlyphsKeepTheirOutlineAndMetrics() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("gvar", gvar(2));
        FontInstance bold = FontFaceTest.face(tables).instance(BOLD);
        assertEquals(0, bold.outline(2).contourCount());
        assertGlyph(10, 210, 300, 0, bold, 7); // The origin stays at 0.
        for (int glyphId : new int[] { 2, 7 }) {
            InstanceMetrics metrics = bold.metrics(bold.outline(glyphId)).orElseThrow();
            assertEquals(new GlyphMetrics(300, 0), metrics.values());
            assertTrue(metrics.advanceProblem().orElseThrow().contains("variations of glyph 2"));
            assertTrue(metrics.leftSideBearingProblem().orElseThrow().contains("variations of glyph 2"));
        }
        assertEquals(100, layOut(bold, FontFallback.NONE, "a ").advanceWidth(), 1e-9);
    }

    // Lines

    @Test
    void linesFollowTheInstance() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        for (boolean isBold : new boolean[] { false, true, false }) {
            FontInstance instance = face.instance(isBold ? BOLD : VariationSettings.DEFAULT);
            TextLine line = layOut(instance, FontFallback.NONE, "ab cd");
            int[] pens = isBold ? new int[] { 0, 660, 1400, 1740, 2440 } : new int[] { 0, 550, 1250, 1550, 2150 };
            assertArrayEquals(pens, line.glyphs().stream().mapToInt(glyph -> (int) glyph.x()).toArray());
            assertEquals(isBold ? -40 : -50, line.glyphs().getFirst().kerning());
            assertEquals(isBold ? 278 : 245, line.advanceWidth(), 1e-9);
            // The moved origin is a part of the outline and not of the position.
            assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.originX() == glyph.x()));

            PixelBounds ink = line.place(3, 50, UNRESTRICTED).inkBounds().orElseThrow();
            assertEquals(isBold ? 2 : 4, ink.left(), 1e-9);
            assertEquals(3 + (isBold ? 264.5 : 226), ink.right(), 1e-9);
        }
    }

    @Test
    void marksAreAttachedToTheMovedOrigins() throws FontFormatException {
        FontInstance bold = FontFaceTest.face(tables()).instance(BOLD);
        TextLine line = layOut(bold, FontFallback.NONE, "a" + ACUTE + "a");
        LineGlyph mark = line.glyphs().get(1);
        assertEquals(120, mark.originX()); // 130 - 10, where both anchors count from the origin
        assertTrue(mark.isZeroWidthMark());
        assertEquals(700, line.glyphs().getLast().x());
        PlacedTextLine placed = line.place(0, 50, UNRESTRICTED);
        List<Integer> lefts = new ArrayList<>();
        List<Double> areas = new ArrayList<>();
        placed.draw(new ReferenceSupersamplingRasterizer(10), (_, mask) -> {
            lefts.add(mask.left());
            areas.add(area(mask.mask()));
        });
        assertEquals(List.of(-1, 11, 69), lefts); // -10, 112 and 690 units
        assertEquals(400, areas.getFirst(), 1e-9);
        assertEquals(4, areas.get(1), 0.05);
    }

    @Test
    void everyFontHasItsOwnInstance() throws FontFormatException {
        FontFace primary = FontFaceTest.face(tables());
        Map<String, byte[]> tables = tables();
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'x', 1 }, { 'y', 3 }, { ACUTE.charAt(0), 5 } }));
        FontFace other = FontFaceTest.face(tables);
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) {
            for (VariationSettings otherSettings : List.of(VariationSettings.DEFAULT, BOLD)) {
                FontInstance instance = primary.instance(settings);
                FontInstance fallback = other.instance(otherSettings);
                TextLine line = layOut(instance, FontFallback.ofInstances(fallback)
                        .with(FallbackStrategy.COMBINING_SEQUENCE), "abxyx" + ACUTE + "a");
                assertEquals(List.of(instance, fallback, instance),
                        line.runs().stream().map(run -> run.font().instance()).toList());
                double pair = settings == BOLD ? 140 : 125;
                double rest = otherSettings == BOLD ? 210 : 185;
                assertEquals(pair, line.runs().get(1).x(), 1e-9);
                assertEquals(pair + rest, line.runs().get(2).x(), 1e-9);
                assertEquals(otherSettings == BOLD ? -10 : 10,
                        line.glyphs().get(2).outline().bounds().orElseThrow().xMin());
            }
        }
        // As for other fonts, a fallback without a selected instance uses the default one.
        assertEquals(130, layOut(primary.instance(BOLD), FontFallback.of(other), "ax").advanceWidth(), 1e-9);
    }

    // Colors

    /** Each layer has the origin of its own glyph, while the position comes from the glyph of the line. */
    @Test
    void colorLayersFollowTheInstance() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 1, 0, 2 } }, new int[][] { { 3, 0 }, { 5, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFFFF0000));
        FontFace face = FontFaceTest.face(tables);
        FontInstance bold = face.instance(BOLD);
        assertEquals(new OutlineBounds(0, 0, 160, 200), face.colorGlyph(1).bounds().orElseThrow());
        assertEquals(new OutlineBounds(-8, 0, 297, 200), bold.colorGlyph(1).bounds().orElseThrow());
        assertEquals(face.colorGlyph(1).layers(), bold.colorGlyph(1).layers());
        assertSame(face, bold.colorGlyph(1).face());
        assertEquals(new OutlineBounds(-10, 0, 190, 200), bold.textGlyph(1, null).bounds().orElseThrow());
        assertThrows(IndexOutOfBoundsException.class, () -> bold.colorGlyph(GLYPHS.length));
        assertThrows(IndexOutOfBoundsException.class, () -> bold.textGlyph(-1, null));

        PlacedTextLine placed = layOut(bold, FontFallback.NONE, "aca\uFE0E").place(0, 50, UNRESTRICTED);
        PixelBounds ink = placed.colorInkBounds().orElseThrow();
        assertEquals(-0.8, ink.left(), 1e-9);
        assertEquals(140 + 19, ink.right(), 1e-9);
        List<Integer> lefts = new ArrayList<>();
        placed.draw(new ReferenceSupersamplingRasterizer(10), new GlyphColors(0xFF000000),
                (_, layer) -> lefts.add(layer.placed().left()));
        assertEquals(List.of(9, -1, 72, 139), lefts);
    }

    /** Each outline is within the limit, but the layers can refer to the same one many times. */
    @Test
    void theWorkForAllLayersIsLimited() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(OWN, new double[] { 1 }, deltas(new int[4 + 2])));
        byte[][] glyphs = new byte[GLYPHS.length][0];
        glyphs[1] = GvarBuilder.glyph(null, tuples);
        Arrays.fill(tuples, new Tuple(OWN, new double[] { 1 }, deltas(new int[1 + 2])));
        glyphs[3] = GvarBuilder.glyph(null, tuples);
        tables.put("gvar", GvarBuilder.table(1, true, new double[0][], glyphs));
        int[][] layers = new int[ColorGlyph.MAX_LAYERS][];
        Arrays.fill(layers, new int[] { 3, 0 });
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 5, 0, layers.length } }, layers));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFFFF0000));
        FontFace face = FontFaceTest.face(tables);
        FontInstance bold = face.instance(BOLD);
        assertEquals(160, bold.outline(3).bounds().orElseThrow().xMax());
        assertTrue(face.colorGlyph(5).bounds().isPresent());
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> assertError(
                "color glyph: variations of all layers need more than", () -> bold.colorGlyph(5).bounds()));
    }

    // Helpers

    private static void assertGlyph(double xMin, double xMax, int advanceWidth, int leftSideBearing,
                                    FontInstance instance, int glyphId) throws FontFormatException {
        FaceOutline outline = instance.outline(glyphId);
        OutlineBounds bounds = outline.bounds().orElseThrow();
        assertEquals(xMin, bounds.xMin());
        assertEquals(xMax, bounds.xMax());
        InstanceMetrics metrics = instance.metrics(outline).orElseThrow();
        assertEquals(new GlyphMetrics(advanceWidth, leftSideBearing), metrics.values());
        assertEquals(metrics, instance.metrics(glyphId).orElseThrow());
        assertEquals(instance.coordinates().isDefault() ? OptionalDouble.of(0) : OptionalDouble.empty(),
                metrics.rightSideBearingDelta());
    }

    private static TextLine layOut(FontInstance instance, FontFallback fallback, String text)
            throws FontFormatException {
        return TextLine.layOut(new ScaledFont(instance, SIZE), fallback, text, Kerning.GPOS, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED, "latn", "dflt", _ -> {});
    }

    private static String points(GlyphOutline outline) {
        List<String> points = new ArrayList<>();
        for (int i = 0; i < outline.pointCount(); i++) {
            points.add(outline.x(i) + "," + outline.y(i));
        }
        return String.join(" ", points);
    }

    private static double area(CoverageMask mask) {
        double sum = 0;
        for (byte coverage : mask.coverage()) {
            sum += Byte.toUnsignedInt(coverage) / 255.0;
        }
        return sum;
    }

    /** Returns a store with a delta at the greatest weight for each glyph. */
    private static byte[] store(int... deltas) {
        return VariationBuilder.store(1, new double[][] { { 0, 1, 1 } }, VariationBuilder.list(0, new int[] { 0 },
                Arrays.stream(deltas).mapToObj(delta -> new int[] { delta }).toArray(int[][]::new)));
    }

    /** Packs the horizontal deltas of all points except for the last two, which do not matter here. */
    private static byte[] deltas(int[] xs) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(0); // all points
        data.write(0x40 | xs.length - 1); // 16 bits each
        for (int x : xs) {
            data.write(x >> 8);
            data.write(x);
        }
        data.write(0x81);
        data.write(0x80 | xs.length + 1);
        return data.toByteArray();
    }

    /** @param malformed glyph whose variations are cut off, or -1 */
    private static byte[] gvar(int malformed) {
        byte[][] glyphs = new byte[GLYPHS.length][0];
        for (int glyphId : GLYPHS) {
            if (glyphId == malformed) {
                glyphs[glyphId] = new byte[1];
            } else if (DELTAS[glyphId].length > 0) {
                glyphs[glyphId] = GvarBuilder.glyph(
                        null, new Tuple(OWN, new double[] { 1 }, deltas(DELTAS[glyphId])));
            }
        }
        return GvarBuilder.table(1, true, new double[0][], glyphs);
    }

    private static Map<String, byte[]> tables() {
        Data[] glyphs = {
                new Data(), box(10, 110, 200), new Data(),
                bounded(60, composite().int16(XY).int16(1).int8(50, 0)),
                bounded(40, composite().int16(XY | USE_MY_METRICS).int16(1).int8(30, 0)),
                box(0, 20, 20), new Data(),
                bounded(10, composite().int16(XY | MORE).int16(1).int8(0, 0)
                        .int16(XY | USE_MY_METRICS).int16(2).int8(0, 0)),
        };
        int[][] metrics = {
                { 500, 0 }, { 600, 10 }, { 300, 0 }, { 700, 60 }, { 1, 2 }, { 200, 0 }, { 0, 0 }, { 3, 4 } };
        Data glyf = new Data();
        ByteBuffer loca = ByteBuffer.allocate(4 * (glyphs.length + 1)).putInt(0);
        Data hmtx = new Data();
        for (int i = 0; i < glyphs.length; i++) {
            glyf.bytes(glyphs[i].toArray());
            loca.putInt(glyf.toArray().length);
            hmtx.int16(metrics[i][0]).int16(metrics[i][1]);
        }
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("head", HeadTableTest.validTable().putShort(18, (short) 1000).array());
        tables.put("maxp", MaxpTableTest.table(0x00010000, glyphs.length, 32));
        tables.put("hhea", HheaTableTest.validTable(glyphs.length).array());
        tables.put("hmtx", hmtx.toArray());
        tables.put("loca", loca.array());
        tables.put("glyf", glyf.toArray());
        tables.put("fvar", FvarTableTest.table(false, List.of(new Axis("wght", 100, 400, 900, 0, 256))));
        tables.put("gvar", gvar(-1));
        tables.put("cmap", TextLineTest.cmap(new int[][] {
                { ' ', 2 }, { 'a', 1 }, { 'b', 3 }, { 'c', 4 }, { 'd', 7 }, { ACUTE.charAt(0), 5 } }));
        // The kerning between 1 and 3 is -50 or -40. Glyph 5 is a mark, see GposVariationsTest.
        tables.put("GDEF", VariationBuilder.withStore(GposKerningTest.gdef(), GposVariationsTest.STORE));
        byte[] pairs = new Data().bytes(words(1, 3, -50, 8)).bytes(VariationBuilder.variationIndex(0, 1)).toArray();
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(0)), tagged("mark", feature(1))),
                offsets(lookup(2, 0, GposKerningTest.glyphPairs(0x44, 0, coverage(1), pairs)),
                        lookup(4, 0, attachment(1, 3, false)))));
        return tables;
    }

    private static Data box(int xMin, int xMax, int height) {
        return bounded(xMin, OutlineResolverTest.points(xMin, 0, xMax, 0, xMax, height, xMin, height));
    }

    /** Replaces the smallest x coordinate that a glyph declares. */
    private static Data bounded(int xMin, Data glyph) {
        return new Data().bytes(ByteBuffer.wrap(glyph.toArray()).putShort(2, (short) xMin).array());
    }
}
