package com.zergatul.font.ttf;

import com.zergatul.font.ttf.RandomFont.ContextPart;
import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the kerning, substitutions and other positions of lines with HarfBuzz, see {@link KerningDiff}. The
 * generated fonts cover what the library supports. The installed ones show whether this is enough for real fonts, using
 * characters that need no other shaping.
 */
@Execution(ExecutionMode.CONCURRENT)
class HarfBuzzComparisonTest {

    /** Fonts with different sources and formats of kerning. Those that are not installed are skipped. */
    private static final List<String> REPRESENTATIVE_FONTS = List.of(
            "arial.ttf", "arialbd.ttf", "bahnschrift.ttf", "calibri.ttf", "calibril.ttf", "cambria.ttc", "comic.ttf",
            "constan.ttf", "ebrima.ttf", "framd.ttf", "gadugi.ttf", "georgiai.ttf", "msyh.ttc", "segoeprb.ttf",
            "segoeui.ttf", "segoeuii.ttf", "SitkaVF.ttf", "times.ttf", "verdana.ttf", "YuGothR.ttc");

    /**
     * Fonts with optional features, where some have only a part of them. The digits of Candara, Constantia and Georgia
     * are old-style by default. Palatino has alternates for proportional digits.
     */
    private static final List<String> FEATURE_FONTS = List.of(
            "Candara.ttf", "Gabriola.ttf", "SegUIVar.ttf", "SitkaVF.ttf", "arial.ttf", "bahnschrift.ttf", "calibri.ttf",
            "calibriz.ttf", "cambria.ttc", "comic.ttf", "consola.ttf", "constan.ttf", "corbel.ttf", "georgia.ttf",
            "impact.ttf", "pala.ttf", "palab.ttf", "palabi.ttf", "palai.ttf", "segoeui.ttf", "times.ttf",
            "trebuc.ttf", "verdana.ttf", "YuGothR.ttc");

    private static final Substitutions DISCRETIONARY = Substitutions.NONE.withDiscretionaryLigatures(true);
    private static final Substitutions TABULAR = Substitutions.NONE.with(FigureSpacing.TABULAR);
    private static final Substitutions LOWERCASE_SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);
    private static final Substitutions UPPERCASE_SMALL_CAPS = Substitutions.NONE.withUppercaseSmallCaps(true);
    private static final Substitutions PROPORTIONAL = Substitutions.NONE.with(FigureSpacing.PROPORTIONAL);

    /** Every feature on its own, except for the standard ligatures, and in combination with others. */
    private static final List<Substitutions> COMBINATIONS = List.of(
            DISCRETIONARY, TABULAR, PROPORTIONAL, Substitutions.NONE.with(FigureStyle.LINING),
            Substitutions.NONE.with(FigureStyle.OLD_STYLE), TABULAR.with(FigureStyle.LINING),
            PROPORTIONAL.with(FigureStyle.OLD_STYLE), DISCRETIONARY.withStandardLigatures(true),
            new Substitutions(true, true, FigureSpacing.TABULAR, FigureStyle.OLD_STYLE),
            new Substitutions(true, false, FigureSpacing.PROPORTIONAL, FigureStyle.LINING),
            LOWERCASE_SMALL_CAPS, UPPERCASE_SMALL_CAPS, LOWERCASE_SMALL_CAPS.withUppercaseSmallCaps(true),
            new Substitutions(true, true, FigureSpacing.PROPORTIONAL, FigureStyle.OLD_STYLE, true, true));

    /** Features of the kerning that the generated fonts have to cover. */
    private enum Case {
        GLYPH_PAIR, CLASS_PAIR, EXTENSION, RIGHT_VALUE, PLACEMENT, SKIPPED_GLYPH, HIDDEN_BY_ZERO, SEVERAL_LOOKUPS
    }

    /** The same for substitutions. */
    private enum SubstitutionCase {
        SINGLE, LIGATURE, LONG_LIGATURE, SKIPPED_GLYPH, SKIPPED_BY_SEVERAL, KERNED_LIGATURE
    }

    private static HbShape harfBuzz;

    /** Fonts and exchanged data are kept if a test fails, so that the reported command can be repeated. */
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    private Path directory;

    @BeforeAll
    static void findHarfBuzz(@TempDir Path directory) {
        harfBuzz = HbShape.find();
        System.out.println("Comparing with " + harfBuzz.version(directory) + ", " + harfBuzz.executable());
    }

    // Generated fonts

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 40);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void generatedPairAdjustments(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("gpos-" + seed + ".ttc"), random.gposCollection(3));
        FontFile font = new FontFile(FontReader.open(file));
        List<String> texts = texts(random);
        for (int face = 0; face < 3; face++) {
            Comparison comparison = new Comparison(file, font, face);
            comparison.compare(texts, Kerning.NONE, "en", LayoutTable.DEFAULT_LANGUAGE);
            comparison.compare(texts, Kerning.GPOS, "en", LayoutTable.DEFAULT_LANGUAGE);
            comparison.compare(texts, Kerning.AUTO, "de", "DEU ");
        }
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6 })
    void generatedLegacyPairs(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("kern-" + seed + ".ttf"), random.legacyFont());
        List<String> texts = texts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        comparison.compare(texts, Kerning.NONE, "en", LayoutTable.DEFAULT_LANGUAGE);
        assertTrue(comparison.compare(texts, Kerning.AUTO, "en", LayoutTable.DEFAULT_LANGUAGE) > 0);
        assertEquals(Kerning.LEGACY, comparison.used);
    }

    static LongStream substitutionSeeds() {
        return LongStream.rangeClosed(1, 300);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("substitutionSeeds")
    void generatedSubstitutions(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("gsub-" + seed + ".ttf"), random.gsubFont());
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        comparison.compare(texts, Kerning.NONE, Substitutions.STANDARD, "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.GPOS, Substitutions.STANDARD, "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.AUTO, Substitutions.STANDARD, "de", "DEU ");
        comparison.compare(texts, Kerning.AUTO, Substitutions.NONE, "de", "DEU "); // has no required feature
    }

    @Test
    void generatedFontsCoverAllSubstitutions() throws IOException {
        Set<SubstitutionCase> covered = EnumSet.noneOf(SubstitutionCase.class);
        for (long seed : substitutionSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace face = new FontFile(new FontReader(random.gsubFont())).face(0);
            for (String text : commonTexts(random)) {
                TextLine line = TextLine.layOut(new ScaledFont(face, 16), FontFallback.NONE, text, Kerning.GPOS,
                        Substitutions.STANDARD, "latn", "dflt", _ -> {});
                line.glyphs().forEach(glyph -> addCases(glyph, covered));
            }
        }
        assertEquals(EnumSet.allOf(SubstitutionCase.class), covered);
    }

    static LongStream contextSeeds() {
        return LongStream.rangeClosed(1, 400);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("contextSeeds")
    void generatedContexts(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("context-" + seed + ".ttf"), random.contextualFont(Set.of()));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        comparison.compare(texts, Kerning.GPOS, Substitutions.STANDARD, "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.NONE, Substitutions.STANDARD, "de", "DEU ");
    }

    /** Leaves out one part of the contextual lookups after the other. Each of them has to matter for some fonts. */
    @Test
    void generatedFontsCoverAllPartsOfContexts() throws IOException {
        for (ContextPart part : ContextPart.values()) {
            int affected = 0;
            for (long seed : contextSeeds().toArray()) {
                RandomFont random = new RandomFont(seed);
                FontFace complete = new FontFile(new FontReader(random.contextualFont(Set.of()))).face(0);
                List<String> texts = commonTexts(random);
                FontFace reduced = new FontFile(new FontReader(
                        new RandomFont(seed).contextualFont(Set.of(part)))).face(0);
                for (String text : texts) {
                    if (!glyphs(complete, text).equals(glyphs(reduced, text))) {
                        affected++;
                        break;
                    }
                }
            }
            assertTrue(affected >= 10, part + " matters only for " + affected + " fonts");
        }
    }

    static LongStream featureSeeds() {
        return LongStream.rangeClosed(1, 250);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("featureSeeds")
    void generatedFeatures(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("features-" + seed + ".ttf"), random.featureFont(true));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        // Two of all 36 combinations for each font, including those without any substitutions
        int index = (int) (2 * seed);
        comparison.compare(texts, Kerning.GPOS, combination(index), "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.NONE, combination(index + 1), "de", "DEU ");
    }

    private static Substitutions combination(int index) {
        return new Substitutions((index & 1) != 0, (index & 2) != 0,
                FigureSpacing.values()[index / 4 % 3], FigureStyle.values()[index / 12 % 3]);
    }

    /** Every combination has to occur, every feature has to change some texts, and so do the alternates. */
    @Test
    void generatedFontsCoverAllFeatures() throws IOException {
        assertEquals(36, IntStream.range(0, 36).mapToObj(HarfBuzzComparisonTest::combination).distinct().count());
        Map<String, Integer> effective = new TreeMap<>();
        int affectedByAlternates = 0;
        for (long seed : featureSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace complete = new FontFile(new FontReader(random.featureFont(true))).face(0);
            List<String> texts = commonTexts(random);
            FontFace reduced = new FontFile(new FontReader(new RandomFont(seed).featureFont(false))).face(0);
            Substitutions requested = combination((int) (2 * seed));
            Set<String> features = new TreeSet<>();
            boolean isAffected = false;
            for (String text : texts) {
                ResolvedRun.resolve(complete, FontFallback.NONE, text, requested, "latn", "dflt")
                        .forEach(run -> features.addAll(run.effectiveFeatures()));
                isAffected |= !glyphs(complete, text, requested).equals(glyphs(reduced, text, requested));
            }
            features.forEach(feature -> effective.merge(feature, 1, Integer::sum));
            affectedByAlternates += isAffected ? 1 : 0;
        }
        // Even indices never have the standard ligatures. The other line of each font has them.
        assertEquals(Set.of("dlig", "lnum", "onum", "pnum", "tnum"), effective.keySet());
        assertTrue(effective.values().stream().allMatch(count -> count >= 20), effective.toString());
        assertTrue(affectedByAlternates >= 50, "alternates matter only for " + affectedByAlternates + " fonts");
    }

    static LongStream expansionSeeds() {
        return LongStream.rangeClosed(1, 300);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("expansionSeeds")
    void generatedExpansions(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("expansions-" + seed + ".ttf"), random.expansionFont(true, true));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        comparison.compare(texts, Kerning.GPOS, smallCapsCombination(seed), "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.NONE, smallCapsCombination(seed + 1), "de", "DEU ");
    }

    /** Expansions have to matter in both places, and their results have to be used by ligatures and kerning. */
    @Test
    void generatedFontsCoverAllExpansions() throws IOException {
        assertEquals(144, LongStream.range(0, 144).mapToObj(HarfBuzzComparisonTest::smallCapsCombination)
                .distinct().count());
        Map<String, Integer> fonts = new TreeMap<>();
        for (long seed : expansionSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace complete = new FontFile(new FontReader(random.expansionFont(true, true))).face(0);
            List<String> texts = commonTexts(random);
            FontFace onlyNested = new FontFile(new FontReader(
                    new RandomFont(seed).expansionFont(false, true))).face(0);
            FontFace notNested = new FontFile(new FontReader(
                    new RandomFont(seed).expansionFont(true, false))).face(0);
            Substitutions requested = smallCapsCombination(seed);
            Set<String> found = new TreeSet<>();
            for (String text : texts) {
                List<Integer> glyphs = glyphs(complete, text, requested);
                if (!glyphs.equals(glyphs(onlyNested, text, requested))) {
                    found.add("lookup");
                }
                if (!glyphs.equals(glyphs(notNested, text, requested))) {
                    found.add("nested lookup");
                }
                ResolvedRun.resolve(complete, FontFallback.NONE, text, requested, "latn", "dflt")
                        .forEach(run -> found.addAll(run.effectiveFeatures()));
                for (TextLine.LineGlyph glyph : TextLine.layOut(
                        new ScaledFont(complete, 16), text, Kerning.GPOS, requested).glyphs()) {
                    if (glyph.isExpanded()) {
                        found.add("expanded");
                        found.add(glyph.isLigature() ? "ligature" : "single character");
                        found.add(glyph.kerning() != 0 ? "kerned" : "not kerned");
                    }
                }
            }
            found.forEach(name -> fonts.merge(name, 1, Integer::sum));
        }
        for (String name : List.of(
                "lookup", "nested lookup", "expanded", "ligature", "single character", "kerned", "smcp", "c2sc")) {
            assertTrue(fonts.getOrDefault(name, 0) >= 30, name + " in " + fonts);
        }
    }

    static LongStream positioningSeeds() {
        return LongStream.rangeClosed(1, 300);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("positioningSeeds")
    void generatedPositions(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("positions-" + seed + ".ttf"), random.positioningFont(true, false));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        Substitutions substitutions = positioningCombination(seed);
        comparison.compare(texts, Kerning.NONE, substitutions, "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.AUTO, substitutions, "en", LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.GPOS, positioningCombination(seed + 1), "de", "DEU ");
        // Without substitutions, only the kerning applies, which can also have single adjustments.
        comparison.compare(texts, Kerning.GPOS, Substitutions.NONE, "de", "DEU ");
    }

    /** The features in GPOS neither replace the {@code kern} table nor depend on it. */
    @ParameterizedTest(name = "seed {0}")
    @MethodSource("positioningSeeds")
    void generatedPositionsWithLegacyKerning(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(
                directory.resolve("legacy-positions-" + seed + ".ttf"), random.positioningFont(true, true));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        for (Kerning kerning : List.of(Kerning.AUTO, Kerning.LEGACY)) {
            comparison.compare(texts, kerning, positioningCombination(seed), "en", LayoutTable.DEFAULT_LANGUAGE);
            assertEquals(Kerning.LEGACY, comparison.used);
        }
        // HarfBuzz cannot restrict the kerning to GPOS, which this font does not have.
        comparison.compare(texts, Kerning.NONE, positioningCombination(seed + 1), "de", "DEU ");
        assertEquals(Kerning.NONE, comparison.used);
    }

    /** Every feature has to position glyphs in some fonts, in all combinations with substitutions and kerning. */
    @Test
    void generatedFontsCoverAllPositions() throws IOException {
        Map<String, Integer> fonts = new TreeMap<>();
        for (long seed : positioningSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace complete = new FontFile(new FontReader(random.positioningFont(true, false))).face(0);
            List<String> texts = commonTexts(random);
            FontFace withoutSingles = new FontFile(new FontReader(
                    new RandomFont(seed).positioningFont(false, false))).face(0);
            Substitutions requested = positioningCombination(seed);
            Set<String> found = new TreeSet<>();
            for (String text : texts) {
                TextLine line = TextLine.layOut(new ScaledFont(complete, 16), text, Kerning.GPOS, requested);
                TextLine reduced = TextLine.layOut(new ScaledFont(withoutSingles, 16), text, Kerning.GPOS, requested);
                for (int i = 0; i < line.glyphs().size(); i++) {
                    TextLine.LineGlyph glyph = line.glyphs().get(i);
                    if (glyph.positioning().equals(ValueRecord.ZERO)) {
                        continue;
                    }
                    found.add(glyph.isSubstituted() ? "substituted" : "not substituted");
                    found.add(glyph.kerning() != 0 ? "kerned" : "not kerned");
                    if (!glyph.positioning().equals(reduced.glyphs().get(i).positioning())) {
                        found.add("single adjustment");
                    }
                    if (!reduced.glyphs().get(i).positioning().equals(ValueRecord.ZERO)) {
                        found.add("pair adjustment");
                    }
                }
                for (int i = 0; i < line.runs().size(); i++) {
                    Set<String> effective = line.runs().get(i).effectivePositioning();
                    found.addAll(effective);
                }
            }
            found.forEach(name -> fonts.merge(name, 1, Integer::sum));
        }
        for (String name : Stream.concat(
                Stream.concat(RandomFont.FEATURES.stream(), RandomFont.SMALL_CAPS.stream()),
                Stream.of("substituted", "not substituted", "kerned", "not kerned", "single adjustment",
                        "pair adjustment")).toList()) {
            assertTrue(fonts.getOrDefault(name, 0) >= 30, name + " in " + fonts);
        }
    }

    /** Goes through all combinations except for the one without any feature, which leaves out the required one. */
    private static Substitutions positioningCombination(long index) {
        return smallCapsCombination(1 + index % 143);
    }

    /** Goes through all 144 combinations, where the small capitals change with every step. */
    private static Substitutions smallCapsCombination(long index) {
        return combination((int) (index / 4 % 36)).withLowercaseSmallCaps((index & 1) != 0)
                .withUppercaseSmallCaps((index & 2) != 0);
    }

    private static List<Integer> glyphs(FontFace face, String text) throws FontFormatException {
        return glyphs(face, text, Substitutions.STANDARD);
    }

    private static List<Integer> glyphs(FontFace face, String text, Substitutions substitutions)
            throws FontFormatException {
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), text, Kerning.NONE, substitutions);
        assertTrue(line.runs().stream().noneMatch(TextLine.Run::substitutionLimitReached));
        return line.glyphs().stream().map(TextLine.LineGlyph::glyphId).toList();
    }

    private static void addCases(TextLine.LineGlyph glyph, Set<SubstitutionCase> covered) {
        List<ResolvedGlyph> characters = glyph.characters();
        if (!glyph.isLigature()) {
            if (glyph.isSubstituted()) {
                covered.add(SubstitutionCase.SINGLE);
            }
            return;
        }
        covered.add(SubstitutionCase.LIGATURE);
        if (characters.size() > 4) {
            covered.add(SubstitutionCase.LONG_LIGATURE); // takes several lookups
        }
        if (glyph.kerning() != 0) {
            covered.add(SubstitutionCase.KERNED_LIGATURE);
        }
        int gaps = 0;
        for (int i = 1; i < characters.size(); i++) {
            if (characters.get(i).textIndex() > characters.get(i - 1).textEnd()) {
                gaps++;
            }
        }
        if (gaps > 0) {
            covered.add(gaps == 1 ? SubstitutionCase.SKIPPED_GLYPH : SubstitutionCase.SKIPPED_BY_SEVERAL);
        }
    }

    private static List<String> commonTexts(RandomFont random) {
        return Stream.generate(() -> random.commonText(60)).limit(12).toList();
    }

    /** Without this, a change of the generator could silently make the comparison worthless. */
    @Test
    void generatedFontsCoverAllCases() throws IOException {
        Set<Case> covered = EnumSet.noneOf(Case.class);
        for (long seed : seeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace face = new FontFile(new FontReader(random.gposCollection(1))).face(0);
            for (String text : texts(random)) {
                List<PairAdjustment> trace = new ArrayList<>();
                TextLine.layOut(new ScaledFont(face, 16), text, Kerning.GPOS, "latn", "dflt", trace::add);
                trace.forEach(pair -> addCases(pair, trace, covered));
            }
        }
        assertEquals(EnumSet.allOf(Case.class), covered);
    }

    private static void addCases(PairAdjustment pair, List<PairAdjustment> trace, Set<Case> covered) {
        PairAdjustment.GposSource source = (PairAdjustment.GposSource) pair.source();
        ValueRecord left = pair.leftValue();
        ValueRecord right = pair.rightValue().orElse(ValueRecord.ZERO);
        boolean isZero = left.equals(ValueRecord.ZERO) && right.equals(ValueRecord.ZERO);
        covered.add(isZero ? Case.HIDDEN_BY_ZERO : source.classes().isPresent() ? Case.CLASS_PAIR : Case.GLYPH_PAIR);
        if (source.isExtension()) {
            covered.add(Case.EXTENSION);
        }
        if (right.xAdvance() != 0) {
            covered.add(Case.RIGHT_VALUE);
        }
        if (left.xPlacement() != 0 && left.yPlacement() != 0) {
            covered.add(Case.PLACEMENT);
        }
        if (pair.right() > pair.left() + 1) {
            covered.add(Case.SKIPPED_GLYPH);
        }
        if (trace.stream().anyMatch(other -> other != pair && other.left() == pair.left()
                && other.right() == pair.right())) {
            covered.add(Case.SEVERAL_LOOKUPS);
        }
    }

    private static List<String> texts(RandomFont random) {
        List<String> texts = new ArrayList<>(List.of("", "A", "?"));
        for (int i = 0; i < 12; i++) {
            texts.add(random.text(80));
        }
        return texts;
    }

    // Installed fonts

    static List<Path> installedFonts() throws IOException {
        return installedFonts(REPRESENTATIVE_FONTS);
    }

    static List<Path> featureFonts() throws IOException {
        return installedFonts(FEATURE_FONTS);
    }

    /** Returns all fonts of a custom directory instead if there is one. */
    private static List<Path> installedFonts(List<String> names) throws IOException {
        String custom = System.getProperty("comparisonFonts");
        if (custom != null) {
            try (Stream<Path> files = Files.list(Path.of(custom))) {
                List<Path> fonts = files.filter(Files::isRegularFile).sorted()
                        .filter(file -> file.toString().toLowerCase(Locale.ROOT).matches(".*\\.tt[fc]")).toList();
                assertFalse(fonts.isEmpty(), "There are no .ttf or .ttc files in " + custom);
                return fonts;
            }
        }
        Path windows = Path.of(Optional.ofNullable(System.getenv("SystemRoot")).orElse("C:\\Windows"), "Fonts");
        return names.stream().map(windows::resolve).toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("installedFonts")
    void installedFont(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (!face.hasCharacterMap() || face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
                continue;
            }
            List<String> texts = pairsOfCharacters(face);
            if (texts.isEmpty()) {
                continue;
            }
            Comparison comparison = new Comparison(file, font, i);
            // HarfBuzz has no data for the language "en" other than the system "ENG ", which few fonts have.
            comparison.compare(texts, Kerning.NONE, "en", "ENG ");
            comparison.compare(texts, Kerning.AUTO, "en", "ENG ");
            if (hasOnlySupportedLookups(font.directory(i), Substitutions.STANDARD)) {
                comparison.compare(texts, Kerning.AUTO, Substitutions.STANDARD, "en", "ENG ");
                List<String> words = words(face);
                if (!words.isEmpty()) {
                    comparison.compare(words, Kerning.AUTO, Substitutions.STANDARD, "en", "ENG ");
                }
            }
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face maps any of the test characters");
    }

    /** Cambria has no ligature here, but another f before "i". It comes from a lookup that no feature uses. */
    @Test
    void cambriaReplacesGlyphsInContext() throws IOException {
        Path file = installedFonts().stream().filter(path -> path.endsWith("cambria.ttc")).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), "Cambria is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        assertTrue(hasOnlySupportedLookups(font.directory(0), Substitutions.STANDARD));
        List<TextLine.LineGlyph> glyphs = TextLine.layOut(
                new ScaledFont(font.face(0), 16), "office", Kerning.NONE, Substitutions.STANDARD).glyphs();
        assertEquals(List.of(0, 1, 2, 3, 4, 5), glyphs.stream().map(TextLine.LineGlyph::textIndex).toList());
        assertEquals(List.of(false, false, true, false, false, false),
                glyphs.stream().map(TextLine.LineGlyph::isSubstituted).toList());
        new Comparison(file, font, 0).compare(
                List.of("office", "fi", "of fi", "iffif"), Kerning.AUTO, Substitutions.STANDARD, "en", "ENG ");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("featureFonts")
    void installedFeatures(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
                continue;
            }
            List<String> texts = new ArrayList<>(pairsOfCharacters(characters(
                    face, "0123456789 ,./:%+-HP".codePoints())));
            texts.addAll(words(face));
            Stream.of("HP 1,234/5,678  +90%", "Action first star, ctst; Thanks Quick")
                    .filter(text -> hasCharacters(face, text)).forEach(texts::add);
            texts.addAll(letters(face));
            if (texts.isEmpty()) {
                continue;
            }
            Comparison comparison = new Comparison(file, font, i);
            for (Substitutions substitutions : COMBINATIONS) {
                if (hasOnlySupportedLookups(font.directory(i), substitutions)) {
                    for (Kerning kerning : List.of(Kerning.AUTO, Kerning.NONE)) {
                        comparison.compare(texts, kerning, substitutions, "en", "ENG ");
                    }
                    compared = true;
                }
            }
        }
        Assumptions.assumeTrue(compared, "No TrueType face maps any of the test characters");
    }

    /** The only one of these fonts with alternates. It has neither tabular nor lining digits to choose. */
    @Test
    void palatinoHasAlternatesForDigits() throws IOException {
        FontFace face = featureFace("pala.ttf");
        List<Integer> original = glyphs(face, "0123456789", Substitutions.NONE);
        List<Integer> proportional = glyphs(face, "0123456789", PROPORTIONAL);
        for (int i = 0; i < original.size(); i++) {
            assertNotEquals(original.get(i), proportional.get(i));
        }
        assertEquals(original, glyphs(face, "0123456789", TABULAR.with(FigureStyle.LINING)));
        // The missing feature does not turn off the one next to it.
        Substitutions oldStyle = Substitutions.NONE.with(FigureStyle.OLD_STYLE);
        assertNotEquals(original, glyphs(face, "0123456789", oldStyle));
        assertEquals(glyphs(face, "0123456789", oldStyle),
                glyphs(face, "0123456789", oldStyle.with(FigureSpacing.TABULAR)));
        assertEquals(List.of("onum"), face.gsubSubstitution(
                "latn", "dflt", oldStyle.with(FigureSpacing.TABULAR)).orElseThrow().features());
    }

    /**
     * Small capitals come with the subscript digits, which are as large as they are. A separate lookup in GPOS raises
     * them to the baseline, whether the line is kerned or not.
     */
    @ParameterizedTest
    @ValueSource(strings = { "pala.ttf", "palab.ttf", "palabi.ttf", "palai.ttf" })
    void palatinoRaisesDigitsOfSmallCaps(String name) throws IOException {
        Path file = featureFonts().stream().filter(path -> path.endsWith(name)).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), name + " is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        FontFace face = font.face(0);
        List<String> texts = new ArrayList<>(List.of(
                "0123456789", "Ab 10, To 47 Va 1984", "₀₁₂₃₄₅₆₇₈₉", "x0₀(1)=+2"));
        texts.addAll(pairsOfCharacters("0123456789AVTovy .,-"));
        Comparison comparison = new Comparison(file, font, 0);
        for (Kerning kerning : Kerning.values()) {
            List<TextLine.LineGlyph> glyphs = TextLine.layOut(
                    new ScaledFont(face, 16), "0123456789", kerning, LOWERCASE_SMALL_CAPS).glyphs();
            for (int i = 0; i < 10; i++) {
                TextLine.LineGlyph glyph = glyphs.get(i);
                assertEquals(face.glyphId('₀' + i), glyph.glyphId());
                assertEquals(new ValueRecord(0, 200, 0), glyph.positioning());
                assertEquals(200, glyph.yPlacement());
                // The subscript digits are below the baseline, and the raised ones on it.
                assertTrue(glyph.outline().bounds().orElseThrow().yMin() < -150);
                assertEquals(0, glyph.outline().bounds().orElseThrow().yMin() + glyph.yPlacement(), 60);
            }
            if (kerning == Kerning.LEGACY) {
                continue; // HarfBuzz always prefers GPOS in this font.
            }
            comparison.compare(texts, kerning, LOWERCASE_SMALL_CAPS, "en", "ENG ");
            comparison.compare(texts, kerning, LOWERCASE_SMALL_CAPS.withUppercaseSmallCaps(true), "en", "ENG ");
            comparison.compare(texts, kerning, Substitutions.NONE, "en", "ENG ");
        }
        // Neither the feature nor the digits alone are enough.
        for (TextLine line : List.of(
                TextLine.layOut(new ScaledFont(face, 16), "0₀", Kerning.AUTO, PROPORTIONAL),
                TextLine.layOut(new ScaledFont(face, 16), "aA", Kerning.AUTO, LOWERCASE_SMALL_CAPS))) {
            assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.yPlacement() == 0));
        }
    }

    /** Letters without a small capital of their own become several glyphs, which all stand for the same character. */
    @ParameterizedTest
    @ValueSource(strings = {
            "Candara.ttf", "SitkaVF.ttf", "calibri.ttf", "cambria.ttc", "constan.ttf", "corbel.ttf", "pala.ttf" })
    void smallCapsExpandLetters(String name) throws IOException {
        FontFace face = featureFace(name);
        ScaledFont font = new ScaledFont(face, 16);
        List<TextLine.LineGlyph> glyphs = TextLine.layOut(
                font, "Straße", Kerning.NONE, LOWERCASE_SMALL_CAPS).glyphs();
        assertEquals(List.of(0, 1, 2, 3, 4, 4, 5), glyphs.stream().map(TextLine.LineGlyph::textIndex).toList());
        assertEquals(face.glyphId('S'), glyphs.getFirst().glyphId());
        assertTrue(glyphs.stream().skip(1).allMatch(TextLine.LineGlyph::isSubstituted));
        assertTrue(glyphs.get(4).isExpanded() && glyphs.get(5).isExpanded());
        // With both features, capital and lowercase letters have the same glyphs.
        Substitutions all = LOWERCASE_SMALL_CAPS.withUppercaseSmallCaps(true);
        assertEquals(glyphs(face, "STRASSE", all), glyphs(face, "Straße", all));
    }

    /** These fonts keep the width of a number, and their proportional digits do not. */
    @ParameterizedTest
    @ValueSource(strings = { "Candara.ttf", "calibri.ttf", "segoeui.ttf" })
    void tabularDigitsHaveTheSameWidth(String name) throws IOException {
        ScaledFont font = new ScaledFont(featureFace(name), 16);
        for (Substitutions tabular : List.of(TABULAR.with(FigureStyle.LINING), TABULAR.with(FigureStyle.OLD_STYLE))) {
            assertEquals(1, widths(font, tabular), name);
            assertTrue(widths(font, tabular.with(FigureSpacing.PROPORTIONAL)) > 1, name);
        }
    }

    private static long widths(ScaledFont font, Substitutions substitutions) throws FontFormatException {
        return TextLine.layOut(font, "0123456789", Kerning.NONE, substitutions).glyphs().stream()
                .mapToInt(TextLine.LineGlyph::advanceWidth).distinct().count();
    }

    private static FontFace featureFace(String name) throws IOException {
        Path file = featureFonts().stream().filter(path -> path.endsWith(name)).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), name + " is not installed");
        return new FontFile(FontReader.open(file)).face(0);
    }

    /** The library leaves out some lookups, so lines cannot be compared if a font uses them for a selected feature. */
    private static boolean hasOnlySupportedLookups(TableDirectory font, Substitutions substitutions)
            throws FontFormatException {
        return hasOnlySupportedPositions(font, substitutions) && hasOnlySupportedSubstitutions(font, substitutions);
    }

    /** Checks the features apart from the kerning, which is always compared. */
    private static boolean hasOnlySupportedPositions(TableDirectory font, Substitutions substitutions)
            throws FontFormatException {
        if (font.find(LayoutTable.GPOS_TAG).isEmpty()) {
            return true;
        }
        LayoutTable gpos = LayoutTable.read(font.open(LayoutTable.GPOS_TAG));
        Optional<LayoutTable.LanguageSystem> system = gpos.languageSystem("latn", "ENG ");
        if (system.isEmpty()) {
            return true;
        }
        for (int index : selectedLookups(system.get(), substitutions).stream().toArray()) {
            LayoutTable.Lookup lookup = gpos.lookup(index);
            for (int i = 0; i < lookup.subtableCount(); i++) {
                int type = lookup.type();
                if (type == 9) {
                    FontReader table = lookup.subtable(i);
                    table.readUInt16(); // format
                    type = table.readUInt16();
                }
                if (type > 2) {
                    return false;
                }
            }
        }
        return true;
    }

    private static BitSet selectedLookups(LayoutTable.LanguageSystem system, Substitutions substitutions)
            throws FontFormatException {
        BitSet lookups = system.requiredLookupIndexes();
        lookups.or(system.lookupIndexes("rlig"));
        for (String feature : substitutions.features()) {
            lookups.or(system.lookupIndexes(feature));
        }
        return lookups;
    }

    private static boolean hasOnlySupportedSubstitutions(TableDirectory font, Substitutions substitutions)
            throws FontFormatException {
        if (font.find(LayoutTable.GSUB_TAG).isEmpty()) {
            return true;
        }
        LayoutTable gsub = LayoutTable.read(font.open(LayoutTable.GSUB_TAG));
        Optional<LayoutTable.LanguageSystem> system = gsub.languageSystem("latn", "ENG ");
        if (system.isEmpty()) {
            return true;
        }
        BitSet lookups = selectedLookups(system.get(), substitutions);
        BitSet checked = new BitSet();
        while (!lookups.isEmpty()) {
            int index = lookups.nextSetBit(0);
            lookups.clear(index);
            checked.set(index);
            BitSet nested = new BitSet();
            if (!isSupported(gsub.lookup(index), nested)) {
                return false;
            }
            nested.andNot(checked);
            lookups.or(nested);
        }
        return true;
    }

    /** @param nested receives the lookups that a contextual one uses */
    private static boolean isSupported(LayoutTable.Lookup lookup, BitSet nested) throws FontFormatException {
        for (int i = 0; i < lookup.subtableCount(); i++) {
            FontReader table = lookup.subtable(i);
            int type = lookup.type();
            if (type == 7) {
                table.readUInt16(); // format
                type = table.readUInt16();
                table = table.sliceFrom(table.readUInt32(), "extension");
            }
            if (type <= 4) {
                continue;
            }
            if (type != 5 && type != 6 || table.readUInt16() != 3) {
                return false;
            }
            int actions;
            if (type == 5) {
                int input = table.readUInt16();
                actions = table.readUInt16();
                table.skip(2 * input);
            } else {
                for (int part = 0; part < 3; part++) {
                    table.skip(2 * table.readUInt16());
                }
                actions = table.readUInt16();
            }
            for (int j = 0; j < actions; j++) {
                table.readUInt16(); // sequence index
                nested.set(table.readUInt16());
            }
        }
        return true;
    }

    /** Words with common ligatures, in addition to those of two characters, which the pairs already have. */
    private static List<String> words(FontFace face) {
        return Stream.of("office affluent fjord", "ffi ffl fff fffi ffj fft", "Afflict, stuffing; ruffle: fifty.",
                        "The attic settings", "Offenbach auffinden fluffig")
                .filter(text -> hasCharacters(face, text)).toList();
    }

    /** All Latin letters and presentation forms of the font, also in reverse order for other kerning pairs. */
    private static List<String> letters(FontFace face) {
        String letters = characters(face, IntStream.concat(IntStream.rangeClosed('A', 0x24F), IntStream.concat(
                IntStream.rangeClosed(0x1E00, 0x1EFF), IntStream.rangeClosed(0xFB00, 0xFB06)))
                .filter(Character::isLetter));
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < letters.length(); i += 100) {
            String part = letters.substring(i, Math.min(i + 100, letters.length()));
            texts.add(part);
            texts.add(new StringBuilder(part).reverse().toString());
        }
        return texts;
    }

    private static boolean hasCharacters(FontFace face, String text) {
        return text.chars().allMatch(character -> face.glyphId(character) != 0);
    }

    /**
     * Combines every printable character of ASCII, Latin-1 and Latin Extended-A with every other one in both orders,
     * as far as the font has them. None of them needs shaping. Soft hyphens are left out because HarfBuzz hides them.
     */
    private static List<String> pairsOfCharacters(FontFace face) {
        return pairsOfCharacters(characters(face, IntStream.concat(
                        IntStream.rangeClosed(' ', '~'),
                        IntStream.concat(IntStream.rangeClosed(0xA1, 0x17F), IntStream.of(0x2013, 0x2019, 0x201C)))
                .filter(codePoint -> codePoint != 0xAD)));
    }

    /** Returns those of the characters that the font has. */
    private static String characters(FontFace face, IntStream codePoints) {
        return codePoints.filter(codePoint -> face.glyphId(codePoint) != 0)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    static List<String> pairsOfCharacters(String characters) {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < characters.length(); i++) {
            // Start with the self-pair, then return to the first character after each new one.
            char first = characters.charAt(i);
            StringBuilder text = new StringBuilder().append(first).append(first);
            for (int j = i + 1; j < characters.length(); j++) {
                text.append(characters.charAt(j)).append(first);
            }
            texts.add(text.toString());
        }
        return texts;
    }

    // Checks of the comparison itself

    /** Compares deliberately different layouts, to be sure that a real error would not go unnoticed. */
    @Test
    void detectsWrongKerning() throws IOException {
        RandomFont random = new RandomFont(1);
        Path file = Files.write(directory.resolve("font.ttc"), random.gposCollection(2));
        List<String> texts = texts(random);
        FontFile font = new FontFile(FontReader.open(file));
        List<List<HbShape.Glyph>> reference = harfBuzz.shape(file, 0, "en", true, Substitutions.NONE, texts, directory);

        KerningDiff diff = new KerningDiff(font.directory(0));
        assertFalse(differences(diff, font.face(0), Kerning.NONE, "dflt", texts, reference).isEmpty());
        assertFalse(differences(diff, font.face(0), Kerning.GPOS, "DEU ", texts, reference).isEmpty());
        assertFalse(differences(diff, font.face(1), Kerning.GPOS, "dflt", texts, reference).isEmpty());
        assertEquals("", differences(diff, font.face(0), Kerning.GPOS, "dflt", texts, reference));
    }

    @Test
    void detectsMissingSubstitutions() throws IOException {
        RandomFont random = new RandomFont(1);
        Path file = Files.write(directory.resolve("font.ttf"), random.gsubFont());
        List<String> texts = commonTexts(random);
        FontFile font = new FontFile(FontReader.open(file));
        List<List<HbShape.Glyph>> reference = harfBuzz.shape(
                file, 0, "en", true, Substitutions.STANDARD, texts, directory);
        assertFalse(differences(new KerningDiff(font.directory(0)), font.face(0), Kerning.GPOS, "dflt", texts,
                reference).isEmpty());
    }

    private static String differences(
            KerningDiff diff, FontFace face, Kerning kerning, String language, List<String> texts,
            List<List<HbShape.Glyph>> reference) throws FontFormatException {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < texts.size(); i++) {
            TextLine line = TextLine.layOut(new ScaledFont(face, 16), texts.get(i), kerning, "latn", language);
            result.append(diff.compare(texts.get(i), line, List.of(), reference.get(i)));
        }
        return result.toString();
    }

    /** Compares lines of one face and fails with all details of the first differences. */
    private final class Comparison {

        private static final int MAX_REPORTED = 3;
        private static final int MAX_ROWS = 40;

        private final Path file;
        private final int index;
        private final FontFace face;
        private final KerningDiff diff;
        private Kerning used; // in the last comparison

        Comparison(Path file, FontFile font, int index) throws FontFormatException {
            this.file = file;
            this.index = index;
            face = font.face(index);
            diff = new KerningDiff(font.directory(index));
        }

        /** Compares lines without substitutions. */
        int compare(List<String> texts, Kerning kerning, String language, String languageTag)
                throws FontFormatException {
            return compare(texts, kerning, Substitutions.NONE, language, languageTag);
        }

        /** Returns the number of adjusted pairs. */
        int compare(List<String> texts, Kerning kerning, Substitutions substitutions, String language,
                    String languageTag) throws FontFormatException {
            boolean isKerned = kerning != Kerning.NONE;
            List<List<HbShape.Glyph>> reference = harfBuzz.shape(
                    file, index, language, isKerned, substitutions, texts, directory);
            List<String> reports = new ArrayList<>();
            int failures = 0;
            int pairs = 0;
            for (int i = 0; i < texts.size(); i++) {
                List<PairAdjustment> trace = new ArrayList<>();
                TextLine line = TextLine.layOut(new ScaledFont(face, 16), FontFallback.NONE, texts.get(i), kerning,
                        substitutions, "latn", languageTag, trace::add);
                used = line.kerning();
                pairs += trace.size();
                String report = diff.compare(texts.get(i), line, trace, reference.get(i));
                if (!report.isEmpty() && failures++ < MAX_REPORTED) {
                    List<String> rows = report.lines().toList();
                    reports.add("Text \"" + texts.get(i) + "\"\n" + String.join("\n", rows.subList(
                            0, Math.min(rows.size(), MAX_ROWS)))
                            + (rows.size() > MAX_ROWS ? "\n  … " + (rows.size() - MAX_ROWS) + " more rows" : ""));
                }
            }
            if (failures > 0) {
                fail(failures + " of " + texts.size() + " texts differ in " + file + ", face " + index + ", kerning "
                        + kerning + ", substitutions " + substitutions + ", language " + language
                        + "\nTo repeat, add a text to this command: "
                        + ExternalProcess.describe(harfBuzz.command(
                                file, index, language, isKerned, substitutions)) + "\n\n"
                        + String.join("\n\n", reports));
            }
            return pairs;
        }
    }
}
