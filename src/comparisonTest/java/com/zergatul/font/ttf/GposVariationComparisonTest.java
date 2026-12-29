package com.zergatul.font.ttf;

import com.google.gson.Gson;
import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.GposPositioning.Attachment;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the variations of kerning, other adjustments and marks in {@code GPOS} with HarfBuzz and fontTools, see
 * {@link HbShape} and {@link FontTools}.
 *
 * <ul>
 * <li>HarfBuzz shapes texts at a position. Advances and offsets must match exactly. If a mark differs, repeat
 *     placement with single precision for anchor subtraction, as in HarfBuzz.
 * <li>fontTools writes the values at a position to static tables. The library reads them like those of any static font,
 *     which {@link HarfBuzzComparisonTest} covers, and has to get the same adjustments without any tolerance.
 * </ul>
 *
 * <p>Texts for HarfBuzz are also laid out as {@link TextLine}, except for TrueType fonts whose outlines vary. This has
 * to place every glyph in the same way.
 *
 * <p>Both get normalized coordinates from the library, which {@link VariationComparisonTest} compares. For real fonts,
 * HarfBuzz reads copies with other axes for this reason. They also have a character for each glyph, so that HarfBuzz
 * neither composes nor substitutes anything. Lookups that the library ignores, such as contextual ones, are empty
 * there.
 */
@Execution(ExecutionMode.CONCURRENT)
class GposVariationComparisonTest {

    private static final int GENERATED_FONTS = 150;

    /** Text as glyphs, which are the result of the substitutions. */
    private record Line(String text, List<SubstitutedGlyph> glyphs) {

        int[] glyphIds() {
            return glyphs.stream().mapToInt(SubstitutedGlyph::glyphId).toArray();
        }

        Adjustments adjust(GposPositioning positioning) throws FontFormatException {
            return positioning.adjustments(glyphIds(), new BitSet(),
                    glyphs.stream().map(SubstitutedGlyph::ligaturePart).toList(), _ -> {});
        }
    }

    /** What to apply to some lines. */
    private record Request(boolean isKerned, Substitutions substitutions, MarkPositioning marks, List<Line> lines) {}

    /** A real face with everything that it can be compared with. */
    private record Face(
            Path file, int index, TableDirectory tables, FontFace face, List<NormalizedCoordinates> positions,
            List<Request> requests) {

        @Override
        public String toString() {
            return file + ", face " + index;
        }
    }

    /** How many values differ from the default instance. */
    private static final class Counts {
        int faces;
        int positions;
        int glyphs;
        int kerning;
        int positioning;
        int baseAnchors;
        int componentAnchors;
        int stackedAnchors;
        int markAnchors;
        int singlePrecision;
        int lines;

        void add(Adjustments defaults, Adjustments varied) {
            for (int i = 0; i < varied.kerning().length; i++) {
                glyphs++;
                kerning += varied.kerning()[i].equals(defaults.kerning()[i]) ? 0 : 1;
                positioning += varied.positioning()[i].equals(defaults.positioning()[i]) ? 0 : 1;
                Attachment attachment = varied.attachments()[i];
                if (attachment == null) {
                    continue;
                }
                MarkAttachment.Anchors before = defaults.attachments()[i].anchors();
                MarkAttachment.Anchors after = attachment.anchors();
                markAnchors += after.mark().equals(before.mark()) ? 0 : 1;
                if (!after.base().equals(before.base())) {
                    if (after.component().isPresent()) {
                        componentAnchors++;
                    } else if (varied.marks().get(attachment.base())) {
                        stackedAnchors++;
                    } else {
                        baseAnchors++;
                    }
                }
            }
        }

        @Override
        public String toString() {
            return glyphs + " glyphs at " + positions + " positions of " + faces + " faces. Different from the default "
                    + "instance are the kerning of " + kerning + " glyphs, other adjustments of " + positioning
                    + ", and the anchors of " + baseAnchors + " base glyphs, " + componentAnchors + " components, "
                    + stackedAnchors + " marks below others and " + markAnchors + " attached marks"
                    + (lines == 0 ? "" : ". Lines laid out: " + lines)
                    + (singlePrecision == 0 ? "" : ". Single precision needed for " + singlePrecision + " lines");
        }
    }

    /** Fonts and exchanged data are kept if a test fails, so that the reported command can be repeated. */
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    private Path directory;

    // HarfBuzz

    /** All scalars are exact in single precision, which HarfBuzz uses, so even ties have to be rounded alike. */
    @Test
    void generatedFontsWithHarfBuzz() throws IOException {
        HbShape harfBuzz = HbShape.find();
        Counts counts = new Counts();
        for (int seed = 1; seed <= GENERATED_FONTS; seed++) {
            Random random = new Random(seed);
            int axisCount = 1 + random.nextInt(2);
            double[][] regions = new double[1 + random.nextInt(6)][];
            Arrays.setAll(regions, _ -> simpleRegion(axisCount, random));
            Path file = directory.resolve("variable-" + seed + ".ttf");
            RandomFont generator = new RandomFont(seed).withVariations(regions);
            Files.write(file, generator.ligatureMarkFont(false, true));
            FontFace face = new FontFile(FontReader.open(file)).face(0);
            Request request = generatedRequest(generator, face, seed);
            if (request.lines.isEmpty()) {
                continue;
            }
            for (int i = 0; i < 2; i++) {
                NormalizedCoordinates coordinates = coordinates(axisCount, 0x400, random);
                compare(harfBuzz, file, face, Optional.empty(), coordinates, request, counts);
                counts.positions++;
            }
            counts.faces++;
        }
        System.out.println("Compared variable positioning of generated fonts with HarfBuzz: " + counts);
        assertEquals(0, counts.singlePrecision); // The generated coordinates are exact in both precisions.
        assertCovered(counts);
        assertTrue(counts.lines > 1000, counts::toString);
    }

    @Test
    void realFontsWithHarfBuzz() throws IOException {
        HbShape harfBuzz = HbShape.find();
        List<Counts> all = new ArrayList<>();
        for (Face face : realFaces(6)) {
            Map<String, byte[]> tables = HarfBuzzComparisonTest.copyWithPrivateCharacters(face.tables,
                    face.face.numGlyphs(), "GDEF", "GPOS", "HVAR", "head", "hhea", "hmtx", "maxp");
            removeUnsupported(tables.get(LayoutTable.GPOS_TAG), face.face.gpos().orElseThrow());
            int axisCount = face.positions.getFirst().axisCount();
            tables.put("fvar", RandomFont.axes(axisCount));
            Path copy = Files.write(directory.resolve("copy-" + all.size() + ".ttf"), RandomFont.sfnt(tables, 0));
            Optional<HvarTable> hvar = tables.containsKey(HvarTable.TAG)
                    ? Optional.of(HvarTable.read(face.tables.open(HvarTable.TAG), axisCount)) : Optional.empty();
            Counts counts = new Counts();
            all.add(counts);
            for (NormalizedCoordinates coordinates : face.positions) {
                for (Request request : face.requests) {
                    compare(harfBuzz, copy, face.face, hvar, coordinates, request, counts);
                }
                counts.positions++;
            }
            counts.faces++;
            System.out.println("Compared variable positioning of " + face + " with HarfBuzz: " + counts);
        }
        // Only the generated fonts are guaranteed to contain every kind of positioning.
        assertTrue(all.stream().allMatch(counts -> counts.glyphs > 0), all::toString);
    }

    private void compare(
            HbShape harfBuzz, Path file, FontFace face, Optional<HvarTable> hvar, NormalizedCoordinates coordinates,
            Request request, Counts counts) throws FontFormatException {
        List<String> variations = IntStream.range(0, coordinates.axisCount())
                .mapToObj(axis -> RandomFont.axisTag(axis) + "=" + coordinates.value(axis)).toList();
        List<String> command = harfBuzz.command(
                file, 0, "en", request.isKerned, request.substitutions, request.marks, variations);
        List<List<HbShape.Glyph>> expected = HbShape.shape(
                command, request.lines.stream().map(Line::text).toList(), directory);
        GposPositioning varied = positioning(face, coordinates, request).orElseThrow();
        GposPositioning defaults = varied.at(GposVariations.NONE);
        Optional<RegionScalars> scalars = hvar.isPresent()
                ? Optional.of(hvar.get().scalars(coordinates)) : Optional.empty();
        // The copies do not have such outlines, which can affect advances. VariableLineComparisonTest has their lines.
        Optional<FontInstance> instance = face.outlineFormat() == FontFace.OutlineFormat.TRUETYPE
                && face.hasVaryingOutlines() ? Optional.empty() : Optional.of(face.instance(coordinates));
        for (int i = 0; i < expected.size(); i++) {
            Line line = request.lines.get(i);
            Adjustments adjustments = line.adjust(varied);
            int[] glyphIds = line.glyphIds();
            int[] advances = new int[glyphIds.length];
            for (int j = 0; j < advances.length; j++) {
                advances[j] = face.ownMetrics(glyphIds[j]).orElseThrow().advanceWidth() + (hvar.isEmpty() ? 0
                        : (int) Math.round(hvar.get().advanceWidthDelta(glyphIds[j], scalars.orElseThrow())));
            }
            List<HbShape.Glyph> actual = place(glyphIds, advances, adjustments, expected.get(i), false);
            if (instance.isPresent()) {
                assertEquals(actual, layOut(instance.get(), request, line, expected.get(i)), line.text);
                counts.lines++;
            }
            if (!actual.equals(expected.get(i))) {
                actual = place(glyphIds, advances, adjustments, expected.get(i), true);
                counts.singlePrecision++;
            }
            for (int j = 0; j < Math.max(actual.size(), expected.get(i).size()); j++) {
                HbShape.Glyph ours = j < actual.size() ? actual.get(j) : null;
                HbShape.Glyph theirs = j < expected.get(i).size() ? expected.get(i).get(j) : null;
                if (ours == null || !ours.equals(theirs)) {
                    fail("Glyph " + j + " of the text \"" + line.text + "\"\n  library   " + ours + "\n  HarfBuzz  "
                            + theirs + "\nTo repeat, add the text to this command: "
                            + ExternalProcess.describe(command));
                }
            }
            counts.add(line.adjust(defaults), adjustments);
        }
    }

    /** Lays out the glyphs of a line, whose characters can be unknown. */
    private static List<HbShape.Glyph> layOut(
            FontInstance instance, Request request, Line line, List<HbShape.Glyph> reference)
            throws FontFormatException {
        ResolvedRun run = new ResolvedRun(
                instance, request.substitutions, false, Set.of(), Set.of(), line.glyphs);
        List<TextLine.LineGlyph> glyphs = TextLine.layOutResolved(new ScaledFont(instance, 16), List.of(run),
                request.isKerned ? Kerning.GPOS : Kerning.NONE, request.substitutions, request.marks,
                "latn", "dflt", _ -> {}).glyphs();
        return IntStream.range(0, glyphs.size()).mapToObj(i -> {
            TextLine.LineGlyph glyph = glyphs.get(i);
            return new HbShape.Glyph(glyph.glyphId(), i < reference.size() ? reference.get(i).cluster() : 0,
                    Math.toIntExact(glyph.advance()), 0, glyph.xPlacement(), glyph.yPlacement());
        }).toList();
    }

    /**
     * Calculates the same values as {@link TextLine}, also for fonts whose outlines are not supported and with the
     * precision of HarfBuzz.
     */
    private static List<HbShape.Glyph> place(
            int[] glyphIds, int[] advances, Adjustments adjustments, List<HbShape.Glyph> reference,
            boolean singlePrecision) {
        List<HbShape.Glyph> glyphs = new ArrayList<>();
        long[] origins = new long[glyphIds.length];
        int[] yCorrections = new int[glyphIds.length];
        long x = 0;
        for (int i = 0; i < glyphIds.length; i++) {
            ValueRecord value = adjustments.kerning()[i].plus(adjustments.positioning()[i]);
            long xOffset = value.xPlacement();
            long yOffset = value.yPlacement();
            Attachment attachment = adjustments.attachments()[i];
            if (attachment != null) {
                MarkAttachment.Anchors anchors = attachment.anchors();
                xOffset += origins[attachment.base()] + anchors.xOffset() - x;
                yOffset += attachment.yPlacement();
                if (singlePrecision) {
                    // A difference just below a half unit can become an exact tie in HarfBuzz. Reproduce that
                    // calculation, including the effect of earlier attachments, without allowing a blanket tolerance.
                    int dx = Math.round((float) anchors.base().preciseX() - (float) anchors.mark().preciseX());
                    int dy = Math.round((float) anchors.base().preciseY() - (float) anchors.mark().preciseY());
                    xOffset += dx - anchors.xOffset();
                    yCorrections[i] = yCorrections[attachment.base()] + dy - anchors.yOffset();
                    yOffset += yCorrections[i];
                }
            }
            origins[i] = x + xOffset;
            int advance = adjustments.marks().get(i) ? 0 : advances[i] + value.xAdvance();
            int cluster = i < reference.size() ? reference.get(i).cluster() : 0; // does not depend on the position
            glyphs.add(new HbShape.Glyph(
                    glyphIds[i], cluster, advance, 0, Math.toIntExact(xOffset), Math.toIntExact(yOffset)));
            x += advance;
        }
        return glyphs;
    }

    // fontTools

    @Test
    void generatedFontsWithFontTools() throws IOException {
        FontTools.checkout();
        List<Face> faces = new ArrayList<>();
        for (int seed = 1; seed <= GENERATED_FONTS; seed++) {
            Random random = new Random(1000 + seed);
            RandomCharStrings charStrings = new RandomCharStrings(random);
            int axisCount = 1 + random.nextInt(3);
            double[][] regions = new double[1 + random.nextInt(6)][];
            Arrays.setAll(regions, _ -> charStrings.randomRegion(axisCount));
            Path file = directory.resolve("variable-" + seed + ".ttf");
            RandomFont generator = new RandomFont(seed).withVariations(regions);
            Files.write(file, generator.ligatureMarkFont(false, true));
            FontFile font = new FontFile(FontReader.open(file));
            faces.add(new Face(file, 0, font.directory(0), font.face(0),
                    List.of(coordinates(axisCount, 1, random), coordinates(axisCount, 1, random)),
                    List.of(generatedRequest(generator, font.face(0), seed))));
        }
        Counts counts = compareWithFontTools("visit", faces);
        System.out.println("Compared variable positioning of generated fonts with fontTools: " + counts);
        assertCovered(counts);
    }

    @Test
    void realFontsWithFontTools() throws IOException {
        FontTools.checkout();
        Counts counts = compareWithFontTools("merge", realFaces(1));
        System.out.println("Compared variable positioning of real fonts with fontTools: " + counts);
        assertTrue(counts.glyphs > 0, counts::toString);
    }

    /** @param mode see the script */
    private Counts compareWithFontTools(String mode, List<Face> faces) throws IOException {
        List<List<int[][]>> positions = new ArrayList<>(); // for all faces of each file, or null
        for (Face face : faces) {
            List<int[][]> all = new ArrayList<>(Collections.nCopies(
                    new FontFile(FontReader.open(face.file)).faceCount(), null));
            all.set(face.index, face.positions.stream().map(coordinates -> IntStream.range(0, coordinates.axisCount())
                    .map(coordinates::fixedValue).toArray()).toArray(int[][]::new));
            positions.add(all);
        }
        Path input = Files.writeString(directory.resolve("positions.json"), new Gson().toJson(positions));
        List<String[][]> outputs = FontTools.describe("gpos.py", mode, String[][].class,
                faces.stream().map(Face::file).toList(), directory, input.toString());
        Counts counts = new Counts();
        for (int i = 0; i < faces.size(); i++) {
            Face face = faces.get(i);
            String[] files = outputs.get(i)[face.index];
            assertEquals(face.positions.size(), files.length);
            for (int j = 0; j < files.length; j++) {
                TableDirectory tables = new FontFile(FontReader.open(Path.of(files[j]))).directory(0);
                LayoutTable gpos = LayoutTable.read(tables.open(LayoutTable.GPOS_TAG));
                Optional<GdefTable> gdef = Optional.of(GdefTable.read(tables.open(GdefTable.TAG)));
                for (Request request : face.requests) {
                    GposPositioning expected = staticPositioning(gpos, gdef, request).orElseThrow();
                    GposPositioning varied = positioning(face.face, face.positions.get(j), request).orElseThrow();
                    GposPositioning defaults = varied.at(GposVariations.NONE);
                    for (Line line : request.lines) {
                        Adjustments adjustments = line.adjust(varied);
                        assertEquals(describe(line.adjust(expected)), describe(adjustments),
                                () -> face + ", text \"" + line.text + "\"");
                        counts.add(line.adjust(defaults), adjustments);
                    }
                }
                counts.positions++;
            }
            counts.faces++;
        }
        return counts;
    }

    /**
     * Compare the fields that fontTools writes to a static font. It rounds each anchor to whole units, so the
     * accumulated placement of a chain is compared with HarfBuzz instead. Subtables may be combined or split.
     */
    private static List<String> describe(Adjustments adjustments) {
        return IntStream.range(0, adjustments.kerning().length).mapToObj(i -> {
            Attachment attachment = adjustments.attachments()[i];
            return i + ": " + adjustments.kerning()[i] + ", " + adjustments.positioning()[i]
                    + (attachment == null ? "" : ", attached to " + attachment.base() + ", "
                    + describe(attachment.anchors().base()) + ", " + describe(attachment.anchors().mark()));
        }).toList();
    }

    private static String describe(MarkAttachment.Anchor anchor) {
        return "(" + anchor.x() + ", " + anchor.y() + ")";
    }

    private static Optional<GposPositioning> staticPositioning(
            LayoutTable gpos, Optional<GdefTable> gdef, Request request) throws FontFormatException {
        Optional<GposPositioning> result = request.isKerned
                ? GposPositioning.readKerning(gpos, gdef, "latn", "dflt") : Optional.empty();
        result = GposPositioning.combine(
                result, GposPositioning.readFeatures(gpos, gdef, "latn", "dflt", request.substitutions));
        if (request.marks != MarkPositioning.NONE) {
            result = GposPositioning.combine(result, GposPositioning.readMarks(gpos, gdef, "latn", "dflt"));
            result = GposPositioning.combine(
                    result, GposPositioning.readLigatureMarks(gpos, gdef, "latn", "dflt", false));
            Optional<GposPositioning> stacked = GposPositioning.readStackedMarks(gpos, gdef, "latn", "dflt");
            if (stacked.isPresent()) {
                result = GposPositioning.combine(result, stacked);
                result = GposPositioning.combine(
                        result, GposPositioning.readLigatureMarks(gpos, gdef, "latn", "dflt", true));
            }
        }
        return result;
    }

    // Library

    /** Uses the instance of a face unless its TrueType outlines vary, and only the values otherwise. */
    private static Optional<GposPositioning> positioning(
            FontFace face, NormalizedCoordinates coordinates, Request request) throws FontFormatException {
        boolean hasStacks = request.marks == MarkPositioning.GPOS_STACKED;
        List<Optional<GposPositioning>> parts = new ArrayList<>();
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE || !face.hasVaryingOutlines()) {
            FontInstance instance = face.instance(coordinates);
            parts.add(request.isKerned ? instance.gposKerning("latn", "dflt") : Optional.empty());
            parts.add(instance.gposPositioning("latn", "dflt", request.substitutions));
            parts.add(hasStacks ? instance.gposMarks("latn", "dflt") : Optional.empty());
            parts.add(hasStacks ? instance.gposStackedMarks("latn", "dflt") : Optional.empty());
        } else {
            GposVariations variations = face.gposVariations(coordinates);
            parts.add(request.isKerned ? face.gposKerning("latn", "dflt") : Optional.empty());
            parts.add(face.gposPositioning("latn", "dflt", request.substitutions));
            parts.add(hasStacks ? face.gposMarks("latn", "dflt") : Optional.empty());
            parts.add(hasStacks ? face.gposStackedMarks("latn", "dflt") : Optional.empty());
            parts.replaceAll(part -> part.map(positioning -> positioning.at(variations)));
        }
        return parts.stream().reduce(Optional.empty(), GposPositioning::combine);
    }

    // Generated fonts

    private static Request generatedRequest(RandomFont generator, FontFace face, long seed)
            throws FontFormatException {
        assertEquals(Optional.empty(), face.gposVariationProblem());
        Substitutions substitutions = HarfBuzzComparisonTest.positioningCombination(seed);
        List<Line> lines = new ArrayList<>();
        for (String text : HarfBuzzComparisonTest.ligatureTexts(generator, face, substitutions, "dflt")) {
            List<SubstitutedGlyph> glyphs = ResolvedRun.resolve(
                    face.defaultInstance(), FontFallback.NONE, text, substitutions, "latn", "dflt").getFirst().glyphs();
            // The parts of an expanded character would need more information than there is in a line.
            if (glyphs.stream().noneMatch(SubstitutedGlyph::isExpanded)) {
                lines.add(new Line(text, glyphs));
            }
        }
        return new Request(true, substitutions, MarkPositioning.GPOS_STACKED, lines);
    }

    /** Creates a region whose scalars are multiples of 1/16 for each axis at positions that are such multiples. */
    private static double[] simpleRegion(int axisCount, Random random) {
        double[] region = new double[3 * axisCount];
        for (int i = 0; i < region.length; i += 3) {
            double[] axis = switch (random.nextInt(6)) {
                case 0, 1 -> new double[] { 0, 1, 1 };
                case 2 -> new double[] { -1, -1, 0 };
                case 3 -> new double[] { 0, 0.5, 1 };
                case 4 -> new double[] { -1, -0.5, -0.25 };
                default -> new double[3]; // applies everywhere
            };
            System.arraycopy(axis, 0, region, i, 3);
        }
        return region;
    }

    /** Returns random coordinates other than the default ones, which are multiples of a 2.14 number. */
    private static NormalizedCoordinates coordinates(int axisCount, int step, Random random) {
        int limit = NormalizedCoordinates.ONE / step;
        int[] values = new int[axisCount];
        while (Arrays.stream(values).allMatch(value -> value == 0)) {
            Arrays.setAll(values, _ -> random.nextInt(8) == 0
                    ? NormalizedCoordinates.ONE * (random.nextBoolean() ? 1 : -1)
                    : step * random.nextInt(-limit, limit + 1));
        }
        return new NormalizedCoordinates(values);
    }

    /** Without this, a change of the generator could silently make the comparison worthless. */
    private static void assertCovered(Counts counts) {
        for (int count : new int[] { counts.kerning, counts.positioning, counts.baseAnchors, counts.componentAnchors,
                counts.stackedAnchors, counts.markAnchors }) {
            assertTrue(count >= 500, counts::toString);
        }
    }

    // Real fonts

    /**
     * Returns the variable faces with variations in {@code GPOS} that the library can compare, or skips the test if
     * there are none.
     *
     * @param randomCount number of random positions, in addition to both ends of all axes together
     */
    private static List<Face> realFaces(int randomCount) throws IOException {
        List<Face> faces = new ArrayList<>();
        for (Path path : FontTools.allAvailableFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                TableDirectory tables = file.directory(i);
                if (!FvarTable.hasAxes(tables) || tables.find(LayoutTable.GPOS_TAG).isEmpty()) {
                    continue;
                }
                FontFace face;
                try {
                    face = file.face(i);
                    if (face.variations().isEmpty()) {
                        continue;
                    }
                    face.variations().get().checkMapping();
                } catch (FontFormatException _) {
                    continue; // Other tests make sure that this is correct.
                }
                if (!face.hasVaryingPositioning()) {
                    assertEquals(Optional.empty(), face.gposVariationProblem(), path::toString);
                    continue;
                }
                List<Request> requests = requests(tables, face);
                List<NormalizedCoordinates> positions = positions(face, randomCount);
                if (requests.isEmpty() || positions.isEmpty()) {
                    System.out.println("Not comparable: " + path + ", face " + i);
                } else {
                    faces.add(new Face(path, i, tables, face, positions, requests));
                }
            }
        }
        Assumptions.assumeFalse(faces.isEmpty(), "There are no fonts with variations of glyph positioning");
        return faces;
    }

    private static List<NormalizedCoordinates> positions(FontFace face, int randomCount) throws FontFormatException {
        FontVariations variations = face.variations().orElseThrow();
        List<List<Double>> settings = new ArrayList<>();
        settings.add(variations.axes().stream().map(VariationAxis::minValue).toList());
        settings.add(variations.axes().stream().map(VariationAxis::maxValue).toList());
        Random random = new Random(42);
        for (int i = 0; i < randomCount; i++) {
            settings.add(variations.axes().stream().map(axis -> axis.minValue()
                    + (axis.maxValue() - axis.minValue()) * random.nextDouble()).toList());
        }
        List<NormalizedCoordinates> positions = new ArrayList<>();
        for (List<Double> values : settings) {
            NormalizedCoordinates coordinates = variations.normalize(values);
            if (!coordinates.isDefault()) {
                positions.add(coordinates);
            }
        }
        return positions;
    }

    /** Creates texts for the kerning and the marks, unless the font has something for them that is not supported. */
    private static List<Request> requests(TableDirectory tables, FontFace face) throws FontFormatException {
        LayoutTable gpos = face.gpos().orElseThrow();
        Optional<LayoutTable.LanguageSystem> system = gpos.languageSystem("latn", "dflt");
        if (system.isEmpty() || !system.get().requiredLookupIndexes().isEmpty()) {
            return List.of();
        }
        BitSet kerning = system.get().lookupIndexes("kern");
        // HarfBuzz would also use attachments in this feature.
        boolean isKerned = face.gposKerning("latn", "dflt").isPresent()
                && Collections.disjoint(HarfBuzzComparisonTest.lookupTypes(gpos, kerning), Set.of(4, 5, 6));
        List<Request> requests = new ArrayList<>();
        if (isKerned) {
            requests.add(new Request(
                    true, Substitutions.NONE, MarkPositioning.NONE, lines(kernedTexts(tables, face))));
        }
        if (face.gposMarks("latn", "dflt").isPresent() && face.gposStackedMarks("latn", "dflt").isPresent()) {
            for (List<String> texts : List.of(HarfBuzzComparisonTest.markedGlyphs(tables, face),
                    HarfBuzzComparisonTest.stackedGlyphs(tables, face))) {
                List<String> selected = new ArrayList<>(texts);
                Collections.shuffle(selected, new Random(1));
                requests.add(new Request(isKerned, Substitutions.NONE, MarkPositioning.GPOS_STACKED,
                        lines(selected.subList(0, Math.min(40, selected.size())))));
            }
        }
        return requests.stream().filter(request -> !request.lines.isEmpty()).toList();
    }

    /** Removes the subtables of lookups with unsupported types and the variations of features from a table. */
    private static void removeUnsupported(byte[] data, LayoutTable gpos) throws FontFormatException {
        ByteBuffer table = ByteBuffer.wrap(data);
        table.putShort(2, (short) 0); // version 1.0
        int lookups = Short.toUnsignedInt(table.getShort(8));
        for (int i = 0; i < Short.toUnsignedInt(table.getShort(lookups)); i++) {
            BitSet index = new BitSet();
            index.set(i);
            if (!Set.of(1, 2, 4, 5, 6).containsAll(HarfBuzzComparisonTest.lookupTypes(gpos, index))) {
                table.putShort(lookups + Short.toUnsignedInt(table.getShort(lookups + 2 + 2 * i)) + 4, (short) 0);
            }
        }
    }

    /** Creates texts of letters, digits, punctuation and kana, and of any glyphs that are not marks. */
    private static List<String> kernedTexts(TableDirectory tables, FontFace face) throws FontFormatException {
        GdefTable gdef = GdefTable.read(tables.open(GdefTable.TAG));
        List<Integer> all = IntStream.range(1, Math.min(face.numGlyphs(), 0xFFFE))
                .filter(glyph -> gdef.classOf(glyph) != GdefTable.MARK).boxed().toList();
        List<List<Integer>> alphabets = new ArrayList<>(List.of(all));
        for (int[] range : new int[][] { { '!', '~' }, { 0xC0, 0x17F }, { 0x391, 0x3C9 }, { 0x410, 0x44F },
                { 0x3041, 0x30FF } }) {
            alphabets.add(IntStream.rangeClosed(range[0], range[1]).map(face::glyphId)
                    .filter(glyph -> glyph != 0 && gdef.classOf(glyph) != GdefTable.MARK).boxed().toList());
        }
        Random random = new Random(1);
        List<String> texts = new ArrayList<>();
        for (List<Integer> alphabet : alphabets) {
            for (int i = 0; i < 20 && !alphabet.isEmpty(); i++) {
                StringBuilder text = new StringBuilder();
                random.ints(200, 0, alphabet.size()).forEach(
                        index -> text.appendCodePoint(HarfBuzzComparisonTest.FIRST_PRIVATE + alphabet.get(index)));
                texts.add(text.toString());
            }
        }
        return texts;
    }

    private static List<Line> lines(List<String> texts) {
        return texts.stream().map(text -> new Line(text, text.codePoints().mapToObj(codePoint -> new SubstitutedGlyph(
                codePoint - HarfBuzzComparisonTest.FIRST_PRIVATE, List.of(), false, LigaturePart.NONE)).toList()))
                .toList();
    }
}
