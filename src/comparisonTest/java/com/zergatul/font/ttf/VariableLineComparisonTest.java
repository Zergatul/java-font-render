package com.zergatul.font.ttf;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares lines of variable fonts with HarfBuzz, from the values of the axes to the positions on the canvas. In
 * contrast to {@link GposVariationComparisonTest}, HarfBuzz reads the original files and calculates the coordinates on
 * its own. All advances and offsets have to be identical.
 */
@Execution(ExecutionMode.CONCURRENT)
class VariableLineComparisonTest {

    private static final int RANDOM_POSITIONS = 6;
    private static final int MAX_NAMED_INSTANCES = 8;
    private static final double PIXELS_PER_EM = 37;

    /** The marks have no single character together with these letters, because HarfBuzz would replace them. */
    private static final List<String> TEXTS = List.of(
            "AVATAR To. Wave, LT; 1974", "office fjord affluent", "x\u0301 x\u0302\u0301 q\u0323\u0302 b\u0327\u0301",
            "\u041F\u0440\u0438\u0432\u0435\u0442, \u0393\u03B5\u03B9\u03B1", "\u6F22\u5B57\u304B\u306A AV");

    /** Texts of which each font has a part at most, so that lines consist of several runs of both. */
    private static final List<String> MIXED = List.of(
            "A\u6F22x\u6F22A", "AV\u6F22To\u5B57x\u0301", "\u6F22\u304Bx\u0302\u0301\u5B57 office",
            "To. \u6F22 Wa \u5B57\u304B AV");

    private record Font(Path file, int index, FontFace face, TableDirectory tables) {

        FontVariations variations() {
            return face.variations().orElseThrow();
        }

        /** Returns the characters that the font has. */
        String available(String text) {
            return text.codePoints().filter(codePoint -> face.glyphId(codePoint) != 0)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
        }

        List<HbShape.Glyph> shape(HbShape harfBuzz, List<Double> values, String text, Path directory) {
            return shape(harfBuzz, values, List.of(text), directory).getFirst();
        }

        List<List<HbShape.Glyph>> shape(
                HbShape harfBuzz, List<Double> values, List<String> texts, Path directory) {
            return HbShape.shape(command(harfBuzz, values), texts, directory);
        }

        List<String> command(HbShape harfBuzz, List<Double> values) {
            List<String> settings = IntStream.range(0, values.size())
                    .mapToObj(axis -> variations().axes().get(axis).tag() + "=" + values.get(axis)).toList();
            return harfBuzz.command(file, index, "en", true, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED,
                    settings);
        }

        @Override
        public String toString() {
            return file + ", face " + index;
        }
    }

    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    private Path directory;

    @Test
    void linesOfOneFont() throws IOException {
        HbShape harfBuzz = HbShape.find();
        for (Font font : fonts()) {
            KerningDiff diff = new KerningDiff(font.tables);
            List<String> texts = TEXTS.stream().map(font::available).filter(text -> !text.isBlank()).toList();
            List<List<Double>> positions = positions(font);
            int glyphs = 0;
            int different = 0;
            int attached = 0;
            for (List<Double> values : positions) {
                ScaledFont scaled = new ScaledFont(instance(font, values), PIXELS_PER_EM);
                List<List<HbShape.Glyph>> reference = font.shape(harfBuzz, values, texts, directory);
                for (int i = 0; i < texts.size(); i++) {
                    List<PairAdjustment> trace = new ArrayList<>();
                    TextLine line = layOut(scaled, FontFallback.NONE, texts.get(i), trace);
                    String report = diff.compare(texts.get(i), line, trace, reference.get(i));
                    assertEquals("", report, () -> font + " at " + values
                            + "\nTo repeat, add the text to this command: "
                            + ExternalProcess.describe(font.command(harfBuzz, values)));
                    TextLine defaults = layOut(
                            new ScaledFont(font.face, PIXELS_PER_EM), FontFallback.NONE, texts.get(i), trace);
                    for (int j = 0; j < line.glyphs().size(); j++) {
                        glyphs++;
                        attached += line.glyphs().get(j).attachment().isPresent() ? 1 : 0;
                        different += line.glyphs().get(j).advance() == defaults.glyphs().get(j).advance() ? 0 : 1;
                    }
                }
            }
            System.out.println("Compared lines of " + font + " with HarfBuzz: " + glyphs + " glyphs at "
                    + positions.size() + " positions, " + attached + " attached marks, " + different
                    + " advances that differ from the default instance");
        }
    }

    /** The primary font, its fallback and their settings are combined at random. */
    @Test
    void linesOfTwoFonts() throws IOException {
        HbShape harfBuzz = HbShape.find();
        List<Font> fonts = fonts().stream()
                .filter(font -> font.face.glyphId('x') != 0 && font.face.glyphId('A') != 0).toList();
        List<Font> han = fonts.stream().filter(font -> font.face.glyphId(0x6F22) != 0).toList();
        List<Font> latin = fonts.stream().filter(font -> font.face.glyphId(0x6F22) == 0).toList();
        Assumptions.assumeFalse(han.isEmpty() || latin.isEmpty(), "There are no variable fonts for different scripts");
        Random random = new Random(42);
        int runs = 0;
        for (Font primary : latin) {
            Font fallback = han.get(random.nextInt(han.size()));
            List<List<Double>> positions = positions(primary);
            List<List<Double>> fallbackPositions = positions(fallback);
            for (int i = 0; i < 12; i++) {
                List<Double> values = positions.get(random.nextInt(positions.size()));
                List<Double> fallbackValues = fallbackPositions.get(random.nextInt(fallbackPositions.size()));
                FontInstance instance = instance(primary, values);
                FontInstance other = instance(fallback, fallbackValues);
                for (String text : MIXED) {
                    TextLine line = layOut(new ScaledFont(instance, PIXELS_PER_EM),
                            FontFallback.ofInstances(other).with(FallbackStrategy.COMBINING_SEQUENCE), text,
                            new ArrayList<>());
                    // Only the first text has guaranteed coverage by the selected fonts.
                    if (text.equals(MIXED.getFirst())) {
                        assertEquals(List.of(instance, other, instance, other, instance),
                                line.runs().stream().map(run -> run.font().instance()).toList());
                    }
                    compareRuns(harfBuzz, line, text, primary, values, fallback, fallbackValues);
                    runs += line.runs().size();
                }
            }
        }
        System.out.println("Compared " + runs + " runs of lines with two variable fonts with HarfBuzz");
    }

    /** Shapes each run with its own font, and builds the line from the results. */
    private void compareRuns(
            HbShape harfBuzz, TextLine line, String text, Font primary, List<Double> values, Font fallback,
            List<Double> fallbackValues) throws FontFormatException {
        PlacedTextLine placed = line.place(3.25, 40.5, GlyphPositioning.UNRESTRICTED);
        double start = 0;
        PixelBounds ink = null;
        for (TextLine.Run run : line.runs()) {
            boolean isPrimary = run.font().face() == primary.face;
            Font font = isPrimary ? primary : fallback;
            FontInstance instance = instance(font, isPrimary ? values : fallbackValues); // not that of the line
            assertEquals(instance.coordinates(), run.font().instance().coordinates());
            int end = run.end() == line.glyphs().size() ? text.length() : line.glyphs().get(run.end()).textIndex();
            List<HbShape.Glyph> reference = font.shape(harfBuzz, isPrimary ? values : fallbackValues,
                    text.substring(line.glyphs().get(run.start()).textIndex(), end), directory);
            assertEquals(reference.size(), run.end() - run.start());
            double scale = PIXELS_PER_EM / font.face.unitsPerEm();
            assertEquals(start, run.x(), 1e-9);
            long pen = 0;
            for (int i = 0; i < reference.size(); i++) {
                HbShape.Glyph expected = reference.get(i);
                PlacedTextLine.PlacedGlyph actual = placed.glyphs().get(run.start() + i);
                String message = "Glyph " + (run.start() + i) + " of " + text + " in " + font;
                assertEquals(expected.id(), actual.glyph().glyphId(), message);
                assertEquals(expected.xAdvance(), actual.glyph().advance(), message);
                assertEquals(3.25 + start + scale * (pen + expected.xOffset()), actual.originX(), 1e-9, message);
                assertEquals(40.5 - scale * expected.yOffset(), actual.originY(), 1e-9, message);
                var bounds = instance.outline(expected.id()).bounds().filter(OutlineBounds::hasArea);
                if (bounds.isPresent()) {
                    PixelBounds box = GlyphPosition.unrestricted(
                            3.25 + start + scale * (pen + expected.xOffset()),
                            40.5 - scale * expected.yOffset()).place(bounds.get(), scale);
                    ink = ink == null ? box : ink.union(box);
                }
                pen += expected.xAdvance();
            }
            start += scale * pen;
        }
        assertEquals(start, line.advanceWidth(), 1e-9);
        PixelBounds actual = placed.inkBounds().orElseThrow();
        assertArrayEquals(new double[] { ink.left(), ink.top(), ink.right(), ink.bottom() },
                new double[] { actual.left(), actual.top(), actual.right(), actual.bottom() }, 1e-9);
    }

    private static TextLine layOut(ScaledFont font, FontFallback fallback, String text, List<PairAdjustment> trace)
            throws FontFormatException {
        trace.clear();
        return TextLine.layOut(font, fallback, text, Kerning.GPOS, Substitutions.STANDARD,
                MarkPositioning.GPOS_STACKED, "latn", "dflt", trace::add);
    }

    private static FontInstance instance(Font font, List<Double> values) throws FontFormatException {
        return font.face.instance(font.variations().normalize(values));
    }

    /** Returns the variable faces whose outlines the library supports and that have any of the texts. */
    private static List<Font> fonts() throws IOException {
        List<Font> fonts = new ArrayList<>();
        for (Path path : FontTools.allAvailableFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                TableDirectory tables = file.directory(i);
                if (tables.find(Cff2Table.TAG).isEmpty() || !FvarTable.hasAxes(tables)) {
                    continue;
                }
                FontFace face;
                try {
                    face = file.face(i);
                    if (!face.supportsTextLines() || face.variations().isEmpty()) {
                        continue;
                    }
                    face.variations().get().checkMapping();
                } catch (FontFormatException _) {
                    continue; // Other tests make sure that this is correct.
                }
                Font font = new Font(path, i, face, tables);
                if (TEXTS.stream().anyMatch(text -> !font.available(text).isBlank())) {
                    fonts.add(font);
                }
            }
        }
        Assumptions.assumeFalse(fonts.isEmpty(), "There are no variable CFF2 fonts with characters");
        return fonts;
    }

    /** Returns the ends of all axes, named instances and random values with up to two decimals. */
    private static List<List<Double>> positions(Font font) {
        List<VariationAxis> axes = font.variations().axes();
        List<List<Double>> positions = new ArrayList<>();
        positions.add(axes.stream().map(VariationAxis::minValue).toList());
        positions.add(axes.stream().map(VariationAxis::maxValue).toList());
        font.variations().instances().stream().limit(MAX_NAMED_INSTANCES).map(NamedInstance::values)
                .forEach(positions::add);
        Random random = new Random(1);
        for (int i = 0; i < RANDOM_POSITIONS; i++) {
            positions.add(axes.stream().map(axis -> Double.parseDouble(String.format(Locale.ROOT, "%.2f",
                    axis.minValue() + (axis.maxValue() - axis.minValue()) * random.nextDouble()))).toList());
        }
        return positions;
    }
}
