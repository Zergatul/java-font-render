package com.zergatul.font.ttf;

import com.google.gson.Gson;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.DoubleSummaryStatistics;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the horizontal metrics of variable TrueType fonts with {@link FontTools} and {@link HbShape}, both with
 * {@code HVAR} and without it.
 *
 * <p>Both references read copies of generated and real fonts that have nothing but outlines and metrics, so nothing
 * else can have an influence. Their axes reach from -1 to 1, so everyone uses the same coordinates.
 */
@Execution(ExecutionMode.CONCURRENT)
class GvarMetricsComparisonTest {

    /** Allowed difference to fontTools in font units, which adds up the same numbers in another order. */
    private static final double TOLERANCE = 1e-9;

    /** HarfBuzz calculates in single precision. This is the allowed error in relation to the largest coordinate. */
    private static final double SINGLE_PRECISION = 0x1p-20;

    private static final String[] TABLES = { "glyf", "gvar", "head", "hhea", "hmtx", "loca", "maxp" };

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private static final int PROCESSES = 8; // at the same time for each test

    /** Position for the script and glyphs that are compared there. */
    private record Position(int[] coordinates, int[] glyphs) {

        NormalizedCoordinates normalized() {
            return new NormalizedCoordinates(coordinates);
        }
    }

    /**
     * Output of the script. The values from {@code HVAR} are null if the font does not have them.
     *
     * @param glyph      glyph that provides the metrics
     * @param setWidth   rounded advance width of the glyph set without {@code HVAR}
     * @param setBearing the same for the left side bearing, or null if fontTools does not calculate it correctly
     */
    private record Metrics(
            int glyph, double advanceWidth, double leftSideBearing, Double storedAdvanceWidth,
            Double storedLeftSideBearing, int setWidth, Integer setBearing) {}

    /**
     * Glyph in the output of HarfBuzz.
     *
     * @param ax rounded advance width
     * @param xb distance from the origin to the bounds, which is rounded down to contain the whole outline
     */
    private record Glyph(int g, int ax, int xb) {}

    /** @param hvar table that {@code file} has and {@code withoutHvar} does not */
    private record Font(String name, Path file, Path withoutHvar, FontFace face, GlyfTable glyf, GvarTable gvar,
                        Optional<HvarTable> hvar, List<Position> positions) {

        MetricVariations metrics(NormalizedCoordinates coordinates, boolean usesHvar) throws FontFormatException {
            return MetricVariations.of(coordinates, usesHvar ? hvar : Optional.empty(), Optional.empty(),
                    Optional.of(gvar.metrics(glyf, coordinates)));
        }

        Font at(List<Position> positions) {
            return new Font(name, file, withoutHvar, face, glyf, gvar, hvar, positions);
        }

        GlyphMetrics defaults(int glyphId) {
            return face.ownMetrics(glyphId).orElseThrow();
        }
    }

    /** What was compared. */
    private static final class Counts {
        int fonts;
        int positions;
        int glyphs;
        int empty;
        int composites;
        int inherited;
        int variedAdvances;
        int variedBearings;
        int movedOrigins;
        int fractional;
        int storedAdvances;
        int storedBearings;
        int bounds; // compared with HarfBuzz
        int ties; // that a small difference decided
        int limited;
        int roundedTwice;
        double maxDifference;

        @Override
        public String toString() {
            return glyphs + " glyphs at " + positions + " positions of " + fonts + " fonts. " + variedAdvances
                    + " advance widths and " + variedBearings + " left side bearings differ from the default instance, "
                    + movedOrigins + " origins move, and " + fractional + " metrics were fractional. " + composites
                    + " glyphs are composite, " + inherited + " have the metrics of a component, and " + empty
                    + " are empty. HVAR provided " + storedAdvances + " advance widths and " + storedBearings
                    + " bearings. " + bounds + " bounds of whole outlines were compared, " + limited
                    + " values were limited, " + ties + " were decided by a small difference, and " + roundedTwice
                    + " bearings were rounded twice by the reference. The largest difference is "
                    + maxDifference + " units";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedFontsWithFontTools() throws IOException {
        FontTools.checkout();
        Counts counts = compareWithFontTools(generatedFonts(300, 8));
        System.out.println("Compared metrics of generated TrueType fonts with fontTools: " + counts);
        assertCovered(counts);
        assertTrue(counts.roundedTwice > 100 && counts.storedBearings > 1000, counts::toString);
    }

    @Test
    void realFontsWithFontTools() throws IOException {
        FontTools.checkout();
        Counts counts = compareWithFontTools(realFonts(40, 60));
        System.out.println("Compared metrics of real TrueType fonts with fontTools: " + counts);
        // The fontTools fixtures alone contain no composites. Generated fonts exercise inheritance separately.
        assertTrue(counts.variedAdvances > 0 && counts.variedBearings > 0, counts::toString);
    }

    /**
     * The generated regions include axes whose start, peak and end are out of order. The specification ignores such an
     * axis, while HarfBuzz ignores the entire region if the coordinate of this axis is 0. This does not matter at
     * positions without any such coordinate. fontTools follows the specification.
     */
    @Test
    void generatedFontsWithHarfBuzz() throws IOException {
        HbShape harfBuzz = HbShape.find();
        List<Font> fonts = generatedFonts(120, 5).stream().map(font -> font.at(font.positions.stream()
                .filter(position -> Arrays.stream(position.coordinates).allMatch(value -> value == 0)
                        || Arrays.stream(position.coordinates).noneMatch(value -> value == 0)).toList())).toList();
        Counts counts = compareWithHarfBuzz(harfBuzz, fonts);
        System.out.println("Compared metrics of generated TrueType fonts with HarfBuzz: " + counts);
        assertCovered(counts);
    }

    @Test
    void realFontsWithHarfBuzz() throws IOException {
        HbShape harfBuzz = HbShape.find();
        Counts counts = compareWithHarfBuzz(harfBuzz, realFonts(8, 500));
        System.out.println("Compared metrics of real TrueType fonts with HarfBuzz: " + counts);
        assertTrue(counts.glyphs > 0, counts::toString);
    }

    /** Every case has to occur often enough, because the real fonts do not have all of them. */
    private static void assertCovered(Counts counts) {
        assertTrue(counts.variedAdvances > 1000 && counts.variedBearings > 1000 && counts.movedOrigins > 1000
                && counts.fractional > 1000 && counts.storedAdvances > 1000, counts::toString);
        assertTrue(counts.composites > 500 && counts.inherited > 200 && counts.empty > 500 && counts.limited > 100,
                counts::toString);
    }

    // Fonts

    /** Adds metrics to the fonts of {@link GvarComparisonTest}, and {@code HVAR} tables that contradict them. */
    private List<Font> generatedFonts(int count, int randomPositions) throws IOException {
        Random random = new Random(49);
        RandomCharStrings generator = new RandomCharStrings(random);
        List<Font> fonts = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<String, byte[]> tables = GvarComparisonTest.tables(random);
            int axisCount = ByteBuffer.wrap(tables.get("fvar")).getShort(8);
            int numGlyphs = ByteBuffer.wrap(tables.get("maxp")).getShort(4);
            int metricCount = 1 + random.nextInt(numGlyphs); // The last advance width applies to all other glyphs.
            tables.put("hhea",
                    ByteBuffer.allocate(36).putInt(0, 0x00010000).putShort(34, (short) metricCount).array());
            ByteBuffer hmtx = ByteBuffer.allocate(2 * (metricCount + numGlyphs));
            ByteBuffer glyf = ByteBuffer.wrap(tables.get("glyf"));
            ByteBuffer loca = ByteBuffer.wrap(tables.get("loca"));
            for (int glyphId = 0; glyphId < numGlyphs; glyphId++) {
                if (glyphId < metricCount) {
                    hmtx.putShort((short) random.nextInt(random.nextInt(8) == 0 ? 0x10000 : 1000));
                }
                int bearing = random.nextInt(-300, 300);
                hmtx.putShort((short) bearing);
                int offset = loca.getInt(4 * glyphId);
                if (loca.getInt(4 * glyphId + 4) > offset) { // The default origin is at 0 in half of the glyphs.
                    glyf.putShort(offset + 2,
                            (short) (random.nextBoolean() ? bearing : random.nextInt(-300, 300)));
                }
            }
            tables.put("hmtx", hmtx.array());
            if (random.nextInt(4) > 0) {
                tables.put(HvarTable.TAG, HvarComparisonTest.hvar(axisCount, random, generator));
            }
            FontFile file = new FontFile(new FontReader(RandomFont.sfnt(tables, 0)));
            fonts.add(font("font " + i, fonts.size(), file.directory(0), file.face(0), randomPositions,
                    Integer.MAX_VALUE, random));
        }
        return fonts;
    }

    /** @param maxGlyphs number of glyphs at each position, which are different ones if there are more */
    private List<Font> realFonts(int randomPositions, int maxGlyphs) throws IOException {
        Random random = new Random(50);
        List<Font> fonts = new ArrayList<>();
        for (Path path : FontTools.allAvailableFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                if (GvarComparisonTest.isVariable(file.directory(i)) && file.face(i).hasMetrics()) {
                    fonts.add(font(path + ", face " + i, fonts.size(), file.directory(i), file.face(i),
                            randomPositions, maxGlyphs, random));
                }
            }
        }
        Assumptions.assumeFalse(fonts.isEmpty(), "There are no fonts with variations of TrueType outlines");
        return fonts;
    }

    /** Writes copies of a font, and selects positions with its own axes and named instances. */
    private Font font(String name, int number, TableDirectory source, FontFace original, int randomPositions,
                      int maxGlyphs, Random random) throws IOException {
        Set<NormalizedCoordinates> selected = new LinkedHashSet<>();
        FontVariations variations = original.variations().orElseThrow();
        GvarInstanceComparisonTest.addPositions(selected, variations, randomPositions, random);
        int axisCount = variations.axes().size();
        int[] glyphs = GvarInstanceComparisonTest.glyphs(original);
        List<Position> positions = selected.stream().map(position -> new Position(
                IntStream.range(0, axisCount).map(position::fixedValue).toArray(), glyphs.length <= maxGlyphs ? glyphs
                : random.ints(0, glyphs.length).distinct().limit(maxGlyphs).map(i -> glyphs[i]).toArray())).toList();

        Map<String, byte[]> tables =
                HarfBuzzComparisonTest.copyWithPrivateCharacters(source, original.numGlyphs(), TABLES);
        tables.put("fvar", RandomFont.axes(axisCount));
        tables.put(GvarTable.TAG, complete(tables.get(GvarTable.TAG), original.numGlyphs()));
        Path withoutHvar = Files.write(directory.resolve(number + "-gvar.ttf"), RandomFont.sfnt(tables, 0));
        Path complete = withoutHvar;
        Optional<HvarTable> hvar = Optional.empty();
        if (source.find(HvarTable.TAG).isPresent()) {
            FontReader table = source.open(HvarTable.TAG);
            tables.put(HvarTable.TAG, table.readBytes(table.length()));
            complete = Files.write(directory.resolve(number + "-hvar.ttf"), RandomFont.sfnt(tables, 0));
            hvar = Optional.of(HvarTable.read(source.open(HvarTable.TAG), axisCount));
        }
        FontReader outlines = source.open(GlyfTable.TAG);
        GlyfTable glyf = new GlyfTable(outlines, LocaTable.read(source.open(LocaTable.TAG),
                HeadTable.read(source.open(HeadTable.TAG)), MaxpTable.read(source.open(MaxpTable.TAG)),
                outlines.length()));
        return new Font(name, complete, withoutHvar, original, glyf, GvarTable.read(
                source.open(GvarTable.TAG), axisCount, original.numGlyphs()), hvar, positions);
    }

    /**
     * Adds glyphs without variations to a table that has fewer than the font. The library accepts such a table, but
     * the specification does not, and HarfBuzz uses other data as the offsets of these glyphs.
     */
    private static byte[] complete(byte[] gvar, int numGlyphs) {
        ByteBuffer table = ByteBuffer.wrap(gvar);
        int glyphCount = Short.toUnsignedInt(table.getShort(12));
        int offsetSize = (table.getShort(14) & 1) != 0 ? 4 : 2;
        int end = 20 + (glyphCount + 1) * offsetSize;
        int added = (numGlyphs - glyphCount) * offsetSize;
        ByteBuffer result = ByteBuffer.allocate(gvar.length + added).put(gvar, 0, end);
        for (int i = glyphCount; i < numGlyphs; i++) {
            result.put(gvar, end - offsetSize, offsetSize);
        }
        return result.put(gvar, end, gvar.length - end).putInt(8, table.getInt(8) + added)
                .putShort(12, (short) numGlyphs).putInt(16, table.getInt(16) + added).array();
    }

    // fontTools

    private Counts compareWithFontTools(List<Font> fonts) throws IOException {
        Path input = Files.writeString(directory.resolve("positions.json"),
                new Gson().toJson(fonts.stream().map(Font::positions).toList()));
        List<Metrics[][]> expected = FontTools.describe("gvar.py", "metrics", Metrics[][].class,
                fonts.stream().map(Font::file).toList(), directory, input.toString());
        Counts counts = new Counts();
        for (int i = 0; i < fonts.size(); i++) {
            Font font = fonts.get(i);
            assertEquals(font.positions.size(), expected.get(i).length, font.name);
            for (int j = 0; j < font.positions.size(); j++) {
                Position position = font.positions.get(j);
                assertEquals(position.glyphs.length, expected.get(i)[j].length, font.name);
                for (int k = 0; k < position.glyphs.length; k++) {
                    compare(expected.get(i)[j][k], font, position.normalized(), position.glyphs[k], counts);
                }
                counts.positions++;
            }
            counts.fonts++;
        }
        return counts;
    }

    private static void compare(Metrics expected, Font font, NormalizedCoordinates coordinates, int glyphId,
                                Counts counts) throws FontFormatException {
        String name = font.name + ", glyph " + glyphId + " at " + coordinates;
        int source = font.gvar.outline(font.glyf, glyphId, coordinates).metricsGlyphId();
        assertEquals(expected.glyph, source, name);
        assertEquals(source, font.face.metricsGlyphId(glyphId), name);
        GlyphMetrics defaults = font.defaults(source);

        // Before rounding
        GvarMetrics.GlyphSource deltas = font.gvar.metrics(font.glyf, coordinates).glyph(source);
        double advanceWidth = defaults.advanceWidth() + deltas.advanceWidthDelta();
        double leftSideBearing = defaults.leftSideBearing() + deltas.leftSideBearingDelta();
        assertEquals(expected.advanceWidth, advanceWidth, TOLERANCE, name);
        assertEquals(expected.leftSideBearing, leftSideBearing, TOLERANCE, name);
        counts.maxDifference = Math.max(counts.maxDifference, Math.max(
                Math.abs(expected.advanceWidth - advanceWidth), Math.abs(expected.leftSideBearing - leftSideBearing)));

        InstanceMetrics derived = font.metrics(coordinates, false).metrics(defaults, source);
        assertUsable(derived, name);
        assertRounded(expected.advanceWidth, derived.advanceWidth(), 0, 0xFFFF, name, counts);
        assertRounded(expected.leftSideBearing, derived.leftSideBearing(), Short.MIN_VALUE, Short.MAX_VALUE, name,
                counts);
        if (!isTie(expected.advanceWidth)) {
            assertEquals(round(advanceWidth), expected.setWidth, name);
        }
        if (expected.setBearing != null) {
            double minimum = minimum(font.gvar.outline(font.glyf, source, coordinates));
            double roundedFirst = round(minimum) - minimum + leftSideBearing;
            if (!isTie(minimum) && !isTie(roundedFirst)) {
                assertEquals(round(roundedFirst), expected.setBearing.longValue(), name);
                counts.roundedTwice += round(roundedFirst) == round(leftSideBearing) ? 0 : 1;
            }
        }

        InstanceMetrics complete = font.metrics(coordinates, true).metrics(defaults, source);
        assertUsable(complete, name);
        assertEquals(font.hvar.isPresent(), expected.storedAdvanceWidth != null, name);
        if (expected.storedAdvanceWidth == null) {
            assertEquals(derived.advanceWidth(), complete.advanceWidth(), name);
        } else {
            assertRounded(expected.storedAdvanceWidth, complete.advanceWidth(), 0, 0xFFFF, name, counts);
            counts.storedAdvances++;
        }
        if (expected.storedLeftSideBearing == null) {
            assertEquals(derived.leftSideBearing(), complete.leftSideBearing(), name);
        } else {
            assertRounded(expected.storedLeftSideBearing, complete.leftSideBearing(), Short.MIN_VALUE,
                    Short.MAX_VALUE, name, counts);
            counts.storedBearings++;
        }
        count(font, coordinates, glyphId, source, derived, counts);
    }

    private static void assertUsable(InstanceMetrics metrics, String name) {
        assertEquals(Optional.empty(), metrics.advanceProblem(), name);
        assertEquals(Optional.empty(), metrics.leftSideBearingProblem(), name);
    }

    private static void assertRounded(double expected, int actual, int min, int max, String name, Counts counts) {
        counts.fractional += expected == Math.rint(expected) ? 0 : 1;
        counts.limited += expected < min || expected > max ? 1 : 0;
        if (isTie(expected) && expected * 2 != Math.rint(expected * 2)) {
            counts.ties++; // The tolerance for the expected value can change the result.
            assertEquals(expected, actual, 0.5 + 2 * TOLERANCE, name);
        } else {
            assertEquals(Math.clamp(round(expected), min, max), actual, name);
        }
    }

    /** Tells whether the least difference could change the rounded value. */
    private static boolean isTie(double value) {
        return Math.abs(value - Math.floor(value) - 0.5) <= 2 * TOLERANCE;
    }

    private static long round(double value) {
        return (long) Math.floor(value + 0.5);
    }

    // HarfBuzz

    private Counts compareWithHarfBuzz(HbShape harfBuzz, List<Font> fonts) throws IOException {
        Counts counts = new Counts();
        // Starting the program takes most of the time. Everything else happens in this thread.
        try (ExecutorService executor = Executors.newFixedThreadPool(PROCESSES)) {
            record Output(Font font, Position position, Future<List<Glyph>> derived, Future<List<Glyph>> stored) {}
            List<Output> outputs = new ArrayList<>();
            for (Font font : fonts) {
                for (Position position : font.positions) {
                    Future<List<Glyph>> derived =
                            executor.submit(() -> shape(harfBuzz, font.withoutHvar, position));
                    outputs.add(new Output(font, position, derived, font.hvar.isEmpty() ? derived
                            : executor.submit(() -> shape(harfBuzz, font.file, position))));
                }
            }
            for (Output output : outputs) {
                for (int i = 0; i < output.position.glyphs.length; i++) {
                    compare(output.derived.get().get(i), output.stored.get().get(i), output.font,
                            output.position.normalized(), output.position.glyphs[i], counts);
                }
                counts.positions++;
            }
        } catch (ExecutionException | InterruptedException e) {
            throw new AssertionError("Cannot shape the glyphs", e);
        }
        counts.fonts = fonts.size();
        return counts;
    }

    /** Shapes a character for each glyph. */
    private List<Glyph> shape(HbShape harfBuzz, Path file, Position position) {
        NormalizedCoordinates coordinates = position.normalized();
        List<String> variations = IntStream.range(0, position.coordinates.length)
                .mapToObj(axis -> RandomFont.axisTag(axis) + "=" + coordinates.value(axis)).toList();
        List<String> command = new ArrayList<>(harfBuzz.command(file, 0, "en", false, Substitutions.NONE,
                MarkPositioning.NONE, variations));
        command.add(1, "--show-extents");
        String text = Arrays.stream(position.glyphs)
                .mapToObj(glyph -> Character.toString(HarfBuzzComparisonTest.FIRST_PRIVATE + glyph))
                .collect(Collectors.joining());
        Glyph[] glyphs = new Gson().fromJson(
                ExternalProcess.run(command, text + "\n", directory, TIMEOUT), Glyph[].class);
        assertArrayEquals(position.glyphs, Arrays.stream(glyphs).mapToInt(Glyph::g).toArray());
        return List.of(glyphs);
    }

    private static void compare(Glyph derived, Glyph stored, Font font, NormalizedCoordinates coordinates, int glyphId,
                                Counts counts) throws FontFormatException {
        String name = font.name + ", glyph " + glyphId + " at " + coordinates;
        GlyphOutline outline = font.gvar.outline(font.glyf, glyphId, coordinates);
        int source = outline.metricsGlyphId();
        GvarMetrics.GlyphSource deltas = font.gvar.metrics(font.glyf, coordinates).glyph(source);
        GlyphMetrics defaults = font.defaults(source);
        GlyphOutline placed = compareInstance(outline, font, coordinates, glyphId, name);
        InstanceMetrics metrics = font.metrics(coordinates, false).metrics(defaults, source);
        assertUsable(metrics, name);
        if (coordinates.isDefault()) { // HarfBuzz does not follow USE_MY_METRICS here.
            assertEquals(font.defaults(glyphId).advanceWidth(), derived.ax, name);
        } else {
            compareAdvance(defaults.advanceWidth() + deltas.advanceWidthDelta(), derived.ax, metrics.advanceWidth(),
                    name, counts);
        }
        // With HVAR, HarfBuzz never does.
        double delta = font.hvar.isEmpty() || coordinates.isDefault() ? 0
                : font.hvar.get().advanceWidthDelta(glyphId, font.hvar.get().scalars(coordinates));
        if (font.hvar.isPresent() && Math.abs(delta) < 0x1p23) { // Otherwise, a single unit can get lost.
            compareAdvance(font.defaults(glyphId).advanceWidth() + delta, stored.ax,
                    font.metrics(coordinates, true).metrics(font.defaults(glyphId), glyphId).advanceWidth(), name,
                    counts);
            counts.storedAdvances++;
        }

        // The bounds of the whole outline from the origin, which can belong to a component. HarfBuzz only has them if
        // they have an area.
        if (hasArea(outline) && !coordinates.isDefault()) {
            double minimum = minimum(outline);
            double bearing = defaults.leftSideBearing() + deltas.leftSideBearingDelta();
            double expected = minimum - minimum(font.gvar.outline(font.glyf, source, coordinates)) + bearing;
            if (Double.isFinite(expected)) { // The component that provides the metrics can be empty.
                double tolerance = tolerance(Math.max(Math.abs(minimum), Math.abs(expected)));
                if (Math.abs(expected - Math.rint(expected)) > tolerance) {
                    assertEquals((int) Math.floor(expected), derived.xb, name);
                } else {
                    assertEquals(expected, derived.xb, 1 + tolerance, name);
                }
                // HarfBuzz also moves the outline if the origin is not at 0 by default, which the library does not.
                int origin = ExtentsDiff.defaultOrigin(font.glyf.glyph(source), defaults);
                assertEquals(expected, minimum(placed) - origin, tolerance, name);
                counts.bounds++;
            }
        }
        count(font, coordinates, glyphId, source, metrics, counts);
    }

    /** Checks that the outline of the face is the same one relative to its origin, and that it knows its metrics. */
    private static GlyphOutline compareInstance(GlyphOutline outline, Font font, NormalizedCoordinates coordinates,
                                                int glyphId, String name) throws FontFormatException {
        FontInstance instance = font.face.instance(coordinates);
        GlyphOutline actual = (GlyphOutline) instance.outline(glyphId);
        int source = outline.metricsGlyphId();
        double origin = font.gvar.deltas(source, font.glyf.glyph(source), coordinates).leftSideX();
        assertEquals(outline.pointCount(), actual.pointCount(), name);
        for (int i = 0; i < outline.pointCount(); i++) {
            assertEquals(outline.x(i) - origin, actual.x(i), name);
            assertEquals(outline.y(i), actual.y(i), name);
        }
        InstanceMetrics expected = font.metrics(coordinates, true).metrics(font.defaults(source), source);
        assertEquals(expected, instance.metrics(actual).orElseThrow(), name);
        assertEquals(expected, instance.metrics(glyphId).orElseThrow(), name);
        return actual;
    }

    /**
     * Compares an advance width, which HarfBuzz does not limit to 65,535.
     *
     * @param exact value of the library before rounding, which is compared with fontTools as well
     */
    private static void compareAdvance(double exact, int expected, int actual, String name, Counts counts) {
        if (Math.min(expected, 0xFFFF) != actual) {
            counts.ties++;
            String message = name + ": HarfBuzz has " + expected + " for " + exact;
            assertEquals(0.5, Math.abs(exact - Math.rint(exact)), tolerance(exact), message);
            assertEquals(expected, actual, 1, message);
        }
        counts.fractional += exact == Math.rint(exact) ? 0 : 1;
        counts.limited += exact < 0 || exact > 0xFFFF ? 1 : 0;
    }

    private static double tolerance(double value) {
        return SINGLE_PRECISION * Math.max(1024, Math.abs(value));
    }

    private static boolean hasArea(GlyphOutline outline) {
        IntStream points = IntStream.range(0, outline.pointCount());
        DoubleSummaryStatistics x = new DoubleSummaryStatistics();
        DoubleSummaryStatistics y = new DoubleSummaryStatistics();
        points.forEach(i -> {
            x.accept(outline.x(i));
            y.accept(outline.y(i));
        });
        return x.getMin() < x.getMax() && y.getMin() < y.getMax();
    }

    private static double minimum(GlyphOutline outline) {
        return IntStream.range(0, outline.pointCount()).mapToDouble(outline::x).min().orElse(Double.NaN);
    }

    private static void count(Font font, NormalizedCoordinates coordinates, int glyphId, int source,
                              InstanceMetrics metrics, Counts counts) throws FontFormatException {
        GlyphMetrics defaults = font.defaults(source);
        counts.glyphs++;
        counts.variedAdvances += metrics.advanceWidth() == defaults.advanceWidth() ? 0 : 1;
        counts.variedBearings += metrics.leftSideBearing() == defaults.leftSideBearing() ? 0 : 1;
        counts.movedOrigins +=
                font.gvar.deltas(source, font.glyf.glyph(source), coordinates).leftSideX() == 0 ? 0 : 1;
        counts.composites += font.glyf.glyph(glyphId) instanceof CompositeGlyph ? 1 : 0;
        counts.inherited += glyphId == source ? 0 : 1;
        counts.empty += font.glyf.outline(source).pointCount() == 0 ? 1 : 0;
    }
}
