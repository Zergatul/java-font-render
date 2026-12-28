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
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the kerning, substitutions, attached marks and other positions of lines with HarfBuzz, see
 * {@link KerningDiff}. The generated fonts cover what the library supports. The installed ones show whether this is
 * enough for real fonts, using characters that need no other shaping.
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

    /** Fonts that attach marks in different ways. The marks of the ones with a fixed width are as wide as letters. */
    private static final List<String> MARK_FONTS = List.of(
            "CascadiaCode.ttf", "Candara.ttf", "Gabriola.ttf", "SansSerifCollection.ttf", "SegUIVar.ttf", "SitkaVF.ttf",
            "arial.ttf", "ariali.ttf", "bahnschrift.ttf", "calibri.ttf", "cambria.ttc", "cambriab.ttf", "consola.ttf",
            "constan.ttf", "corbel.ttf", "cour.ttf", "ebrima.ttf", "micross.ttf", "segoeui.ttf", "segoeuii.ttf",
            "sylfaen.ttf", "tahoma.ttf", "times.ttf", "timesbi.ttf", "verdana.ttf");

    /** Fonts with anchors for the components of ligatures. */
    private static final List<String> LIGATURE_MARK_FONTS = List.of(
            "SansSerifCollection.ttf", "cambria.ttc", "cambriab.ttf", "cambriai.ttf", "cambriaz.ttf");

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

    /** The same for marks. */
    private enum MarkCase {
        ATTACHED, NOT_ATTACHED, SEVERAL_MARKS, EXTENSION, LATER_SUBTABLE, LATER_CLASS, ATTACHED_BASE_GLYPH,
        MOVED_BASE_GLYPH, MOVED_AFTER_ATTACHMENT, LIGATURE, SUBSTITUTED_MARK, FIRST_PART, LATER_PART, KERNED_ACROSS
    }

    /** The same for marks that are attached to each other. */
    private enum StackCase {
        STACKED, LONG_CHAIN, WITHOUT_BASE_GLYPH, REPEATED_MARK, SKIPPED_MARK, EXTENSION, LATER_SUBTABLE, LATER_CLASS,
        SEVERAL_ON_ONE, MOVED_AFTER_ATTACHMENT, SUBSTITUTED_MARK, BASE_GLYPH_INSTEAD, OTHER_COMPONENT, KERNED_ACROSS
    }

    /** The same for marks that are attached to components of ligatures. */
    private enum LigatureMarkCase {
        FIRST_COMPONENT, MIDDLE_COMPONENT, LAST_COMPONENT, AFTER_LIGATURE, OTHER_GLYPH, FEWER_ANCHORS, NESTED_LIGATURE,
        SEVERAL_COMPONENTS, EXTENSION, LATER_SUBTABLE, LATER_CLASS, MOVED_AFTER_ATTACHMENT, SUBSTITUTED_MARK,
        EXPANDED_LIGATURE, STACKED, BASE_GLYPH_INSTEAD, NOT_ATTACHED, KERNED_ACROSS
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
                ResolvedRun.resolve(complete.defaultInstance(), FontFallback.NONE, text, requested, "latn", "dflt")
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
                ResolvedRun.resolve(complete.defaultInstance(), FontFallback.NONE, text, requested, "latn", "dflt")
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

    static LongStream markSeeds() {
        return LongStream.rangeClosed(1, 300);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("markSeeds")
    void generatedMarks(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("marks-" + seed + ".ttf"), random.markFont(false));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        Substitutions substitutions = positioningCombination(seed);
        comparison.compare(texts, Kerning.GPOS, substitutions, MarkPositioning.GPOS, "en",
                LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS, "de", "DEU ");
        // The other lookups are the same without the marks.
        comparison.compare(texts, Kerning.AUTO, substitutions, MarkPositioning.NONE, "en",
                LayoutTable.DEFAULT_LANGUAGE);
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25 })
    void generatedMarksWithLegacyKerning(long seed) throws IOException {
        int attached = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(directory.resolve("legacy-marks-" + variant + ".ttf"), random.markFont(true));
            List<String> texts = commonTexts(random);
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            comparison.compare(texts, Kerning.AUTO, positioningCombination(variant), MarkPositioning.GPOS, "en",
                    LayoutTable.DEFAULT_LANGUAGE);
            assertEquals(Kerning.LEGACY, comparison.used);
            attached += comparison.attached;
        }
        assertTrue(attached > 0);
    }

    /** Without classes in the font, HarfBuzz looks at the characters, and the library at the anchors. */
    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25 })
    void generatedMarksWithoutClasses(long seed) throws IOException {
        int attached = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(
                    directory.resolve("unclassified-" + variant + ".ttf"), random.unclassifiedMarkFont());
            List<String> texts = commonTexts(random);
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            for (Kerning kerning : List.of(Kerning.NONE, Kerning.GPOS)) {
                comparison.compare(texts, kerning, Substitutions.NONE, MarkPositioning.GPOS, "en",
                        LayoutTable.DEFAULT_LANGUAGE);
                attached += comparison.attached;
            }
        }
        assertTrue(attached > 0);
    }

    @Test
    void generatedFontsCoverAllMarks() throws IOException {
        Map<MarkCase, Integer> fonts = new TreeMap<>();
        for (long seed : markSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            ScaledFont font = new ScaledFont(new FontFile(new FontReader(random.markFont(false))).face(0), 16);
            Set<MarkCase> found = EnumSet.noneOf(MarkCase.class);
            for (String text : commonTexts(random)) {
                List<PairAdjustment> trace = new ArrayList<>();
                addCases(TextLine.layOut(font, FontFallback.NONE, text, Kerning.GPOS, positioningCombination(seed),
                        MarkPositioning.GPOS, "latn", "dflt", trace::add), trace, found);
            }
            found.forEach(name -> fonts.merge(name, 1, Integer::sum));
        }
        for (MarkCase name : MarkCase.values()) {
            assertTrue(fonts.getOrDefault(name, 0) >= 30, name + " in " + fonts);
        }
    }

    static LongStream stackSeeds() {
        return LongStream.rangeClosed(1, 300);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("stackSeeds")
    void generatedStackedMarks(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        boolean isShared = seed % 4 == 0;
        Path file = Files.write(directory.resolve("stacks-" + seed + ".ttf"), random.stackedMarkFont(false, isShared));
        List<String> texts = commonTexts(random);
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        Substitutions substitutions = positioningCombination(seed);
        comparison.compare(texts, Kerning.GPOS, substitutions, MarkPositioning.GPOS_STACKED, "en",
                LayoutTable.DEFAULT_LANGUAGE);
        comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "de", "DEU ");
        if (!isShared) { // the same font, but only with attachments to base glyphs
            comparison.compare(texts, Kerning.GPOS, substitutions, MarkPositioning.GPOS, "en",
                    LayoutTable.DEFAULT_LANGUAGE);
        }
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 })
    void generatedStackedMarksWithLegacyKerning(long seed) throws IOException {
        int stacked = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(
                    directory.resolve("legacy-stacks-" + variant + ".ttf"), random.stackedMarkFont(true, false));
            List<String> texts = commonTexts(random);
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            comparison.compare(texts, Kerning.AUTO, positioningCombination(variant), MarkPositioning.GPOS_STACKED,
                    "en", LayoutTable.DEFAULT_LANGUAGE);
            assertEquals(Kerning.LEGACY, comparison.used);
            stacked += comparison.stacked;
        }
        assertTrue(stacked > 0);
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 })
    void generatedStackedMarksWithoutClasses(long seed) throws IOException {
        int stacked = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(directory.resolve("unclassified-stacks-" + variant + ".ttf"),
                    random.unclassifiedMarkFont(true));
            List<String> texts = commonTexts(random);
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            comparison.compare(texts, Kerning.GPOS, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "en",
                    LayoutTable.DEFAULT_LANGUAGE);
            stacked += comparison.stacked;
        }
        assertTrue(stacked > 0);
    }

    @Test
    void generatedFontsCoverAllStackedMarks() throws IOException {
        Map<StackCase, Integer> fonts = new TreeMap<>();
        for (long seed : stackSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            FontFace face = new FontFile(new FontReader(random.stackedMarkFont(false, seed % 4 == 0))).face(0);
            Set<StackCase> found = EnumSet.noneOf(StackCase.class);
            for (String text : commonTexts(random)) {
                Substitutions substitutions = positioningCombination(seed);
                List<PairAdjustment> trace = new ArrayList<>();
                TextLine line = TextLine.layOut(new ScaledFont(face, 16), FontFallback.NONE, text, Kerning.GPOS,
                        substitutions, MarkPositioning.GPOS_STACKED, "latn", "dflt", trace::add);
                List<SubstitutedGlyph> glyphs = ResolvedRun.resolve(
                        face.defaultInstance(), FontFallback.NONE, text, substitutions, "latn", "dflt")
                                .getFirst().glyphs();
                addCases(line, glyphs, trace, found);
            }
            found.forEach(name -> fonts.merge(name, 1, Integer::sum));
        }
        for (StackCase name : StackCase.values()) {
            assertTrue(fonts.getOrDefault(name, 0) >= 20, name + " in " + fonts);
        }
    }

    static LongStream ligatureSeeds() {
        return LongStream.rangeClosed(1, 400);
    }

    /** Every third font has no lookups that attach marks to each other. */
    private static byte[] ligatureMarkFont(RandomFont random, long seed) {
        return random.ligatureMarkFont(false, seed % 3 != 0);
    }

    /**
     * Creates texts that do not exceed the limits of HarfBuzz. It repeats the numbers of ligatures after the seventh
     * one, and only has 4 bits for the number of a component. Two kinds of expanded characters are left out too,
     * because HarfBuzz then takes the parts for separate glyphs: those where a ligature combines some but not all
     * parts, and those that a ligature skipped before, which are no longer marks.
     */
    static List<String> ligatureTexts(
            RandomFont random, FontFace face, Substitutions substitutions, String language)
            throws FontFormatException {
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 40 && texts.size() < 24; i++) {
            String text = random.commonText(20);
            List<SubstitutedGlyph> glyphs = ResolvedRun.resolve(
                    face.defaultInstance(), FontFallback.NONE, text, substitutions, "latn", language)
                            .getFirst().glyphs();
            boolean isComparable = true;
            for (int j = 0; j < glyphs.size(); j++) {
                SubstitutedGlyph glyph = glyphs.get(j);
                LigaturePart part = glyph.ligaturePart();
                boolean isSeparate = j > 0 && part.isLaterPart()
                        && glyph.characters().equals(glyphs.get(j - 1).characters())
                        && (part.component() > 0
                        || part.ligature() != glyphs.get(j - 1).ligaturePart().ligature());
                isComparable &= part.ligature() <= 7 && glyph.characters().size() <= 15 && !isSeparate;
            }
            if (isComparable) {
                texts.add(text);
            }
        }
        assertFalse(texts.isEmpty(), "Every text has too many ligatures");
        return texts;
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("ligatureSeeds")
    void generatedMarksOfLigatures(long seed) throws IOException {
        RandomFont random = new RandomFont(seed);
        Path file = Files.write(directory.resolve("ligatures-" + seed + ".ttf"), ligatureMarkFont(random, seed));
        Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
        Substitutions substitutions = positioningCombination(seed);
        List<String> texts = ligatureTexts(random, comparison.face, substitutions, LayoutTable.DEFAULT_LANGUAGE);
        for (MarkPositioning marks : MarkPositioning.values()) {
            comparison.compare(texts, Kerning.GPOS, substitutions, marks, "en", LayoutTable.DEFAULT_LANGUAGE);
        }
        texts = ligatureTexts(random, comparison.face, Substitutions.STANDARD, "DEU ");
        comparison.compare(texts, Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED, "de", "DEU ");
        // Without substitutions, every glyph is on its own.
        comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "de", "DEU ");
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 })
    void generatedMarksOfLigaturesWithLegacyKerning(long seed) throws IOException {
        int components = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(directory.resolve("legacy-ligatures-" + variant + ".ttf"),
                    random.ligatureMarkFont(true, true));
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            Substitutions substitutions = positioningCombination(variant);
            List<String> texts = ligatureTexts(random, comparison.face, substitutions, LayoutTable.DEFAULT_LANGUAGE);
            for (MarkPositioning marks : List.of(MarkPositioning.GPOS, MarkPositioning.GPOS_STACKED)) {
                comparison.compare(texts, Kerning.AUTO, substitutions, marks, "en", LayoutTable.DEFAULT_LANGUAGE);
                assertEquals(Kerning.LEGACY, comparison.used);
                components += comparison.components;
            }
        }
        assertTrue(components > 0);
    }

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 })
    void generatedMarksOfLigaturesWithoutClasses(long seed) throws IOException {
        int components = 0;
        for (long variant = 4 * seed; variant < 4 * seed + 4; variant++) {
            RandomFont random = new RandomFont(variant);
            Path file = Files.write(directory.resolve("unclassified-ligatures-" + variant + ".ttf"),
                    random.unclassifiedLigatureMarkFont());
            List<String> texts = commonTexts(random);
            Comparison comparison = new Comparison(file, new FontFile(FontReader.open(file)), 0);
            comparison.compare(texts, Kerning.GPOS, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "en",
                    LayoutTable.DEFAULT_LANGUAGE);
            components += comparison.components;
        }
        assertTrue(components > 0);
    }

    @Test
    void generatedFontsCoverAllMarksOfLigatures() throws IOException {
        Map<LigatureMarkCase, Integer> fonts = new TreeMap<>();
        for (long seed : ligatureSeeds().toArray()) {
            RandomFont random = new RandomFont(seed);
            ScaledFont font = new ScaledFont(new FontFile(new FontReader(ligatureMarkFont(random, seed))).face(0), 16);
            Set<LigatureMarkCase> found = EnumSet.noneOf(LigatureMarkCase.class);
            for (String text : ligatureTexts(
                    random, font.face(), positioningCombination(seed), LayoutTable.DEFAULT_LANGUAGE)) {
                List<PairAdjustment> trace = new ArrayList<>();
                TextLine line = TextLine.layOut(font, FontFallback.NONE, text, Kerning.GPOS,
                        positioningCombination(seed), MarkPositioning.GPOS_STACKED, "latn", "dflt", trace::add);
                addLigatureCases(line, trace, found);
            }
            found.forEach(name -> fonts.merge(name, 1, Integer::sum));
        }
        for (LigatureMarkCase name : LigatureMarkCase.values()) {
            assertTrue(fonts.getOrDefault(name, 0) >= 20, name + " in " + fonts);
        }
    }

    private static Optional<MarkAttachment.Component> component(TextLine.LineGlyph glyph) {
        return glyph.attachment().flatMap(attachment -> attachment.anchors().component());
    }

    private static void addLigatureCases(TextLine line, List<PairAdjustment> trace, Set<LigatureMarkCase> found) {
        List<TextLine.LineGlyph> glyphs = line.glyphs();
        Map<Integer, Integer> components = new HashMap<>(); // that the last mark of each ligature is attached to
        for (int i = 0; i < glyphs.size(); i++) {
            TextLine.LineGlyph glyph = glyphs.get(i);
            if (component(glyph).isEmpty()) {
                if (glyph.isZeroWidthMark()) {
                    int base = i;
                    while (base > 0 && glyphs.get(base).isZeroWidthMark()) {
                        base--;
                    }
                    if (glyphs.get(base).isLigature() && glyph.attachment().isEmpty()) {
                        found.add(LigatureMarkCase.NOT_ATTACHED);
                    } else if (glyphs.get(base).isLigature() && !isStacked(line, glyph)) {
                        found.add(LigatureMarkCase.BASE_GLYPH_INSTEAD);
                    }
                }
                if (isStacked(line, glyph) && component(glyphs.get(glyph.attachment().orElseThrow().base()))
                        .isPresent()) {
                    found.add(LigatureMarkCase.STACKED);
                }
                continue;
            }
            MarkAttachment attachment = glyph.attachment().orElseThrow();
            MarkAttachment.Anchors anchors = attachment.anchors();
            MarkAttachment.Component component = anchors.component().orElseThrow();
            TextLine.LineGlyph ligature = glyphs.get(attachment.base());
            if (component.markNumber() == 0) {
                found.add(ligature.isLigature() ? LigatureMarkCase.AFTER_LIGATURE : LigatureMarkCase.OTHER_GLYPH);
            } else if (component.markNumber() > component.count()) {
                found.add(LigatureMarkCase.FEWER_ANCHORS);
            } else if (component.count() > 1) {
                found.add(component.number() == 1 ? LigatureMarkCase.FIRST_COMPONENT
                        : component.number() == component.count() ? LigatureMarkCase.LAST_COMPONENT
                        : LigatureMarkCase.MIDDLE_COMPONENT);
            }
            if (component.markNumber() > 0 && ligature.characters().size() > 4) {
                found.add(LigatureMarkCase.NESTED_LIGATURE); // takes several lookups
            }
            if (component.markNumber() > 0 && ligature.isExpanded()) {
                found.add(LigatureMarkCase.EXPANDED_LIGATURE);
            }
            Integer previous = components.put(attachment.base(), component.number());
            if (previous != null && previous != component.number()) {
                found.add(LigatureMarkCase.SEVERAL_COMPONENTS);
            }
            if (anchors.isExtension()) {
                found.add(LigatureMarkCase.EXTENSION);
            }
            if (anchors.subtable() > 0) {
                found.add(LigatureMarkCase.LATER_SUBTABLE);
            }
            if (anchors.markClass() > 0) {
                found.add(LigatureMarkCase.LATER_CLASS);
            }
            if (glyph.xPlacement() != attachment.xPlacement()) {
                found.add(LigatureMarkCase.MOVED_AFTER_ATTACHMENT);
            }
            if (glyph.isSubstituted()) {
                found.add(LigatureMarkCase.SUBSTITUTED_MARK);
            }
        }
        if (trace.stream().anyMatch(pair -> pair.leftValue().xAdvance() != 0 && glyphs.subList(
                pair.left() + 1, pair.right()).stream().anyMatch(glyph -> component(glyph).isPresent()))) {
            found.add(LigatureMarkCase.KERNED_ACROSS);
        }
    }

    private static void addCases(
            TextLine line, List<SubstitutedGlyph> substituted, List<PairAdjustment> trace, Set<StackCase> found) {
        List<TextLine.LineGlyph> glyphs = line.glyphs();
        int[] lengths = new int[glyphs.size()]; // number of marks below each one
        BitSet earlierMarks = new BitSet();
        for (int i = 1; i < lengths.length; i++) {
            TextLine.LineGlyph glyph = glyphs.get(i);
            boolean followsMark = glyph.isZeroWidthMark() && glyphs.get(i - 1).isZeroWidthMark();
            if (followsMark && !substituted.get(i).ligaturePart().canStackOn(substituted.get(i - 1).ligaturePart())) {
                found.add(StackCase.OTHER_COMPONENT);
            }
            if (!isStacked(line, glyph)) {
                if (followsMark && glyph.attachment().isPresent()) {
                    found.add(StackCase.BASE_GLYPH_INSTEAD);
                }
                continue;
            }
            MarkAttachment attachment = glyph.attachment().orElseThrow();
            MarkAttachment.Anchors anchors = attachment.anchors();
            TextLine.LineGlyph earlier = glyphs.get(attachment.base());
            found.add(StackCase.STACKED);
            lengths[i] = lengths[attachment.base()] + 1;
            if (lengths[i] >= 3) {
                found.add(StackCase.LONG_CHAIN);
            }
            if (earlier.attachment().isEmpty()) {
                found.add(StackCase.WITHOUT_BASE_GLYPH);
            }
            if (earlier.glyphId() == glyph.glyphId()) {
                found.add(StackCase.REPEATED_MARK);
            }
            if (attachment.base() < i - 1) {
                found.add(StackCase.SKIPPED_MARK);
            }
            if (anchors.isExtension()) {
                found.add(StackCase.EXTENSION);
            }
            if (anchors.subtable() > 0) {
                found.add(StackCase.LATER_SUBTABLE);
            }
            if (anchors.markClass() > 0) {
                found.add(StackCase.LATER_CLASS);
            }
            if (earlierMarks.get(attachment.base())) {
                found.add(StackCase.SEVERAL_ON_ONE);
            }
            earlierMarks.set(attachment.base());
            if (glyph.yPlacement() != attachment.yPlacement()) {
                found.add(StackCase.MOVED_AFTER_ATTACHMENT);
            }
            if (glyph.isSubstituted()) {
                found.add(StackCase.SUBSTITUTED_MARK);
            }
        }
        if (trace.stream().anyMatch(pair -> pair.leftValue().xAdvance() != 0 && glyphs.subList(
                pair.left() + 1, pair.right()).stream().anyMatch(glyph -> isStacked(line, glyph)))) {
            found.add(StackCase.KERNED_ACROSS);
        }
    }

    private static boolean isStacked(TextLine line, TextLine.LineGlyph glyph) {
        return glyph.attachment().filter(
                attachment -> line.glyphs().get(attachment.base()).isZeroWidthMark()).isPresent();
    }

    private static void addCases(TextLine line, List<PairAdjustment> trace, Set<MarkCase> found) {
        BitSet bases = new BitSet();
        for (int i = 0; i < line.glyphs().size(); i++) {
            TextLine.LineGlyph glyph = line.glyphs().get(i);
            if (glyph.attachment().isEmpty()) {
                if (glyph.isZeroWidthMark()) {
                    found.add(MarkCase.NOT_ATTACHED);
                }
                continue;
            }
            MarkAttachment attachment = glyph.attachment().get();
            MarkAttachment.Anchors anchors = attachment.anchors();
            TextLine.LineGlyph base = line.glyphs().get(attachment.base());
            found.add(MarkCase.ATTACHED);
            if (bases.get(attachment.base())) {
                found.add(MarkCase.SEVERAL_MARKS);
            }
            bases.set(attachment.base());
            if (anchors.isExtension()) {
                found.add(MarkCase.EXTENSION);
            }
            if (anchors.subtable() > 0) {
                found.add(MarkCase.LATER_SUBTABLE);
            }
            if (anchors.markClass() > 0) {
                found.add(MarkCase.LATER_CLASS);
            }
            if (!glyph.isZeroWidthMark()) {
                found.add(MarkCase.ATTACHED_BASE_GLYPH);
            }
            if (base.xPlacement() != 0) {
                found.add(MarkCase.MOVED_BASE_GLYPH);
            }
            if (glyph.xPlacement() != attachment.xPlacement()) {
                found.add(MarkCase.MOVED_AFTER_ATTACHMENT);
            }
            if (base.isLigature()) {
                found.add(MarkCase.LIGATURE);
            }
            if (glyph.isSubstituted()) {
                found.add(MarkCase.SUBSTITUTED_MARK);
            }
            if (base.isExpanded()) {
                boolean isLastPart = !line.glyphs().get(attachment.base() + 1).characters().equals(base.characters());
                found.add(isLastPart ? MarkCase.LATER_PART : MarkCase.FIRST_PART);
            }
        }
        if (trace.stream().anyMatch(pair -> pair.leftValue().xAdvance() != 0 && line.glyphs().subList(
                pair.left() + 1, pair.right()).stream().anyMatch(glyph -> glyph.attachment().isPresent()))) {
            found.add(MarkCase.KERNED_ACROSS);
        }
    }

    /** Goes through all combinations except for the one without any feature, which leaves out the required one. */
    static Substitutions positioningCombination(long index) {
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

    static List<Path> markFonts() throws IOException {
        return installedFonts(MARK_FONTS);
    }

    /**
     * Compares letters that are followed by one or two marks. HarfBuzz composes characters if it can, and sorts marks,
     * while the library never changes the text. Only sequences that are the same in both cases are used here.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("markFonts")
    void installedMarks(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (!hasComparableMarks(font.directory(i), face)) {
                continue;
            }
            List<String> texts = markedTexts(face);
            if (texts.isEmpty()) {
                continue;
            }
            Comparison comparison = new Comparison(file, font, i);
            comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS, "en", "ENG ");
            assertAttached(comparison);
            comparison.compare(texts, Kerning.AUTO, Substitutions.NONE, MarkPositioning.GPOS, "en", "ENG ");
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face has comparable marks for Latin");
    }

    /**
     * Compares all marks and up to 3000 other glyphs, including those of other scripts and those that no character
     * has. The font is copied with a character for private use for each glyph, so there is nothing to compose. This is
     * how letters with an accent are compared that also exist as a single character.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("markFonts")
    void installedMarkGlyphs(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (!hasComparableMarks(font.directory(i), face)) {
                continue;
            }
            Path copy = Files.write(directory.resolve("glyphs-" + i + ".ttf"), withPrivateCharacters(
                    font.directory(i), face.numGlyphs()));
            Comparison comparison = new Comparison(copy, new FontFile(FontReader.open(copy)), 0);
            List<String> texts = markedGlyphs(font.directory(i), face);
            comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS, "en", "ENG ");
            assertAttached(comparison);
            comparison.compare(texts, Kerning.AUTO, Substitutions.NONE, MarkPositioning.GPOS, "en", "ENG ");
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face has comparable marks for Latin");
    }

    /**
     * Compares letters that are followed by up to five marks, which are attached to each other. As above, neither the
     * composition nor the order of the marks is different in HarfBuzz.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("markFonts")
    void installedStackedMarks(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        int stacked = 0;
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            List<String> texts = hasComparableStacks(font.directory(i), face) ? stackedTexts(face) : List.of();
            if (texts.isEmpty()) {
                continue;
            }
            Comparison comparison = new Comparison(file, font, i);
            comparison.compare(texts, Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "en", "ENG ");
            stacked += comparison.stacked;
            comparison.compare(texts, Kerning.AUTO, Substitutions.NONE, MarkPositioning.GPOS_STACKED, "en", "ENG ");
            comparison.compare(texts, Kerning.AUTO, Substitutions.NONE, MarkPositioning.GPOS, "en", "ENG ");
            assertEquals(0, comparison.stacked);
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face attaches marks to each other for Latin");
        assertTrue(stacked > 0 || System.getProperty("comparisonFonts") != null, "No mark is attached to another one");
    }

    /** Compares all marks on top of each other, see {@link #installedMarkGlyphs}. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("markFonts")
    void installedStackedMarkGlyphs(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        int stacked = 0;
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (!hasComparableStacks(font.directory(i), face)) {
                continue;
            }
            Path copy = Files.write(directory.resolve("stacks-" + i + ".ttf"), withPrivateCharacters(
                    font.directory(i), face.numGlyphs()));
            Comparison comparison = new Comparison(copy, new FontFile(FontReader.open(copy)), 0);
            comparison.compare(stackedGlyphs(font.directory(i), face), Kerning.AUTO, Substitutions.NONE,
                    MarkPositioning.GPOS_STACKED, "en", "ENG ");
            stacked += comparison.stacked;
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face attaches marks to each other for Latin");
        assertTrue(stacked > 0 || System.getProperty("comparisonFonts") != null, "No mark is attached to another one");
    }

    /**
     * Without the attachment between the marks, both accents would be in the same place. Some fonts move the second one
     * by a little less than the height of the first one, because the shapes fit into each other.
     */
    @ParameterizedTest
    @ValueSource(strings = { "arial.ttf", "calibri.ttf", "consola.ttf", "segoeui.ttf", "times.ttf" })
    void accentsAreStackedAboveEachOther(String name) throws IOException {
        Path file = markFonts().stream().filter(path -> path.endsWith(name)).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), name + " is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        String text = "x\u0302\u0301";
        Comparison comparison = new Comparison(file, font, 0);
        List<TextLine> lines = new ArrayList<>();
        for (MarkPositioning marks : List.of(MarkPositioning.GPOS, MarkPositioning.GPOS_STACKED)) {
            comparison.compare(List.of(text), Kerning.NONE, Substitutions.NONE, marks, "en", "ENG ");
            lines.add(TextLine.layOut(
                    new ScaledFont(font.face(0), 16), text, Kerning.NONE, Substitutions.NONE, marks));
        }
        assertEquals(List.of(0, 0), attachedTo(lines.getFirst()));
        assertEquals(List.of(0, 1), attachedTo(lines.getLast()));
        TextLine.LineGlyph circumflex = lines.getLast().glyphs().get(1);
        OutlineBounds bounds = circumflex.outline().bounds().orElseThrow();
        int rise = lines.getLast().glyphs().get(2).yPlacement() - lines.getFirst().glyphs().get(2).yPlacement();
        assertTrue(rise > 0.75 * (bounds.yMax() - bounds.yMin()), "The accent is only " + rise + " units higher");
        assertEquals(lines.getFirst().advanceWidth(), lines.getLast().advanceWidth());
    }

    /**
     * Segoe Print has the letter, but no combining accents. If the fallback also provides the letter, the result is the
     * same as in that font alone.
     */
    @Test
    void fallbackKeepsAccentsWithTheirLetters() throws IOException {
        List<Path> files = Stream.concat(installedFonts().stream(), markFonts().stream())
                .filter(path -> path.endsWith("segoeprb.ttf") || path.endsWith("segoeui.ttf"))
                .filter(Files::exists).distinct().sorted().toList();
        Assumptions.assumeTrue(files.size() == 2, "Segoe Print Bold or Segoe UI is not installed");
        FontFace primary = new FontFile(FontReader.open(files.getFirst())).face(0);
        FontFile file = new FontFile(FontReader.open(files.getLast()));
        FontFace accents = file.face(0);
        String text = "x\u0301x\u0302\u0301";
        for (MarkPositioning marks : List.of(MarkPositioning.GPOS, MarkPositioning.GPOS_STACKED)) {
            TextLine separate = layOut(primary, FontFallback.of(accents), text, marks);
            assertEquals(List.of(primary, accents, primary, accents),
                    separate.runs().stream().map(run -> run.font().face()).toList());
            // Without the letter, only the second accent has something to be attached to.
            assertEquals(marks == MarkPositioning.GPOS ? List.of() : List.of(3), attachedTo(separate));

            TextLine kept = layOut(
                    primary, FontFallback.of(accents).with(FallbackStrategy.COMBINING_SEQUENCE), text, marks);
            assertEquals(List.of(accents), kept.runs().stream().map(run -> run.font().face()).toList());
            assertEquals(marks == MarkPositioning.GPOS ? List.of(0, 2, 2) : List.of(0, 2, 3), attachedTo(kept));
            List<HbShape.Glyph> reference = harfBuzz.shape(
                    files.getLast(), 0, "en", false, Substitutions.NONE, marks, List.of(text), directory).getFirst();
            assertEquals("", new KerningDiff(file.directory(0)).compare(text, kept, List.of(), reference));
            // The rest of a line stays in the primary font.
            assertEquals(List.of(primary, accents, primary), layOut(
                    primary, FontFallback.of(accents).with(FallbackStrategy.COMBINING_SEQUENCE), "a" + text + "b", marks)
                    .runs().stream().map(run -> run.font().face()).toList());
        }
    }

    private static TextLine layOut(FontFace primary, FontFallback fallback, String text, MarkPositioning marks)
            throws FontFormatException {
        return TextLine.layOut(new ScaledFont(primary, 16), fallback, text, Kerning.NONE, Substitutions.NONE, marks,
                "latn", "ENG ", _ -> {});
    }

    static List<Path> ligatureMarkFonts() throws IOException {
        return installedFonts(LIGATURE_MARK_FONTS);
    }

    /**
     * Compares ligatures with marks after any of their characters, and those that are a single character. As above, the
     * composition and the order of the marks do not change anything in HarfBuzz.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("ligatureMarkFonts")
    void installedMarksOfLigatures(Path file) throws IOException {
        Assumptions.assumeTrue(Files.exists(file), "This font is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        Set<Integer> chosen = new TreeSet<>();
        boolean compared = false;
        for (int i = 0; i < font.faceCount(); i++) {
            FontFace face = font.face(i);
            if (!hasComparableMarks(font.directory(i), face)
                    || !hasOnlySupportedLookups(font.directory(i), Substitutions.STANDARD)) {
                continue;
            }
            List<String> texts = markedLigatures(face);
            if (texts.isEmpty()) {
                continue;
            }
            Comparison comparison = new Comparison(file, font, i);
            for (Substitutions substitutions : List.of(Substitutions.NONE, Substitutions.STANDARD)) {
                for (Kerning kerning : List.of(Kerning.NONE, Kerning.AUTO)) {
                    comparison.compare(texts, kerning, substitutions, MarkPositioning.GPOS, "en", "ENG ");
                }
            }
            if (hasComparableStacks(font.directory(i), face)) {
                comparison.compare(
                        texts, Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED, "en", "ENG ");
            }
            for (String text : texts) {
                TextLine.layOut(new ScaledFont(face, 16), FontFallback.NONE, text, Kerning.NONE,
                                Substitutions.STANDARD, MarkPositioning.GPOS, "latn", "ENG ", _ -> {})
                        .glyphs().forEach(glyph -> component(glyph).map(MarkAttachment.Component::markNumber)
                                .ifPresent(chosen::add));
            }
            compared = true;
        }
        Assumptions.assumeTrue(compared, "No TrueType face has comparable marks for Latin");
        // The other fonts have no standard ligatures for these letters, but anchors for characters such as U+FB01.
        Set<Integer> expected = file.endsWith("SansSerifCollection.ttf") ? Set.of(0, 1, 2) : Set.of(0);
        assertTrue(System.getProperty("comparisonFonts") != null || chosen.containsAll(expected),
                "Marks belong only to the components " + chosen);
    }

    /** Creates texts where each mark follows any part of common ligatures, alone and together with another mark. */
    private static List<String> markedLigatures(FontFace face) {
        String marks = characters(face, IntStream.rangeClosed(0x300, 0x36F).filter(codePoint -> codePoint != 0x34F));
        List<String> texts = new ArrayList<>();
        Random random = new Random(1);
        for (int i = 0; i < marks.length(); i++) {
            StringBuilder text = new StringBuilder();
            for (String ligature : List.of("fi", "ff", "fl", "ffi", "ffl", "tt", "ti", "\uFB01", "\uFB03")) {
                if (!hasCharacters(face, ligature)) {
                    continue;
                }
                for (int j = 1; j <= ligature.length(); j++) {
                    String single = ligature.substring(0, j) + marks.charAt(i) + ligature.substring(j);
                    int k = random.nextInt(1, single.length() + 1);
                    String several = single.substring(0, k) + marks.charAt(random.nextInt(marks.length()))
                            + single.substring(k);
                    Stream.of(single, several).filter(cluster -> isUnchanged(cluster))
                            .forEach(cluster -> text.append(cluster).append(random.nextBoolean() ? "" : "o"));
                }
            }
            if (!text.isEmpty() && isUnchanged(text.toString())) {
                texts.add(text.toString());
            }
        }
        return texts;
    }

    /** The same ligature can have a mark below either of its letters. */
    @Test
    void cedillaStaysBelowItsLetterInLigatures() throws IOException {
        Path file = ligatureMarkFonts().stream()
                .filter(path -> path.endsWith("SansSerifCollection.ttf")).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), "Sans Serif Collection is not installed");
        FontFile font = new FontFile(FontReader.open(file));
        Comparison comparison = new Comparison(file, font, 0);
        List<String> texts = List.of("f\u0327i", "fi\u0327", "\uFB01\u0327");
        List<TextLine> lines = new ArrayList<>();
        for (String text : texts) {
            comparison.compare(List.of(text), Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS, "en", "ENG ");
            assertEquals(1, comparison.components);
            lines.add(TextLine.layOut(new ScaledFont(font.face(0), 16), text, Kerning.NONE, Substitutions.STANDARD,
                    MarkPositioning.GPOS));
        }
        assertEquals(1, lines.stream().map(line -> line.glyphs().getFirst().glyphId()).distinct().count());
        assertEquals(List.of(-452, -130, -130),
                lines.stream().map(line -> line.glyphs().getLast().xPlacement()).toList());
        assertEquals(List.of(new MarkAttachment.Component(1, 2, 1), new MarkAttachment.Component(2, 2, 0),
                new MarkAttachment.Component(2, 2, 0)),
                lines.stream().map(line -> component(line.glyphs().getLast()).orElseThrow()).toList());
    }

    private static List<Integer> attachedTo(TextLine line) {
        return line.glyphs().stream().flatMap(glyph -> glyph.attachment().stream()).map(MarkAttachment::base).toList();
    }

    /** Tells whether the face attaches marks to each other, and has nothing unsupported in both features for marks. */
    private static boolean hasComparableStacks(TableDirectory font, FontFace face) throws FontFormatException {
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE || font.find(LayoutTable.GPOS_TAG).isEmpty()
                || font.find(GdefTable.TAG).isEmpty()) {
            return false;
        }
        LayoutTable gpos = LayoutTable.read(font.open(LayoutTable.GPOS_TAG));
        BitSet lookups = gpos.lookupIndexes("latn", "ENG ", "mkmk");
        lookups.or(gpos.lookupIndexes("latn", "ENG ", "mark"));
        Set<Integer> types = lookupTypes(gpos, lookups);
        if (!types.contains(6) || !Set.of(1, 2, 4, 5, 6).containsAll(types)) {
            return false;
        }
        assertTrue(face.gposStackedMarks("latn", "ENG ").isPresent(), "The marks of this font cannot be used");
        return true;
    }

    /** Creates texts where every pair of marks follows a letter, sometimes with more of them. */
    private static List<String> stackedTexts(FontFace face) {
        String letters = characters(face, IntStream.concat(IntStream.rangeClosed('A', 'Z'),
                IntStream.concat(IntStream.rangeClosed('a', 'z'), IntStream.of(0x237, 0x25CC))));
        String marks = characters(face, IntStream.rangeClosed(0x300, 0x36F).filter(codePoint -> codePoint != 0x34F));
        List<String> texts = new ArrayList<>();
        Random random = new Random(1);
        for (int i = 0; i < marks.length() && !letters.isEmpty(); i++) {
            StringBuilder text = new StringBuilder();
            for (int j = 0; j < marks.length(); j++) {
                StringBuilder cluster = new StringBuilder().append(letters.charAt(random.nextInt(letters.length())))
                        .append(marks.charAt(i)).append(marks.charAt(j));
                for (int k = random.nextInt(4); k > 0; k--) {
                    cluster.append(marks.charAt(random.nextInt(marks.length())));
                }
                while (cluster.length() > 2 && !isUnchanged(cluster.toString())) {
                    cluster.setLength(cluster.length() - 1);
                }
                if (cluster.length() > 2) {
                    text.append(cluster);
                }
            }
            if (!text.isEmpty()) {
                texts.add(text.toString());
            }
        }
        return texts;
    }

    /** Creates texts for {@link #withPrivateCharacters}, where every mark follows several others. */
    static List<String> stackedGlyphs(TableDirectory font, FontFace face) throws FontFormatException {
        GdefTable gdef = GdefTable.read(font.open(GdefTable.TAG));
        List<Integer> marks = IntStream.range(1, Math.min(face.numGlyphs(), 0xFFFE))
                .filter(glyph -> gdef.classOf(glyph) == GdefTable.MARK).boxed().toList();
        List<Integer> accents = characters(face, IntStream.rangeClosed(0x300, 0x345)).chars()
                .mapToObj(face::glyphId).toList();
        List<Integer> letters = characters(face, IntStream.rangeClosed('a', 'z')).chars()
                .mapToObj(face::glyphId).toList();
        Random random = new Random(1);
        List<String> texts = new ArrayList<>();
        for (int mark : marks) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < 40; i++) {
                List<Integer> cluster = new ArrayList<>();
                cluster.add(letters.isEmpty() ? 0 : pick(random, letters));
                for (int j = 1 + random.nextInt(4); j > 0; j--) {
                    cluster.add(pick(random, accents.isEmpty() || random.nextInt(4) == 0 ? marks : accents));
                }
                cluster.add(1 + random.nextInt(cluster.size()), mark);
                cluster.forEach(glyph -> text.appendCodePoint(FIRST_PRIVATE + glyph));
            }
            texts.add(text.toString());
        }
        return texts;
    }

    /** Other fonts can have anchors for certain symbols or scripts only, so this is not required of them. */
    private static void assertAttached(Comparison comparison) {
        assertTrue(comparison.attached > 0 || System.getProperty("comparisonFonts") != null, "No mark is attached");
    }

    /** Tells whether the face attaches marks to base glyphs, and has nothing unsupported in the feature for them. */
    private static boolean hasComparableMarks(TableDirectory font, FontFace face) throws FontFormatException {
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE || font.find(LayoutTable.GPOS_TAG).isEmpty()
                || font.find(GdefTable.TAG).isEmpty()) {
            return false;
        }
        LayoutTable gpos = LayoutTable.read(font.open(LayoutTable.GPOS_TAG));
        Set<Integer> types = lookupTypes(gpos, gpos.lookupIndexes("latn", "ENG ", "mark"));
        if (!types.contains(4) || !Set.of(1, 2, 4, 5).containsAll(types)) {
            return false;
        }
        assertTrue(face.gposMarks("latn", "ENG ").isPresent(), "The marks of this font cannot be used");
        return true;
    }

    /** Creates texts with different letters, so that these can also be kerned across the marks. */
    private static List<String> markedTexts(FontFace face) {
        String letters = characters(face, IntStream.concat(IntStream.rangeClosed('A', 0x17F), IntStream.concat(
                IntStream.rangeClosed(0x1E00, 0x1EFF), IntStream.of(0x237, 0x25CC)))
                .filter(codePoint -> Character.isLetter(codePoint) || codePoint == 0x25CC));
        // The grapheme joiner is left out because HarfBuzz hides it.
        String marks = characters(face, IntStream.rangeClosed(0x300, 0x36F).filter(codePoint -> codePoint != 0x34F));
        List<String> texts = new ArrayList<>();
        Random random = new Random(1);
        for (int i = 0; i < marks.length(); i++) {
            StringBuilder single = new StringBuilder();
            StringBuilder several = new StringBuilder();
            for (int j = 0; j < letters.length(); j++) {
                String cluster = letters.substring(j, j + 1) + marks.charAt(i);
                if (isUnchanged(cluster)) {
                    single.append(cluster);
                }
                cluster += marks.charAt(random.nextInt(marks.length()));
                if (random.nextInt(4) == 0 && isUnchanged(cluster)) {
                    several.append(cluster).append(letters.charAt(random.nextInt(letters.length())));
                }
            }
            texts.addAll(Stream.of(single, several).map(StringBuilder::toString)
                    .filter(text -> !text.isEmpty() && isUnchanged(text)).toList());
        }
        return texts;
    }

    private static boolean isUnchanged(String text) {
        return Normalizer.isNormalized(text, Normalizer.Form.NFC);
    }

    static final int FIRST_PRIVATE = 0xF0000; // stands for glyph 0

    /** Creates texts for {@link #withPrivateCharacters}, where every mark follows some letters and other glyphs. */
    static List<String> markedGlyphs(TableDirectory font, FontFace face) throws FontFormatException {
        GdefTable gdef = GdefTable.read(font.open(GdefTable.TAG));
        List<Integer> marks = new ArrayList<>();
        List<Integer> bases = new ArrayList<>();
        for (int glyph = 1; glyph < Math.min(face.numGlyphs(), 0xFFFE); glyph++) {
            (gdef.classOf(glyph) == GdefTable.MARK ? marks : bases).add(glyph);
        }
        List<Integer> letters = characters(face, IntStream.concat(
                IntStream.rangeClosed('A', 'Z'), IntStream.rangeClosed('a', 'z'))).chars()
                .mapToObj(face::glyphId).toList();
        List<Integer> accents = characters(face, IntStream.rangeClosed(0x300, 0x345)).chars()
                .mapToObj(face::glyphId).toList();
        Random random = new Random(1);
        Collections.shuffle(bases, random);
        List<List<Integer>> clusters = new ArrayList<>();
        for (int base : bases.subList(0, Math.min(bases.size(), 3000))) {
            clusters.add(List.of(base, pick(random, marks)));
            clusters.add(List.of(base, pick(random, accents.isEmpty() ? marks : accents), pick(random, marks)));
        }
        for (int mark : marks) {
            for (int base : letters.isEmpty() ? bases.subList(0, 1) : letters) {
                clusters.add(random.nextInt(4) == 0 ? List.of(base, mark, pick(random, marks)) : List.of(base, mark));
            }
        }
        Collections.shuffle(clusters, random);
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < clusters.size(); i += 100) {
            StringBuilder text = new StringBuilder();
            clusters.subList(i, Math.min(i + 100, clusters.size())).forEach(
                    cluster -> cluster.forEach(glyph -> text.appendCodePoint(FIRST_PRIVATE + glyph)));
            texts.add(text.toString());
        }
        return texts;
    }

    private static int pick(Random random, List<Integer> glyphs) {
        return glyphs.get(random.nextInt(glyphs.size()));
    }

    /** Copies what is necessary to position glyphs, with a new character map. */
    private static byte[] withPrivateCharacters(TableDirectory font, int numGlyphs) throws FontFormatException {
        return RandomFont.sfnt(copyWithPrivateCharacters(
                font, numGlyphs, "GDEF", "GPOS", "glyf", "head", "hhea", "hmtx", "kern", "loca", "maxp"), 0);
    }

    /** Copies some tables if they exist, and adds a new character map. */
    static Map<String, byte[]> copyWithPrivateCharacters(TableDirectory font, int numGlyphs, String... tags)
            throws FontFormatException {
        Map<String, byte[]> tables = new TreeMap<>();
        for (String tag : tags) {
            if (font.find(tag).isPresent()) {
                FontReader table = font.open(tag);
                tables.put(tag, table.readBytes(table.length()));
            }
        }
        int last = Math.min(numGlyphs, 0xFFFE) - 1;
        tables.put("cmap", ByteBuffer.allocate(40).putInt(1).putShort((short) 3).putShort((short) 10).putInt(12)
                .putShort((short) 12).putShort((short) 0).putInt(28).putInt(0).putInt(1)
                .putInt(FIRST_PRIVATE).putInt(FIRST_PRIVATE + last).putInt(0).array());
        return tables;
    }

    /** Without anchors, the marks of this font would be next to the letters, and as wide as them. */
    @Test
    void consolasAttachesWideMarks() throws IOException {
        Path file = markFonts().stream().filter(path -> path.endsWith("consola.ttf")).findFirst().orElse(null);
        Assumptions.assumeTrue(file != null && Files.exists(file), "Consolas is not installed");
        ScaledFont font = new ScaledFont(new FontFile(FontReader.open(file)).face(0), 16);
        TextLine off = TextLine.layOut(font, "x\u0301e\u0301");
        TextLine marked = TextLine.layOut(
                font, "x\u0301e\u0301", Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS);
        assertEquals(2 * marked.advanceWidth(), off.advanceWidth());
        for (int mark : new int[] { 1, 3 }) {
            OutlineBounds letter = marked.glyphs().get(mark - 1).outline().bounds().orElseThrow();
            OutlineBounds accent = marked.glyphs().get(mark).outline().bounds().orElseThrow();
            TextLine.LineGlyph glyph = marked.glyphs().get(mark);
            double center = glyph.originX() - marked.glyphs().get(mark - 1).originX()
                    + (accent.xMin() + accent.xMax()) / 2;
            assertTrue(center > letter.xMin() && center < letter.xMax());
            assertTrue(accent.yMin() + glyph.yPlacement() > letter.yMax());
        }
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
        return Set.of(1, 2).containsAll(lookupTypes(gpos, selectedLookups(system.get(), substitutions)));
    }

    /** Returns the types of all subtables in {@code GPOS}, where extensions count as what they refer to. */
    static Set<Integer> lookupTypes(LayoutTable gpos, BitSet lookups) throws FontFormatException {
        Set<Integer> types = new TreeSet<>();
        for (int index : lookups.stream().toArray()) {
            LayoutTable.Lookup lookup = gpos.lookup(index);
            for (int i = 0; i < lookup.subtableCount(); i++) {
                int type = lookup.type();
                if (type == 9) {
                    FontReader table = lookup.subtable(i);
                    table.readUInt16(); // format
                    type = table.readUInt16();
                }
                types.add(type);
            }
        }
        return types;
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

    @Test
    void detectsWrongMarks() throws IOException {
        RandomFont random = new RandomFont(1);
        Path file = Files.write(directory.resolve("font.ttf"), random.stackedMarkFont(false, false));
        List<String> texts = commonTexts(random);
        FontFile font = new FontFile(FontReader.open(file));
        KerningDiff diff = new KerningDiff(font.directory(0));
        for (MarkPositioning requested : MarkPositioning.values()) {
            List<List<HbShape.Glyph>> reference = harfBuzz.shape(
                    file, 0, "de", false, Substitutions.NONE, requested, texts, directory);
            for (MarkPositioning marks : MarkPositioning.values()) {
                StringBuilder differences = new StringBuilder();
                for (int i = 0; i < texts.size(); i++) {
                    TextLine line = TextLine.layOut(new ScaledFont(font.face(0), 16), FontFallback.NONE, texts.get(i),
                            Kerning.NONE, Substitutions.NONE, marks, "latn", "DEU ", _ -> {});
                    differences.append(diff.compare(texts.get(i), line, List.of(), reference.get(i)));
                }
                assertEquals(marks == requested, differences.isEmpty(), requested + " and " + marks);
            }
        }
    }

    /** A mark in the wrong component is moved by nothing but the difference between two anchors. */
    @Test
    void detectsWrongComponents() throws IOException {
        Path file = ligatureMarkFonts().getFirst();
        Assumptions.assumeTrue(Files.exists(file) && System.getProperty("comparisonFonts") == null,
                file + " is not used");
        FontFile font = new FontFile(FontReader.open(file));
        KerningDiff diff = new KerningDiff(font.directory(0));
        List<HbShape.Glyph> reference = harfBuzz.shape(file, 0, "en", false, Substitutions.STANDARD,
                MarkPositioning.GPOS, List.of("fi\u0327"), directory).getFirst();
        for (String text : List.of("fi\u0327", "f\u0327i")) {
            TextLine line = TextLine.layOut(new ScaledFont(font.face(0), 16), text, Kerning.NONE,
                    Substitutions.STANDARD, MarkPositioning.GPOS);
            String differences = diff.compare(text, line, List.of(), reference);
            assertEquals(text.equals("f\u0327i"), differences.contains("x   -452"), differences);
        }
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
        private int attached; // number of marks in the last comparison
        private int stacked; // number of those that are attached to another mark
        private int components; // number of those that are attached to a component of a ligature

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

        /** Compares lines without attached marks. */
        int compare(List<String> texts, Kerning kerning, Substitutions substitutions, String language,
                    String languageTag) throws FontFormatException {
            return compare(texts, kerning, substitutions, MarkPositioning.NONE, language, languageTag);
        }

        /** Returns the number of adjusted pairs. */
        int compare(List<String> texts, Kerning kerning, Substitutions substitutions, MarkPositioning marks,
                    String language, String languageTag) throws FontFormatException {
            boolean isKerned = kerning != Kerning.NONE;
            List<List<HbShape.Glyph>> reference = harfBuzz.shape(
                    file, index, language, isKerned, substitutions, marks, texts, directory);
            attached = 0;
            stacked = 0;
            components = 0;
            List<String> reports = new ArrayList<>();
            int failures = 0;
            int pairs = 0;
            for (int i = 0; i < texts.size(); i++) {
                List<PairAdjustment> trace = new ArrayList<>();
                TextLine line = TextLine.layOut(new ScaledFont(face, 16), FontFallback.NONE, texts.get(i), kerning,
                        substitutions, marks, "latn", languageTag, trace::add);
                used = line.kerning();
                attached += (int) line.glyphs().stream().filter(glyph -> glyph.attachment().isPresent()).count();
                stacked += (int) line.glyphs().stream().filter(glyph -> isStacked(line, glyph)).count();
                components += (int) line.glyphs().stream().filter(glyph -> component(glyph).isPresent()).count();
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
                        + kerning + ", substitutions " + substitutions + ", marks " + marks + ", language " + language
                        + "\nTo repeat, add a text to this command: "
                        + ExternalProcess.describe(harfBuzz.command(
                                file, index, language, isKerned, substitutions, marks)) + "\n\n"
                        + String.join("\n\n", reports));
            }
            return pairs;
        }
    }
}
