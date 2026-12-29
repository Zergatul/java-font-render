package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.GvarBuilder.INTERMEDIATE;
import static com.zergatul.font.ttf.GvarBuilder.bytes;
import static com.zergatul.font.ttf.GvarOutlineTest.*;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static com.zergatul.font.ttf.OutlineResolverTest.composite;
import static com.zergatul.font.ttf.OutlineResolverTest.points;
import static com.zergatul.font.ttf.OutlineResolverTest.reference;
import static org.junit.jupiter.api.Assertions.*;

/** Tests horizontal metrics that follow from the variations of TrueType outlines, also in combination with HVAR. */
class GvarMetricsTest {

    private static final int HALF = 0x2000; // 0.5 as F2Dot14

    private static final Data EMPTY = new Data();
    private static final byte[] FIXED = new byte[0]; // no variations
    private static final byte[] MALFORMED = { 0 };
    private static final byte[] MALFORMED_MAP = { 9, 0, 0, 1, 0 };

    private static final String NO_TABLE = "the font has no 'HVAR' table";
    private static final String NO_BEARINGS = "the font has no variations of left side bearings";

    // Phantom points and outlines

    @Test
    void phantomPointsAndTheOutlineDetermineTheMetrics() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(10, points(10, 0, 60, 40)));
        // The first point moves by 8, the origin by -4, and the end of the advance width by 20.
        GvarTable gvar = table(1, variations(bytes(4, 3, 0, 1, 1, 1, 3, 8, 0, -4, 20, 0x83)));
        assertMetrics(124, 22, gvar, glyf, new GlyphMetrics(100, 10), 1);
        assertMetrics(112, 16, gvar, glyf, new GlyphMetrics(100, 10), 0.5);
        assertMetrics(100, 10, gvar, glyf, new GlyphMetrics(100, 10), -1);
        // The origin is at 7 by default, which makes no difference for the adjustments.
        assertMetrics(124, 15, gvar, glyf, new GlyphMetrics(100, 3), 1);
    }

    /** This can be another point than in the default instance. */
    @Test
    void theBearingFollowsTheLeftmostPoint() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(10, points(10, 0, 60, 0, 60, 40, 30, 40)));
        GvarTable gvar = table(1, variations(bytes(4, 3, 0, 1, 1, 1, 3, 40, 0, 0, -30, 0x83)));
        assertMetrics(100, 10, gvar, glyf, new GlyphMetrics(100, 10), 0);
        assertMetrics(100, 20, gvar, glyf, new GlyphMetrics(100, 10), 0.25);
        assertMetrics(100, 0, gvar, glyf, new GlyphMetrics(100, 10), 1);
    }

    /** The specification defines bounds by all points, although the ink begins later. */
    @Test
    void controlPointsCount() throws FontFormatException {
        // A curve from 20,0 to 20,40, whose control point moves from 0,20 to -20,20
        GlyfTable glyf = GlyfTableTest.table(bounded(0, new Data().header(1).int16(2).int16(0).int8(1, 0, 1)
                .int16(20).int16(-20).int16(20).int16(0).int16(20).int16(20)));
        GvarTable gvar = table(1, variations(bytes(3, 2, 0, 1, 1, 2, 0, -20, 0, 0x82)));
        assertMetrics(50, -20, gvar, glyf, new GlyphMetrics(50, 0), 1);
        assertEquals(0, gvar.outline(glyf, 0, coordinates(1)).bounds().orElseThrow().xMin());
    }

    /** They define the origin. If they are wrong, the bearing still fits the outline at all other positions. */
    @Test
    void declaredBoundsMatter() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(4, points(10, 0, 60, 40)));
        GvarTable gvar = table(1, variations(phantoms(2, 1, 10)));
        assertMetrics(100, 4, gvar, glyf, new GlyphMetrics(100, 4), 0);
        assertMetrics(109, 9, gvar, glyf, new GlyphMetrics(100, 4), 1);
        assertMetrics(100, 10, gvar, glyf, new GlyphMetrics(100, 4), -1);
    }

    /** Neither the smallest coordinate nor a phantom point is rounded on its own. Ties go to the greater number. */
    @ParameterizedTest
    @CsvSource({
            "0, 1, 0.25, 500, 0", "0, 1, 0.5, 500, 1", "0, -1, 0.5, 500, 0", "0, -1, 0.75, 500, -1",
            "1, 0, 0.5, 500, 0", "-1, 0, 0.5, 501, 1", "3, 0, 0.5, 499, -1",
            "-1, 1, 0.25, 500, 1", // 0.25 + 0.25
            "1, 2, 0.25, 500, 0", // 0.5 - 0.25, while fontTools rounds 0.5 first
    })
    void resultsAreRoundedOnce(int origin, int point, double coordinate, int advanceWidth, int leftSideBearing)
            throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(0, points(0, 0)));
        GvarTable gvar = table(1, variations(bytes(3, 2, 0, 1, 1, 2, point, origin, 0, 0x82)));
        GvarMetrics.GlyphSource source = gvar.metrics(glyf, coordinates(coordinate)).glyph(0);
        assertEquals(-origin * coordinate, source.advanceWidthDelta());
        assertEquals((point - origin) * coordinate, source.leftSideBearingDelta());
        for (int offset : new int[] { 0, 1000, -400 }) { // The default values are whole numbers.
            assertMetrics(advanceWidth + offset, leftSideBearing + offset, gvar, glyf,
                    new GlyphMetrics(500 + offset, offset), coordinate);
        }
    }

    @Test
    void resultsStayInTheirRange() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(0, points(0, 0)));
        GvarTable narrow = table(1, variations(phantoms(1, 100, 0)));
        assertMetrics(0, -32768, narrow, glyf, new GlyphMetrics(99, -32700), 1);
        assertMetrics(1, -32768, narrow, glyf, new GlyphMetrics(101, -32668), 1);
        GvarTable wide = table(1, variations(phantoms(1, -100, 0)));
        assertMetrics(65535, 32767, wide, glyf, new GlyphMetrics(65436, 32700), 1);
        assertMetrics(65535, 32767, wide, glyf, new GlyphMetrics(65435, 32667), 1);
    }

    /** Repeated scaling can take a coordinate beyond even the range of a long. */
    @Test
    void extremeCompositeBearingsSaturateInTheRightDirection() throws FontFormatException {
        Data[] glyphs = new Data[61];
        byte[][] variations = new byte[glyphs.length][];
        Arrays.fill(variations, FIXED);
        GvarTable gvar = table(1, variations);
        for (int i = 1; i < glyphs.length; i++) {
            glyphs[i] = composite().int16(XY | SCALE).int16(i - 1).int8(0, 0).int16(0x7FFF);
        }
        for (int sign : new int[] { 1, -1 }) {
            glyphs[0] = points(sign * 100, 0);
            InstanceMetrics result = metrics(null, gvar, GlyfTableTest.table(glyphs), glyphs.length - 1,
                    new GlyphMetrics(500, sign), 1);
            assertEquals(derived(500, sign > 0 ? Short.MAX_VALUE : Short.MIN_VALUE), result);
        }
    }

    /** Nothing is to the right of the origin, so the bearing only depends on how far that moves. */
    @Test
    void glyphsWithoutPointsHaveMetrics() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(EMPTY, bounded(33, new Data().header(0)),
                bounded(44, reference(0)), bounded(55, reference(2)));
        GvarTable gvar = table(1, variations(phantoms(0, 6, 30)), variations(phantoms(0, 6, 30)),
                variations(phantoms(1, 6, 30)), variations(phantoms(1, 6, 30)));
        for (int glyphId = 0; glyphId < 4; glyphId++) {
            for (int bearing : new int[] { 0, 2 }) {
                GlyphMetrics defaults = new GlyphMetrics(250, bearing);
                assertEquals(InstanceMetrics.ofDefault(defaults), metrics(null, gvar, glyf, glyphId, defaults, 0));
                assertEquals(derived(274, bearing - 6), metrics(null, gvar, glyf, glyphId, defaults, 1));
                assertEquals(derived(262, bearing - 3), metrics(null, gvar, glyf, glyphId, defaults, 0.5));
            }
        }
    }

    /** The table can cover fewer glyphs than the font. */
    @Test
    void glyphsWithoutVariationsKeepTheirMetrics() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(10, points(10, 0, 60, 40)), EMPTY);
        GvarTable gvar = GvarTable.read(
                new FontReader(GvarBuilder.table(1, true, new double[0][], FIXED)), 1, 2);
        for (int glyphId = 0; glyphId < 2; glyphId++) {
            GlyphMetrics defaults = new GlyphMetrics(100, 10 - 10 * glyphId);
            assertEquals(derived(defaults.advanceWidth(), defaults.leftSideBearing()),
                    metrics(null, gvar, glyf, glyphId, defaults, 1));
        }
    }

    @Test
    void theDefaultInstanceNeverChanges() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2)); // The declared bounds are wrong.
        // The region has no peak, so its scalar is 1 everywhere.
        GvarTable everywhere = table(1, GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 0 }, phantoms(1, 5, 9))));
        GlyphMetrics defaults = new GlyphMetrics(100, 10);
        for (GvarTable gvar : new GvarTable[] { everywhere, table(1, MALFORMED) }) {
            for (byte[] hvar : new byte[][] { null, hvar(new int[] { 7 }), hvar(new int[] { 7 }, MALFORMED_MAP) }) {
                assertEquals(InstanceMetrics.ofDefault(defaults), metrics(hvar, gvar, glyf, 0, defaults, 0));
            }
            GvarMetrics.GlyphSource source = gvar.metrics(glyf, coordinates(0)).glyph(0);
            assertEquals(0, source.advanceWidthDelta());
            assertEquals(0, source.leftSideBearingDelta());
        }
        assertEquals(104, metrics(null, everywhere, glyf, 0, defaults, 0.1).advanceWidth());
    }

    // Composite glyphs

    /** Glyph 0 has contours, and glyph 1 uses its metrics, although it changes its size and position. */
    private static GlyfTable composites() throws FontFormatException {
        return GlyfTableTest.table(bounded(10, points(10, 0, 60, 40)),
                bounded(35, composite().int16(XY | SCALE | USE_MY_METRICS).int16(0).int8(30, 0).int16(HALF)),
                bounded(35, reference(1)),
                bounded(-5, composite().int16(XY | USE_MY_METRICS | MORE).int16(1).int8(0, 0)
                        .int16(XY | USE_MY_METRICS | MORE).int16(4).int8(0, 0).int16(XY).int16(0).int8(0, 0)),
                bounded(-5, points(-5, 0, 5, 0)),
                bounded(35, composite().int16(XY | MORE).int16(4).int8(100, 0)
                        .int16(XY | USE_MY_METRICS).int16(1).int8(0, 0)));
    }

    private static final GlyphMetrics[] COMPOSITE_METRICS = {
            new GlyphMetrics(100, 10), new GlyphMetrics(200, 35), new GlyphMetrics(300, 35), new GlyphMetrics(400, -5),
            new GlyphMetrics(70, -5), new GlyphMetrics(500, 35),
    };

    private static GvarTable compositeVariations(byte[] first) throws FontFormatException {
        return table(1, first,
                variations(bytes(3, 2, 0, 1, 1, 2, 7, 50, 90, 0x82)), // an offset and both phantom points
                variations(phantoms(1, 0, 5)), variations(phantoms(3, 100, 100)), variations(phantoms(2, 0, -10)),
                variations(phantoms(2, 100, 0)));
    }

    /** The first point moves to 20, the origin to -2, and the end of the advance width to 120. */
    private static final byte[] FIRST = variations(bytes(4, 3, 0, 1, 1, 1, 3, 10, 0, -2, 20, 0x83));

    /** Both metrics come from the innermost component as they are, even if several glyphs in between have others. */
    @Test
    void componentsCanProvideTheMetrics() throws FontFormatException {
        GlyfTable glyf = composites();
        GvarTable gvar = compositeVariations(FIRST);
        int[] sources = { 0, 0, 2, 4, 4, 0 };
        InstanceMetrics[] expected = new InstanceMetrics[sources.length];
        expected[0] = derived(122, 22);
        expected[2] = derived(305, 47); // Its own phantom points, but all varied points: 0.5 * 20 + 30 + 7
        expected[4] = derived(60, -5);
        for (int glyphId = 0; glyphId < sources.length; glyphId++) {
            assertEquals(sources[glyphId], glyf.outline(glyphId).metricsGlyphId());
            assertEquals(sources[glyphId], gvar.outline(glyf, glyphId, coordinates(1)).metricsGlyphId());
            assertEquals(expected[sources[glyphId]], inherited(null, gvar, glyf, glyphId, 1));
        }
        // Without the flag, the glyph would have these.
        assertEquals(derived(240, -3), metrics(null, gvar, glyf, 1, COMPOSITE_METRICS[1], 1));
    }

    /** Adjustments in {@code HVAR} are also those of the component, and not added to the ones in {@code gvar}. */
    @Test
    void componentsProvideStoredAdjustments() throws FontFormatException {
        byte[] hvar = hvar(new int[] { 7, 111, 9, 112, -3, 113 });
        int[] advanceWidths = { 107, 107, 309, 67, 67, 107 };
        int[] bearings = { 22, 22, 47, -5, -5, 22 };
        for (int glyphId = 0; glyphId < 6; glyphId++) {
            assertEquals(derived(advanceWidths[glyphId], bearings[glyphId]),
                    inherited(hvar, compositeVariations(FIRST), composites(), glyphId, 1));
        }
    }

    @Test
    void malformedCompositeGlyphsDoNotAffectInheritedMetrics() throws FontFormatException {
        GlyfTable glyf = composites();
        GvarTable gvar = table(1, FIRST, MALFORMED, FIXED, MALFORMED, FIXED, MALFORMED);
        assertEquals(derived(122, 22), inherited(null, gvar, glyf, 1, 1));
        assertEquals(derived(70, -5), inherited(null, gvar, glyf, 3, 1));
        assertEquals(derived(122, 22), inherited(null, gvar, glyf, 5, 1));
    }

    // Combinations with HVAR

    /** Both tables contradict each other here, so that the result shows which one was used. */
    @Test
    void everyMetricHasOneSource() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(10, points(10, 0, 60, 40)), EMPTY);
        GvarTable gvar = table(1, variations(phantoms(2, -4, 20)), variations(phantoms(0, -4, 20)));
        GlyphMetrics defaults = new GlyphMetrics(100, 10);
        byte[] map = VariationBuilder.map(0, 1, 4, new int[] { 0, 1 });
        int[] deltas = { 7, -3 };
        assertEquals(derived(124, 14), metrics(null, gvar, glyf, 0, defaults, 1));
        assertEquals(derived(107, 14), metrics(hvar(deltas), gvar, glyf, 0, defaults, 1));
        assertEquals(derived(107, 7), metrics(hvar(deltas, null, map), gvar, glyf, 0, defaults, 1));
        assertEquals(derived(104, 9), metrics(hvar(deltas, null, map), gvar, glyf, 0, defaults, 0.5));
        assertEquals(derived(124, 7), metrics(hvar(deltas, MALFORMED_MAP, map), gvar, glyf, 0, defaults, 1));
        assertEquals(derived(97, 14), metrics(hvar(deltas, map, MALFORMED_MAP), gvar, glyf, 0, defaults, 1));
        assertEquals(derived(124, 14),
                metrics(hvar(deltas, MALFORMED_MAP, MALFORMED_MAP), gvar, glyf, 0, defaults, 1));
        // A glyph without a delta set does not vary. This is not the same as missing data.
        assertEquals(derived(100, 14), metrics(hvar(), gvar, glyf, 0, defaults, 1));
        assertEquals(derived(100, 14), metrics(hvar(deltas[0]), gvar, glyf, 1, defaults, 1));
        // The adjustment of the right side bearing is never derived.
        assertEquals(OptionalDouble.of(-3), metrics(hvar(deltas, null, null, map), gvar, glyf, 0, defaults, 1)
                .rightSideBearingDelta());
    }

    /** A delta set can be malformed for some glyphs only. */
    @Test
    void malformedDeltaSetsAreReplaced() throws FontFormatException {
        byte[] hvar = VariationBuilder.hvar(VariationBuilder.store(1, new double[][] { { 0, 1, 1 } },
                VariationBuilder.list(0, new int[] { 9 }, new int[] { 1 }),
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 7 })),
                VariationBuilder.map(0, 1, 4, new int[] { 0, 0 }, new int[] { 1, 0 }));
        GlyfTable glyf = GlyfTableTest.table(EMPTY, EMPTY);
        GlyphMetrics defaults = new GlyphMetrics(100, 0);
        GvarTable gvar = table(1, variations(phantoms(0, 0, 20)), variations(phantoms(0, 0, 20)));
        assertEquals(derived(120, 0), metrics(hvar, gvar, glyf, 0, defaults, 1));
        assertEquals(derived(107, 0), metrics(hvar, gvar, glyf, 1, defaults, 1));
        assertProblem("region 9 does not exist, there are 1; variations of glyph 0",
                metrics(hvar, table(1, MALFORMED, FIXED), glyf, 0, defaults, 1).advanceProblem());
    }

    // Malformed data

    /** The advance width only needs the glyph itself, but the bearing also needs its components. */
    @Test
    void malformedVariationsOnlyAffectWhatNeedsThem() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(bounded(0, points(0, 0)), bounded(0, reference(0)));
        byte[] parent = variations(phantoms(1, 3, 10));
        GlyphMetrics defaults = new GlyphMetrics(100, 0);
        InstanceMetrics metrics = metrics(null, table(1, MALFORMED, parent), glyf, 1, defaults, 1);
        assertEquals(new GlyphMetrics(107, 0), metrics.values());
        assertEquals(Optional.empty(), metrics.advanceProblem());
        assertProblem(NO_TABLE + "; variations of glyph 0", metrics.leftSideBearingProblem());

        metrics = metrics(null, table(1, FIXED, MALFORMED), glyf, 1, defaults, 1);
        assertEquals(defaults, metrics.values());
        assertProblem(NO_TABLE + "; variations of glyph 1", metrics.advanceProblem());
        assertProblem(NO_TABLE + "; variations of glyph 1", metrics.leftSideBearingProblem());

        // Data in HVAR makes the variations unnecessary.
        GvarTable malformed = table(1, MALFORMED, MALFORMED);
        byte[] map = VariationBuilder.map(0, 1, 4, new int[] { 0, 1 });
        assertEquals(derived(109, 9),
                metrics(hvar(new int[] { 7, 9 }, null, map), malformed, glyf, 1, defaults, 1));
        metrics = metrics(hvar(7, 9), malformed, glyf, 1, defaults, 1);
        assertEquals(new GlyphMetrics(109, 0), metrics.values());
        assertEquals(Optional.empty(), metrics.advanceProblem());
        assertProblem(NO_BEARINGS + "; variations of glyph 1", metrics.leftSideBearingProblem());
    }

    @Test
    void malformedVariationsOnlyMatterWhereTheyApply() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(EMPTY);
        GvarTable gvar = table(1, GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 1 }, phantoms(0, 0, 40)),
                new Tuple(OWN | INTERMEDIATE, new double[] { 0.75, 0.5, 1 }, bytes(1, 0, 6, 0x80, 0x80))));
        GlyphMetrics defaults = new GlyphMetrics(100, 0);
        assertEquals(derived(120, 0), metrics(null, gvar, glyf, 0, defaults, 0.5));
        assertEquals(derived(140, 0), metrics(null, gvar, glyf, 0, defaults, 1));
        assertEquals(derived(100, 0), metrics(null, gvar, glyf, 0, defaults, -1));
        InstanceMetrics metrics = metrics(null, gvar, glyf, 0, defaults, 0.75);
        assertEquals(defaults, metrics.values());
        assertProblem("tuple variation 1, offset 2: point 6 does not exist", metrics.advanceProblem());
    }

    /** Callers usually know the outline, but stored adjustments do not need the glyph. */
    @Test
    void malformedGlyphsAreOnlyAProblemIfTheyAreNeeded() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(new Data().int8(0), reference(2), reference(1));
        GvarTable gvar = table(1, FIXED, FIXED, FIXED);
        GlyphMetrics defaults = new GlyphMetrics(100, 0);
        InstanceMetrics metrics = metrics(null, gvar, glyf, 0, defaults, 1);
        assertEquals(defaults, metrics.values());
        assertProblem(NO_TABLE + "; glyph 0", metrics.advanceProblem());
        assertEquals(107, metrics(hvar(7), gvar, glyf, 0, defaults, 1).advanceWidth());
        assertEquals(Optional.empty(), metrics(hvar(7), gvar, glyf, 0, defaults, 1).advanceProblem());
        metrics = metrics(null, gvar, glyf, 1, defaults, 1);
        assertEquals(Optional.empty(), metrics.advanceProblem());
        assertProblem("glyph 1: glyph is a component of itself", metrics.leftSideBearingProblem());
    }

    @Test
    void theWorkForComponentsIsLimited() throws FontFormatException {
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(GvarBuilder.PRIVATE_POINTS, new double[0], bytes(1, 0, 0, 0x80, 0x80)));
        Data wide = composite();
        for (int i = 0; i < 32767; i++) {
            wide.int16(i < 32766 ? XY | MORE : XY).int16(0).int8(0, 0);
        }
        GvarTable gvar = GvarTable.read(new FontReader(GvarBuilder.table(1, true, new double[][] { { 1 } },
                GvarBuilder.glyph(null, tuples))), 1, 2);
        GlyfTable glyf = GlyfTableTest.table(points(0, 0), wide);
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            InstanceMetrics metrics = metrics(null, gvar, glyf, 1, new GlyphMetrics(100, 0), 1);
            assertEquals(Optional.empty(), metrics.advanceProblem());
            assertProblem("glyph 1: variations of all components need more than", metrics.leftSideBearingProblem());
        });
    }

    @Test
    void bothMetricSourcesNeedTheSamePosition() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(EMPTY);
        GvarMetrics gvar = table(1, FIXED).metrics(glyf, coordinates(0.5));
        HvarTable hvar = HvarTable.read(new FontReader(hvar(50)), 1);
        assertThrows(IllegalArgumentException.class, () -> MetricVariations.of(
                coordinates(1), Optional.of(hvar), Optional.empty(), Optional.of(gvar)));
        assertDoesNotThrow(() -> MetricVariations.of(
                coordinates(0.5), Optional.of(hvar), Optional.empty(), Optional.of(gvar)));
    }

    @Test
    void argumentsNeedToBelongToTheFont() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(EMPTY, EMPTY);
        GvarTable gvar = table(1, FIXED, FIXED);
        for (double coordinate : new double[] { 0, 1 }) {
            assertThrows(IllegalArgumentException.class,
                    () -> table(1, FIXED).metrics(glyf, coordinates(coordinate)));
            assertThrows(IllegalArgumentException.class,
                    () -> gvar.metrics(glyf, coordinates(coordinate, coordinate)));
            for (int glyphId : new int[] { -1, 2 }) {
                assertThrows(IndexOutOfBoundsException.class,
                        () -> gvar.metrics(glyf, coordinates(coordinate)).glyph(glyphId).advanceWidthDelta());
            }
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 10, 5),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(SCALE).int16(0).int8(1, 1).int16(HALF));
        byte[] glyph = GvarBuilder.glyph(bytes(3, 2, 0, 2, 1), new Tuple(OWN, new double[] { 1 }, phantoms(2, 5, 9)),
                new Tuple(GvarBuilder.EMBEDDED_PEAK, new double[] { -1 }, bytes(2, 4, 5, 6, 0x82)));
        byte[] variations = GvarBuilder.table(1, false, new double[0][], glyph, glyph);
        byte[] stored = hvar(new int[] { 7, 9 }, VariationBuilder.map(0, 1, 4, new int[] { 0, 1 }), null);
        Random random = new Random(48);
        int adjusted = 0;
        int failed = 0;
        for (int i = 0; i < 20_000; i++) {
            byte[] gvar = variations.clone();
            byte[] hvar = stored.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                gvar[random.nextInt(gvar.length)] = (byte) random.nextInt(256);
                hvar[random.nextInt(hvar.length)] = (byte) random.nextInt(256);
            }
            try {
                InstanceMetrics metrics = metrics(random.nextBoolean() ? null : hvar,
                        GvarTable.read(new FontReader(gvar), 1, 2), glyf, 1, new GlyphMetrics(100, 0),
                        random.nextBoolean() ? 0.5 : -1);
                assertTrue(metrics.advanceProblem().isEmpty() || metrics.advanceWidth() == 100);
                assertTrue(metrics.leftSideBearingProblem().isEmpty() || metrics.leftSideBearing() == 0);
                adjusted += metrics.leftSideBearingProblem().isEmpty() ? 1 : 0;
                failed += metrics.leftSideBearingProblem().isEmpty() ? 0 : 1;
            } catch (FontFormatException _) {
                // The header of one of the tables is malformed.
            }
        }
        assertTrue(adjusted > 1000 && failed > 1000, adjusted + " adjusted and " + failed + " default values");
    }

    // Helpers

    /** Replaces the smallest x coordinate that a glyph declares. */
    private static Data bounded(int xMin, Data glyph) {
        byte[] data = glyph.toArray();
        data[2] = (byte) (xMin >> 8);
        data[3] = (byte) xMin;
        return new Data().bytes(data);
    }

    /** Returns variations with a single region, which reaches from 0 to 1. */
    private static byte[] variations(byte[] deltas) {
        return GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 1 }, deltas));
    }

    /**
     * Packs the horizontal deltas of the origin and of the end of the advance width.
     *
     * @param pointCount number of points or components before them
     */
    private static byte[] phantoms(int pointCount, int left, int right) {
        return bytes(2, 1, pointCount, 1, 1, left, right, 0x81);
    }

    /** Returns a table with a delta for the advance width of each glyph and without any maps. */
    private static byte[] hvar(int... deltas) {
        return hvar(deltas, new byte[0][]);
    }

    /** @param maps refer to the deltas in list 0 */
    private static byte[] hvar(int[] deltas, byte[]... maps) {
        return VariationBuilder.hvar(VariationBuilder.store(1, new double[][] { { 0, 1, 1 } }, VariationBuilder.list(
                0, new int[] { 0 }, Arrays.stream(deltas).mapToObj(delta -> new int[] { delta })
                        .toArray(int[][]::new))), maps);
    }

    /** Returns the expected metrics if both of them are adjusted. */
    private static InstanceMetrics derived(int advanceWidth, int leftSideBearing) {
        return new InstanceMetrics(new GlyphMetrics(advanceWidth, leftSideBearing), Optional.empty(),
                Optional.empty(), OptionalDouble.empty());
    }

    /** @param hvar data of the table, or null if there is none */
    private static InstanceMetrics metrics(byte[] hvar, GvarTable gvar, GlyfTable glyf, int glyphId,
                                           GlyphMetrics defaults, double coordinate) throws FontFormatException {
        NormalizedCoordinates position = coordinates(coordinate);
        return MetricVariations.of(position,
                hvar == null ? Optional.empty() : Optional.of(HvarTable.read(new FontReader(hvar), 1)),
                hvar == null ? Optional.of(NO_TABLE) : Optional.empty(),
                Optional.of(gvar.metrics(glyf, position))).metrics(defaults, glyphId);
    }

    /** Selects the glyph that provides the metrics in the same way as {@link FontInstance#metrics(int)}. */
    private static InstanceMetrics inherited(byte[] hvar, GvarTable gvar, GlyfTable glyf, int glyphId,
                                             double coordinate) throws FontFormatException {
        int source = glyf.outline(glyphId).metricsGlyphId();
        return metrics(hvar, gvar, glyf, source, COMPOSITE_METRICS[source], coordinate);
    }

    /** Checks the metrics of the first glyph without {@code HVAR}. */
    private static void assertMetrics(int advanceWidth, int leftSideBearing, GvarTable gvar, GlyfTable glyf,
                                      GlyphMetrics defaults, double coordinate) throws FontFormatException {
        InstanceMetrics metrics = metrics(null, gvar, glyf, 0, defaults, coordinate);
        assertEquals(new GlyphMetrics(advanceWidth, leftSideBearing), metrics.values());
        assertEquals(Optional.empty(), metrics.advanceProblem());
        assertEquals(Optional.empty(), metrics.leftSideBearingProblem());
    }

    private static void assertProblem(String expected, Optional<String> problem) {
        String actual = problem.orElseThrow().replaceAll(" \\(file offset \\d+\\)", "");
        assertTrue(actual.contains(expected), actual);
    }
}
