package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.VariationBuilder.writeInt;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares whole lines of generated fonts with HarfBuzz, where outlines, advances, kerning, ligatures and marks vary at
 * the same time. In contrast to {@link VariableLineComparisonTest}, most glyphs also move their origin, which no
 * installed font does.
 *
 * <p>The fonts are those of {@link RandomFont} with other outlines. All scalars are exact in single precision, which
 * HarfBuzz uses, so even ties have to be rounded alike.
 */
@Execution(ExecutionMode.CONCURRENT)
class GvarLineComparisonTest {

    private static final int FONTS = 150;
    private static final int POSITIONS = 3; // for each font
    private static final int SIZE = 16;
    private static final double TOLERANCE = 1.0 / 1024; // of coordinates in font units

    private static final int SHIFT = 0xE000; // for characters that only the second font of a line has

    /** @param texts lines that do not exceed the limits of HarfBuzz, which few fonts do not have */
    private record Font(
            Path file, FontFace face, TableDirectory tables, Substitutions substitutions, List<String> texts,
            Random random) {

        NormalizedCoordinates position() {
            int axisCount = face.variations().orElseThrow().axes().size();
            NormalizedCoordinates result;
            do {
                result = new NormalizedCoordinates(IntStream.range(0, axisCount)
                        .map(_ -> 0x400 * random.nextInt(-16, 17)).toArray());
            } while (result.isDefault());
            return result;
        }

        List<String> command(HbShape harfBuzz, NormalizedCoordinates position) {
            return HbShape.withExtents(harfBuzz.command(file, 0, "en", true, substitutions,
                    MarkPositioning.GPOS_STACKED, IntStream.range(0, position.axisCount())
                            .mapToObj(axis -> RandomFont.axisTag(axis) + "=" + position.value(axis)).toList()));
        }
    }

    /** What was compared. */
    private static final class Counts {
        int lines;
        int glyphs;
        int kerned;
        int ligatures;
        int attached;
        int inherited;
        int bounds;
        int movedOrigins;

        void add(TextLine line) {
            lines++;
            for (TextLine.LineGlyph glyph : line.glyphs()) {
                glyphs++;
                kerned += glyph.kerning() == 0 ? 0 : 1;
                ligatures += glyph.isLigature() ? 1 : 0;
                attached += glyph.attachment().isPresent() ? 1 : 0;
                inherited += glyph.outline().metricsGlyphId() == glyph.glyphId() ? 0 : 1;
            }
        }

        void add(ExtentsDiff extents) {
            assertEquals(0, extents.otherDefaultOrigins);
            bounds += extents.compared;
            movedOrigins += extents.movedOrigins;
        }

        void add(Counts other) {
            lines += other.lines;
            glyphs += other.glyphs;
            kerned += other.kerned;
            ligatures += other.ligatures;
            attached += other.attached;
            inherited += other.inherited;
            bounds += other.bounds;
            movedOrigins += other.movedOrigins;
        }

        void assertCovered() {
            assertTrue(kerned > 500 && ligatures > 500 && attached > 500 && inherited > 500 && movedOrigins > 5000,
                    this::toString);
        }

        @Override
        public String toString() {
            return glyphs + " glyphs in " + lines + " lines. " + kerned + " are kerned, " + ligatures
                    + " are ligatures, " + attached + " are attached marks, and " + inherited
                    + " have the metrics of a component. " + bounds + " outlines have bounds, and " + movedOrigins
                    + " of them have a moved origin";
        }
    }

    private interface Comparison {
        Counts compare(int seed) throws IOException;
    }

    /** Fonts are kept if a test fails, so that the reported command can be repeated. */
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    private Path directory;

    @Test
    void linesOfOneFont() {
        HbShape harfBuzz = HbShape.find();
        Counts counts = compareAll(seed -> {
            Font font = font(seed, seed % 2 == 0, false);
            if (font.texts.isEmpty()) {
                return new Counts();
            }
            KerningDiff diff = new KerningDiff(font.tables);
            ExtentsDiff extents = new ExtentsDiff(font.tables, font.face, TOLERANCE);
            Counts result = new Counts();
            for (int i = 0; i < POSITIONS; i++) {
                NormalizedCoordinates position = font.position();
                List<String> command = font.command(harfBuzz, position);
                String output = HbShape.run(command, font.texts, directory);
                List<List<HbShape.Glyph>> reference = HbShape.parse(command, output, font.texts.size());
                List<List<HbShape.Extents>> bounds = HbShape.parseExtents(output);
                ScaledFont scaled = new ScaledFont(font.face.instance(position), SIZE);
                for (int j = 0; j < font.texts.size(); j++) {
                    List<PairAdjustment> trace = new ArrayList<>();
                    TextLine line = layOut(scaled, FontFallback.NONE, font.texts.get(j), font.substitutions, trace);
                    String message = "Text \"" + font.texts.get(j) + "\"\nTo repeat, add the text to this command: "
                            + ExternalProcess.describe(command);
                    assertEquals("", diff.compare(font.texts.get(j), line, trace, reference.get(j)), message);
                    assertEquals("", extents.compare(line.glyphs(), bounds.get(j)), message);
                    result.add(line);
                }
            }
            result.add(extents);
            return result;
        });
        System.out.println("Compared lines of generated variable TrueType fonts with HarfBuzz: " + counts);
        counts.assertCovered();
    }

    /**
     * Every run has to be where the ones before it end, with the advances and bounds of its own instance. The fonts have
     * no {@code HVAR}, because HarfBuzz would not use the advances of components then.
     */
    @Test
    void linesOfTwoFonts() {
        HbShape harfBuzz = HbShape.find();
        Counts counts = compareAll(seed -> {
            Font[] fonts = { font(1000 + seed, false, false), font(2000 + seed, false, true) };
            if (fonts[0].texts.isEmpty() || fonts[1].texts.isEmpty()) {
                return new Counts();
            }
            ExtentsDiff[] extents = {
                    new ExtentsDiff(fonts[0].tables, fonts[0].face, TOLERANCE),
                    new ExtentsDiff(fonts[1].tables, fonts[1].face, TOLERANCE) };
            Counts result = new Counts();
            for (int i = 0; i < POSITIONS; i++) {
                NormalizedCoordinates[] positions = { fonts[0].position(), fonts[1].position() };
                FontInstance[] instances = new FontInstance[2];
                List<List<List<HbShape.Glyph>>> references = new ArrayList<>();
                List<List<List<HbShape.Extents>>> bounds = new ArrayList<>();
                for (int j = 0; j < 2; j++) {
                    instances[j] = fonts[j].face.instance(positions[j]);
                    List<String> command = fonts[j].command(harfBuzz, positions[j]);
                    String output = HbShape.run(command, fonts[j].texts, directory);
                    references.add(HbShape.parse(command, output, fonts[j].texts.size()));
                    bounds.add(HbShape.parseExtents(output));
                }
                int count = Math.min(fonts[0].texts.size(), fonts[1].texts.size());
                for (int j = 0; j + 1 < count; j++) {
                    int[] texts = { j, j, j + 1 }; // of the first, the second and again the first font
                    String text = fonts[0].texts.get(j) + fonts[1].texts.get(j) + fonts[0].texts.get(j + 1);
                    TextLine line = layOut(new ScaledFont(instances[0], SIZE), FontFallback.ofInstances(instances[1]),
                            text, Substitutions.STANDARD, new ArrayList<>());
                    assertEquals(List.of(instances[0], instances[1], instances[0]),
                            line.runs().stream().map(run -> run.font().instance()).toList());
                    PlacedTextLine placed = line.place(3, 5, GlyphPositioning.UNRESTRICTED);
                    double start = 3;
                    for (int k = 0; k < 3; k++) {
                        TextLine.Run run = line.runs().get(k);
                        String message = "Run " + k + " of the text " + text + " in " + fonts[k % 2].file;
                        List<HbShape.Glyph> reference = references.get(k % 2).get(texts[k]);
                        assertEquals(reference.size(), run.end() - run.start(), message);
                        long pen = 0;
                        for (int g = 0; g < reference.size(); g++) {
                            HbShape.Glyph expected = reference.get(g);
                            PlacedTextLine.PlacedGlyph actual = placed.glyphs().get(run.start() + g);
                            assertEquals(expected.id(), actual.glyph().glyphId(), message);
                            assertEquals(expected.xAdvance(), actual.glyph().advance(), message);
                            assertEquals(start + run.font().scale() * (pen + expected.xOffset()), actual.originX(),
                                    1e-9, message);
                            assertEquals(5 - run.font().scale() * expected.yOffset(), actual.originY(), 1e-9, message);
                            pen += expected.xAdvance();
                        }
                        start += run.font().scale() * pen;
                        assertEquals("", extents[k % 2].compare(line.glyphs().subList(run.start(), run.end()),
                                bounds.get(k % 2).get(texts[k])), message);
                    }
                    assertEquals(start - 3, line.advanceWidth(), 1e-9);
                    result.add(line);
                }
            }
            result.add(extents[0]);
            result.add(extents[1]);
            return result;
        });
        System.out.println("Compared lines with two generated variable TrueType fonts with HarfBuzz: " + counts);
        counts.assertCovered();
    }

    private static Counts compareAll(Comparison comparison) {
        List<Callable<Counts>> comparisons = new ArrayList<>();
        for (int i = 0; i < FONTS; i++) {
            int seed = i;
            comparisons.add(() -> comparison.compare(seed));
        }
        Counts counts = new Counts();
        HbShape.concurrently(comparisons).forEach(counts::add);
        return counts;
    }

    private static TextLine layOut(ScaledFont font, FontFallback fallback, String text, Substitutions substitutions,
                                   List<PairAdjustment> trace) throws FontFormatException {
        return TextLine.layOut(font, fallback, text, Kerning.GPOS, substitutions, MarkPositioning.GPOS_STACKED,
                "latn", "dflt", trace::add);
    }

    // Fonts

    private Font font(int seed, boolean hasHvar, boolean isShifted) throws IOException {
        Random random = new Random(seed);
        int axisCount = 1 + random.nextInt(2);
        double[][] regions = new double[1 + random.nextInt(4)][];
        Arrays.setAll(regions, _ -> {
            double[] peaks = peaks(axisCount, random);
            double[] region = new double[3 * axisCount];
            for (int axis = 0; axis < axisCount; axis++) {
                region[3 * axis] = Math.min(peaks[axis], 0);
                region[3 * axis + 1] = peaks[axis];
                region[3 * axis + 2] = Math.max(peaks[axis], 0);
            }
            return region;
        });
        RandomFont generator = new RandomFont(seed).withVariations(regions);
        TableDirectory source =
                new FontFile(new FontReader(generator.ligatureMarkFont(false, true))).directory(0);
        Map<String, byte[]> tables = new TreeMap<>();
        for (TableRecord record : source.records()) {
            FontReader table = source.open(record.tag());
            tables.put(record.tag(), table.readBytes(table.length()));
        }
        addOutlines(tables, axisCount, random);
        if (hasHvar) { // It contradicts the outlines, which shows that nothing is counted twice.
            int numGlyphs = ByteBuffer.wrap(tables.get("maxp")).getShort(4);
            tables.put(HvarTable.TAG, VariationBuilder.hvar(VariationBuilder.store(axisCount, regions,
                    VariationBuilder.list(regions.length, IntStream.range(0, regions.length).toArray(),
                            IntStream.range(0, numGlyphs).mapToObj(_ -> random.ints(regions.length, -300, 300)
                                    .toArray()).toArray(int[][]::new)))));
        }

        Substitutions substitutions = HarfBuzzComparisonTest.positioningCombination(seed);
        if (seed >= 1000) {
            substitutions = Substitutions.STANDARD; // Both fonts of a line have to use the same features.
        }
        FontFace face = new FontFile(new FontReader(RandomFont.sfnt(tables, 0))).face(0);
        List<String> texts = new ArrayList<>();
        for (String text : HarfBuzzComparisonTest.ligatureTexts(generator, face, substitutions, "dflt")) {
            if (!combinesLastParts(face, text, substitutions)) {
                texts.add(text);
            }
        }
        if (isShifted) {
            ByteBuffer cmap = ByteBuffer.wrap(tables.get("cmap"));
            for (int i = 28; i < cmap.capacity(); i += 12) {
                cmap.putInt(i, cmap.getInt(i) + SHIFT).putInt(i + 4, cmap.getInt(i + 4) + SHIFT);
            }
            // Characters without a glyph would come from the other font.
            texts = texts.stream()
                    .filter(text -> text.chars().allMatch(letter -> RandomFont.CHARACTERS.indexOf(letter) >= 0))
                    .map(text -> text.chars().map(letter -> letter + SHIFT).collect(StringBuilder::new,
                            StringBuilder::appendCodePoint, StringBuilder::append).toString()).toList();
        }
        Path path = Files.write(directory.resolve(seed + ".ttf"), RandomFont.sfnt(tables, 0));
        FontFile file = new FontFile(FontReader.open(path));
        return new Font(path, file.face(0), file.directory(0), substitutions, texts, random);
    }

    /**
     * Tells whether a ligature combines the last parts of an expanded character, but not all of them. HarfBuzz then
     * takes it for a separate glyph, so marks belong to it instead of to the first part.
     */
    private static boolean combinesLastParts(FontFace face, String text, Substitutions substitutions)
            throws FontFormatException {
        List<SubstitutedGlyph> glyphs = ResolvedRun.resolve(face.defaultInstance(), FontFallback.NONE, text,
                substitutions, "latn", "dflt").getFirst().glyphs();
        return IntStream.range(1, glyphs.size()).anyMatch(i -> glyphs.get(i).ligaturePart().ligature() != 0
                && glyphs.get(i).characters().equals(glyphs.get(i - 1).characters()));
    }

    /** Returns the peaks of a region. At least one of them is not 0. */
    private static double[] peaks(int axisCount, Random random) {
        double[] peaks = random.ints(axisCount, -2, 3).mapToDouble(peak -> peak / 2.0).toArray();
        int axis = random.nextInt(axisCount);
        peaks[axis] = peaks[axis] == 0 ? 1 : peaks[axis];
        return peaks;
    }

    /**
     * Replaces the empty glyphs by simple and composite ones with variations. Their origins are at 0 by default, as the
     * specification requires for variable fonts.
     */
    private static void addOutlines(Map<String, byte[]> tables, int axisCount, Random random) {
        int numGlyphs = ByteBuffer.wrap(tables.get("maxp")).getShort(4);
        ByteArrayOutputStream glyf = new ByteArrayOutputStream();
        ByteArrayOutputStream loca = new ByteArrayOutputStream();
        writeInt(loca, 0, 4);
        byte[][] variations = new byte[numGlyphs][];
        ByteBuffer hmtx = ByteBuffer.wrap(tables.get("hmtx"));
        for (int glyphId = 0; glyphId < numGlyphs; glyphId++) {
            int type = random.nextInt(10);
            int bearing = type == 0 ? 0 : random.nextInt(-100, 100);
            int count = 0;
            if (type > 0) {
                boolean isComposite = type < 5 && glyphId > 0;
                count = isComposite ? 1 + random.nextInt(3) : 3 + random.nextInt(5);
                writeInt(glyf, isComposite ? -1 : 1, 2);
                writeInt(glyf, bearing, 2);
                glyf.writeBytes(new byte[6]); // The other bounds do not matter.
                if (isComposite) {
                    writeComponents(glyf, glyphId, count, random);
                } else {
                    writeContour(glyf, count, random);
                }
            }
            hmtx.putShort(4 * glyphId + 2, (short) bearing);
            writeInt(loca, glyf.size(), 4);
            int pointCount = count + GlyphVariations.PHANTOM_POINTS;
            Tuple[] tuples = new Tuple[random.nextInt(4)];
            Arrays.setAll(tuples, _ -> new Tuple(GvarBuilder.EMBEDDED_PEAK | GvarBuilder.PRIVATE_POINTS,
                    peaks(axisCount, random), deltas(pointCount, random)));
            variations[glyphId] = tuples.length == 0 ? new byte[0] : GvarBuilder.glyph(null, tuples);
        }
        tables.put("glyf", glyf.toByteArray());
        tables.put("loca", loca.toByteArray());
        tables.put("head", ByteBuffer.wrap(tables.get("head").clone()).putShort(50, (short) 1).array()); // long offsets
        tables.put(GvarTable.TAG, GvarBuilder.table(axisCount, true, new double[0][], variations));
    }

    private static void writeContour(ByteArrayOutputStream glyf, int count, Random random) {
        writeInt(glyf, count - 1, 2);
        writeInt(glyf, 0, 2); // instructions
        for (int i = 0; i < count; i++) {
            glyf.write(random.nextInt(2)); // on the curve or not
        }
        for (int axis = 0; axis < 2; axis++) {
            int previous = 0;
            for (int i = 0; i < count; i++) {
                int coordinate = random.nextInt(-200, 900);
                writeInt(glyf, coordinate - previous, 2);
                previous = coordinate;
            }
        }
    }

    private static void writeComponents(ByteArrayOutputStream glyf, int glyphId, int count, Random random) {
        for (int i = 0; i < count; i++) {
            boolean isScaled = random.nextInt(3) == 0;
            int flags = 0x0003 | (i < count - 1 ? 0x0020 : 0) | (isScaled ? 0x0008 : 0)
                    | (random.nextInt(3) == 0 ? 0x0200 : 0); // for metrics
            writeInt(glyf, flags, 2);
            writeInt(glyf, random.nextInt(glyphId), 2);
            writeInt(glyf, random.nextInt(-300, 300), 2);
            writeInt(glyf, random.nextInt(-300, 300), 2);
            if (isScaled) {
                writeInt(glyf, 0x1000 * random.nextInt(-4, 7), 2); // multiples of a quarter
            }
        }
    }

    /** Packs deltas for all points. Those of the origin are smaller than those of the end of the advance width. */
    private static byte[] deltas(int pointCount, Random random) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(0);
        for (int axis = 0; axis < 2; axis++) {
            data.write(0x40 | pointCount - 1); // 16 bits each
            for (int i = 0; i < pointCount; i++) {
                writeInt(data, random.nextInt(-150, 151), 2);
            }
        }
        return data.toByteArray();
    }
}
