package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposVariationsTest.attachment;
import static com.zergatul.font.ttf.GposVariationsTest.varyingAdvance;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines of variable fonts at other settings than the default ones.
 *
 * <p>All fonts have 1000 units per em and are used at 100 pixels per em. Glyph 1 is a box that is 200 units high and
 * 100 wide, or 200 at the greatest weight. Glyph 2 is always 300 wide. Glyph 3 is malformed at the greatest weight. All
 * have an advance of 600, to which this weight adds 100, -60 and 0. Glyph 4 is the ligature of 1 and 2 with an advance
 * of 600 or 800. Glyphs 5 and 6 are marks with the outline of a small box. Glyph 5 can be attached to 1, 4 and 6 by its
 * anchor at 10, 20. The other ones are at 100, 200, and 30, 40 and 50 units further to the right at the greatest
 * weight. The kerning between 1 and 2 is -50 or -40, and small capitals move the end of glyph 1 by 5 or 25.
 */
class VariableTextTest {

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final int SIZE = 100;

    private static final String ACUTE = "\u0301"; // glyph 5
    private static final String CIRCUMFLEX = "\u0302"; // glyph 6

    // One font

    @Test
    void everythingComesFromTheInstance() throws FontFormatException {
        FontFace face = face("abc");
        for (boolean isBold : new boolean[] { false, true, false }) { // They do not affect each other.
            ScaledFont font = new ScaledFont(face.instance(isBold ? BOLD : VariationSettings.DEFAULT), SIZE);
            List<PairAdjustment> trace = new ArrayList<>();
            TextLine line = TextLine.layOut(font, FontFallback.NONE, "aba", Kerning.GPOS,
                    Substitutions.NONE.withLowercaseSmallCaps(true), "latn", "dflt", trace::add);
            assertSame(font.instance(), line.runs().getFirst().font().instance());
            int[] advances = isBold ? new int[] { 700, 540, 700 } : new int[] { 600, 600, 600 };
            int[] pens = isBold ? new int[] { 0, 685, 1225 } : new int[] { 0, 555, 1155 };
            for (int i = 0; i < 3; i++) {
                LineGlyph glyph = line.glyphs().get(i);
                assertEquals(advances[i], glyph.advanceWidth());
                assertEquals(pens[i], glyph.x());
                assertEquals(i == 1 ? 300 : isBold ? 200 : 100, glyph.outline().bounds().orElseThrow().xMax());
            }
            assertEquals(isBold ? -40 : -50, line.glyphs().getFirst().kerning());
            assertEquals(isBold ? 25 : 5, line.glyphs().getFirst().positioning().xAdvance());
            assertEquals(List.of(isBold ? -40 : -50), trace.stream().map(pair -> pair.leftValue().xAdvance()).toList());
            assertEquals(isBold ? 195 : 176, line.advanceWidth(), 1e-9);

            PlacedTextLine placed = line.place(3.25, 50, UNRESTRICTED);
            assertBounds(3.25, 30, isBold ? 145.75 : 128.75, 50, placed.inkBounds());
            assertEquals(3.25 + pens[1] / 10.0, placed.glyphs().get(1).originX(), 1e-9);
            // The height of the line does not follow the axes.
            assertEquals(new ScaledFont(face, SIZE).lineMetrics(), font.lineMetrics());
            assertEquals(50 - font.lineMetrics().ascender(), placed.logicalBounds().top());
        }
    }

    /** Every mask has to cover the area of the outline of the instance, at the place where the instance ends. */
    @Test
    void drawsTheInstance() throws FontFormatException {
        FontFace face = face("abc");
        List<Double> areas = new ArrayList<>();
        List<Integer> lefts = new ArrayList<>();
        TextLine.layOut(new ScaledFont(face.instance(BOLD), SIZE), "aa").place(0, 0, UNRESTRICTED)
                .draw(new ReferenceSupersamplingRasterizer(4), (_, placed) -> {
                    double sum = 0;
                    for (byte coverage : placed.mask().coverage()) {
                        sum += Byte.toUnsignedInt(coverage) / 255.0;
                    }
                    areas.add(sum);
                    lefts.add(placed.left());
                });
        assertEquals(List.of(400.0, 400.0), areas);
        assertEquals(70, lefts.get(1) - lefts.get(0));
    }

    @Test
    void marksFollowTheAnchorsOfTheInstance() throws FontFormatException {
        FontFace face = face("abc");
        for (boolean isBold : new boolean[] { false, true }) {
            FontInstance instance = face.instance(isBold ? BOLD : VariationSettings.DEFAULT);
            // Relative to the glyph before, which is a base glyph, a ligature or another mark
            for (Map.Entry<String, Integer> test : Map.of(
                    "a" + ACUTE, 120, "ab" + ACUTE, 130, "a" + CIRCUMFLEX + ACUTE, 140).entrySet()) {
                TextLine line = TextLine.layOut(new ScaledFont(instance, SIZE), test.getKey() + "a", Kerning.NONE,
                        Substitutions.STANDARD, MarkPositioning.GPOS_STACKED);
                int index = line.glyphs().size() - 2;
                LineGlyph mark = line.glyphs().get(index);
                LineGlyph base = line.glyphs().get(mark.attachment().orElseThrow().base());
                assertEquals(index - 1, mark.attachment().get().base());
                assertEquals(isBold ? test.getValue() : 90, mark.originX() - base.originX(), test.getKey());
                assertEquals(180, mark.yPlacement());
                assertTrue(mark.isZeroWidthMark());
                int advance = !isBold ? 600 : base.glyphId() == 4 ? 800 : 700;
                assertEquals(advance, line.glyphs().getLast().x());
            }
        }
    }

    /** Adjustments are rounded to whole units, but nothing is rounded to pixels. */
    @Test
    void positionsBetweenTheMastersAreRoundedOnce() throws FontFormatException {
        FontInstance instance = face("abc").instance(VariationSettings.DEFAULT.with("wght", 587.5)); // 0.375
        TextLine line = TextLine.layOut(new ScaledFont(instance, 7), "ab" + "a" + ACUTE, Kerning.GPOS,
                Substitutions.NONE, MarkPositioning.GPOS);
        assertEquals(List.of(638, 578, 638), // 37.5 and -22.5
                line.glyphs().stream().limit(3).map(LineGlyph::advanceWidth).toList());
        assertEquals(-46, line.glyphs().getFirst().kerning()); // -50 + 3.75
        LineGlyph mark = line.glyphs().getLast();
        assertEquals(101, mark.originX() - line.glyphs().get(2).originX()); // 111.25 - 10
        assertEquals(0.007 * (638 - 46 + 578 + 638), line.advanceWidth(), 1e-12);
        assertEquals(137.5, line.glyphs().getFirst().outline().bounds().orElseThrow().xMax());
    }

    @Test
    void scaledFontsHaveTheMetricsOfTheInstance() throws FontFormatException {
        FontFace face = face("abc");
        FontInstance bold = face.instance(BOLD);
        ScaledFont font = new ScaledFont(bold, SIZE);
        assertSame(face, font.face());
        assertEquals(70, font.metrics(1).orElseThrow().advanceWidth(), 1e-9);
        assertEquals(font.metrics(1), font.metrics(bold.outline(1)));
        assertEquals(60, new ScaledFont(face, SIZE).metrics(1).orElseThrow().advanceWidth(), 1e-9);
        assertNotEquals(new ScaledFont(face, SIZE), font);
        assertEquals(new ScaledFont(face, SIZE),
                new ScaledFont(face.instance(VariationSettings.DEFAULT.with("wght", 400)), SIZE));
        assertThrows(NullPointerException.class, () -> new ScaledFont((FontInstance) null, SIZE));
    }

    /** It neither needs outlines nor axes, unlike all others. */
    @Test
    void everyFaceHasADefaultInstance() throws FontFormatException {
        FontFace face = face("abc");
        assertSame(face.defaultInstance(), face.instance(VariationSettings.DEFAULT));
        assertNotSame(face.defaultInstance(), face.withOutlines(CffFaceTest::empty).defaultInstance());
        assertEquals(1, face.defaultInstance().coordinates().axisCount());
        Map<String, byte[]> tables = tables("abc");
        tables.put("CFF2", new byte[4]);
        FontFace broken = FontFaceTest.face(tables);
        assertThrows(FontFormatException.class, () -> broken.instance(VariationSettings.DEFAULT));
        assertThrows(FontFormatException.class, () -> broken.defaultInstance().outline(1));
        assertEquals(0, TextLine.layOut(new ScaledFont(broken, SIZE), "").advanceWidth());
        tables.remove("fvar");
        assertEquals(0, FontFaceTest.face(tables).defaultInstance().coordinates().axisCount());
    }

    // Fallback fonts

    /** Both fonts only differ in their characters, so any mix-up would show the wrong design. */
    @Test
    void bothFontsHaveTheirOwnInstance() throws FontFormatException {
        FontFace primary = face("abc");
        FontFace other = face("xyz");
        for (int i = 0; i < 4; i++) {
            boolean isBold = (i & 1) != 0;
            boolean isOtherBold = (i & 2) != 0;
            FontInstance instance = primary.instance(isBold ? BOLD : VariationSettings.DEFAULT);
            FontInstance fallback = other.instance(isOtherBold ? BOLD : VariationSettings.DEFAULT);
            TextLine line = layOut(instance, FontFallback.ofInstances(fallback), "abxyx" + ACUTE + "abxy");
            // The mark comes from the primary font, where it has no base glyph.
            assertEquals(List.of(instance, fallback, instance, fallback),
                    line.runs().stream().map(run -> run.font().instance()).toList());
            assertSame(line.runs().get(0).font(), line.runs().get(2).font());
            assertSame(line.runs().get(1).font(), line.runs().get(3).font());
            double pair = isBold ? 120 : 115; // 700 - 40 + 540, or 600 - 50 + 600
            double otherPair = isOtherBold ? 120 : 115;
            double single = isOtherBold ? 70 : 60;
            double[] starts = { 0, pair, pair + otherPair + single, 2 * pair + otherPair + single };
            for (int j = 0; j < starts.length; j++) {
                assertEquals(starts[j], line.runs().get(j).x(), 1e-9);
            }
            assertEquals(2 * pair + 2 * otherPair + single, line.advanceWidth(), 1e-9);
            for (LineGlyph glyph : line.glyphs()) {
                boolean isGlyphBold = glyph.font().face() == primary ? isBold : isOtherBold;
                if (glyph.glyphId() == 1) {
                    assertEquals(isGlyphBold ? 200 : 100, glyph.outline().bounds().orElseThrow().xMax());
                    assertEquals(isGlyphBold ? 700 : 600, glyph.advanceWidth());
                }
            }
        }
    }

    @Test
    void marksStayWithTheirBaseInTheFallbackInstance() throws FontFormatException {
        FontFace primary = face("abc");
        FontInstance fallback = face("xyz").instance(BOLD);
        TextLine line = layOut(primary.defaultInstance(), FontFallback.ofInstances(fallback)
                .with(FallbackStrategy.COMBINING_SEQUENCE), "a" + ACUTE + "x" + ACUTE + "a");
        assertEquals(List.of(primary.defaultInstance(), fallback, primary.defaultInstance()),
                line.runs().stream().map(run -> run.font().instance()).toList());
        assertEquals(90, line.glyphs().get(1).originX());
        assertEquals(120, line.glyphs().get(3).originX());
        assertEquals(130, line.runs().getLast().x(), 1e-9);
    }

    @Test
    void facesWithoutASelectionUseTheirDefault() throws FontFormatException {
        FontInstance primary = face("abc").instance(BOLD);
        FontFace other = face("xyz");
        for (FontFallback fallback : List.of(
                FontFallback.of(other), _ -> List.of(other), FontFallback.ofInstances(other.defaultInstance()))) {
            TextLine line = layOut(primary, fallback, "ax");
            assertSame(other.defaultInstance(), line.glyphs().getLast().font().instance());
            assertEquals(130, line.advanceWidth(), 1e-9);
        }
    }

    /** One line never mixes several instances of a face. */
    @Test
    void everyFaceHasOnlyOneInstance() throws FontFormatException {
        FontFace primary = face("abc");
        FontFace other = face("xyz");
        FontInstance bold = other.instance(BOLD);
        List<FontFace> requests = new ArrayList<>();
        FontFallback changing = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(primary, other);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                requests.add(face);
                return requests.size() == 1 ? bold : face.defaultInstance();
            }
        };
        TextLine line = layOut(primary.instance(BOLD), changing.with(FallbackStrategy.COMBINING_SEQUENCE),
                "xaya" + ACUTE + "x" + ACUTE + "y?");
        assertEquals(List.of(other), requests); // The primary font already has one, although it is also a candidate.
        for (LineGlyph glyph : line.glyphs()) {
            assertFalse(glyph.font().instance().coordinates().isDefault());
        }
        requests.clear();
        layOut(primary.defaultInstance(), changing, "abc?");
        assertEquals(List.of(), requests);

        // The first one counts.
        line = layOut(primary.defaultInstance(), FontFallback.ofInstances(bold, other.defaultInstance()), "xax");
        assertSame(bold, line.runs().getFirst().font().instance());
        assertSame(bold, line.runs().getLast().font().instance());
    }

    /** Glyph IDs are the same in all instances, but neither the outlines nor the metrics are. */
    @Test
    void glyphsAreSharedWithinAnInstance() throws FontFormatException {
        FontFace face = face("abc");
        FontInstance bold = face.instance(BOLD);
        TextLine line = layOut(face("xyz").defaultInstance(), FontFallback.ofInstances(bold), "axbxa");
        assertSame(line.glyphs().get(0).outline(), line.glyphs().get(4).outline());
        assertSame(line.glyphs().get(1).outline(), line.glyphs().get(3).outline());
        // Both fonts use glyph ID 1, but at different weights.
        assertNotSame(line.glyphs().get(0).outline(), line.glyphs().get(1).outline());
        assertEquals(List.of(700, 600, 540, 600, 700),
                line.glyphs().stream().map(LineGlyph::advanceWidth).toList());

        LayoutGlyphs glyphs = new LayoutGlyphs();
        for (FontInstance instance : List.of(face.defaultInstance(), bold)) {
            LayoutGlyphs.Entry entry = glyphs.get(instance, 1);
            assertSame(entry, glyphs.get(instance, 1));
            assertEquals(instance == bold ? 700 : 600, entry.advanceWidth());
            assertEquals(instance == bold ? 200 : 100, entry.outline().bounds().orElseThrow().xMax());
        }
        assertNotSame(glyphs.get(face.defaultInstance(), 1), glyphs.get(bold, 1));
    }

    /** The library keeps nothing between lines. */
    @Test
    void linesDoNotAffectEachOther() throws FontFormatException {
        FontFace primary = face("abc");
        FontFace other = face("xyz");
        String text = "abxy" + ACUTE + "a" + ACUTE;
        List<String> expected = new ArrayList<>();
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) { // with new faces
            expected.add(describe(layOut(face("abc").instance(settings),
                    FontFallback.ofInstances(face("xyz").instance(settings)), text)));
        }
        assertNotEquals(expected.getFirst(), expected.getLast());
        for (int i = 0; i < 6; i++) {
            VariationSettings settings = i % 2 == 0 ? VariationSettings.DEFAULT : BOLD;
            assertEquals(expected.get(i % 2), describe(layOut(primary.instance(settings),
                    FontFallback.ofInstances(other.instance(settings)), text)));
        }
    }

    // Problems

    @Test
    void reportsUnusableInstances() throws FontFormatException {
        FontFace primary = face("abc");
        FontFace other = face("xyz");
        FontFallback wrong = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(other);
            }

            @Override
            public FontInstance instance(FontFace face) {
                return primary.defaultInstance();
            }
        };
        assertThrows(IllegalStateException.class, () -> layOut(primary.defaultInstance(), wrong, "ax"));

        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", fvar());
        tables.put("gvar", new byte[1]);
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'x', 2 } }));
        FontFace unsupported = FontFaceTest.face(tables);
        FontFallback failing = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(unsupported);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                return face.instance(BOLD);
            }
        };
        layOut(primary.defaultInstance(), failing, "a"); // not needed
        String message = assertThrows(FontFormatException.class,
                () -> layOut(primary.defaultInstance(), failing, "ax")).getMessage();
        assertTrue(message.contains("gvar"), message);
        assertEquals(2, layOut(primary.instance(BOLD), FontFallback.of(unsupported), "ax").runs().size());
    }

    @Test
    void glyphsCanBeMalformedInOneInstance() throws FontFormatException {
        FontFace face = face("abc");
        FontInstance bold = face.instance(BOLD);
        for (int i = 0; i < 2; i++) {
            assertEquals(180, layOut(face.defaultInstance(), FontFallback.NONE, "cac").advanceWidth(), 1e-9);
            assertThrows(FontFormatException.class, () -> layOut(bold, FontFallback.NONE, "ac"));
            assertEquals(70, layOut(bold, FontFallback.NONE, "a").advanceWidth(), 1e-9);
            assertThrows(FontFormatException.class, () -> layOut(
                    face("xyz").defaultInstance(), FontFallback.ofInstances(bold), "xc"));
        }
    }

    /** Each table only affects its own part, and the others still follow the axes. */
    @Test
    void unusableVariationsKeepTheirDefaults() throws FontFormatException {
        Map<String, byte[]> tables = tables("abc");
        tables.put("HVAR", new byte[3]);
        TextLine line = layOut(FontFaceTest.face(tables).instance(BOLD), FontFallback.NONE, "ab" + "a" + ACUTE);
        assertEquals(600, line.glyphs().getFirst().advanceWidth());
        assertEquals(-40, line.glyphs().getFirst().kerning());
        assertEquals(200, line.glyphs().getFirst().outline().bounds().orElseThrow().xMax());
        assertEquals(120, line.glyphs().getLast().originX() - line.glyphs().get(2).originX());

        tables = tables("abc");
        byte[] gdef = tables.get("GDEF");
        tables.put("GDEF", ByteBuffer.wrap(gdef.clone()).putInt(14, gdef.length + 1).array()); // only the store
        FontFace face = FontFaceTest.face(tables);
        assertTrue(face.gposVariationProblem().isPresent());
        line = layOut(face.instance(BOLD), FontFallback.NONE, "ab" + "a" + ACUTE);
        assertEquals(700, line.glyphs().getFirst().advanceWidth());
        assertEquals(-50, line.glyphs().getFirst().kerning());
        assertEquals(90, line.glyphs().getLast().originX() - line.glyphs().get(2).originX());
        assertTrue(line.glyphs().getLast().isZeroWidthMark());
    }

    // Helpers

    private static TextLine layOut(FontInstance instance, FontFallback fallback, String text)
            throws FontFormatException {
        return TextLine.layOut(new ScaledFont(instance, SIZE), fallback, text, Kerning.GPOS, Substitutions.NONE,
                MarkPositioning.GPOS_STACKED, "latn", "dflt", _ -> {});
    }

    private static String describe(TextLine line) {
        StringBuilder text = new StringBuilder();
        for (LineGlyph glyph : line.glyphs()) {
            text.append(glyph.run().x()).append(' ').append(glyph.glyphId()).append(' ').append(glyph.originX())
                    .append(' ').append(glyph.yPlacement()).append(' ').append(glyph.advance()).append(' ')
                    .append(CffFaceTest.path(glyph.outline())).append('\n');
        }
        return text.append(line.advanceWidth()).toString();
    }

    private static void assertBounds(
            double left, double top, double right, double bottom, Optional<PixelBounds> actual) {
        PixelBounds bounds = actual.orElseThrow();
        assertArrayEquals(new double[] { left, top, right, bottom },
                new double[] { bounds.left(), bounds.top(), bounds.right(), bounds.bottom() }, 1e-9);
    }

    private static FontFace face(String letters) throws FontFormatException {
        return FontFaceTest.face(tables(letters));
    }

    /** @param letters characters for the glyphs from 1 on. All fonts have the marks. */
    private static Map<String, byte[]> tables(String letters) {
        double[][] regions = { { 0, 1, 1 } };
        String mark = "0 0 rmoveto 20 hlineto 20 vlineto -20 hlineto";
        String wide = "0 0 rmoveto 300 hlineto 200 vlineto -300 hlineto";
        Cff2Builder outlines = Cff2FaceTest.builder("",
                "0 0 rmoveto 100 100 1 blend hlineto 200 vlineto -100 -100 1 blend hlineto", wide,
                "32000 1000 1 blend hmoveto", wide, mark, mark)
                .store(Cff2Builder.store(1, regions, new int[] { 0 }));
        int count = outlines.glyphCount();
        Map<String, byte[]> tables = CffFaceTest.tables(1000, "CFF2", 1, outlines.build());
        tables.put("maxp", MaxpTableTest.table(0x00005000, count, 6));
        tables.put("hhea", HheaTableTest.validTable(1).array()); // All glyphs have the same advance.
        tables.put("hmtx", new Data().int16(600).bytes(new byte[2 * count]).toArray());
        tables.put("HVAR", VariationBuilder.hvar(VariationBuilder.store(1, regions, VariationBuilder.list(
                1, new int[] { 0 }, new int[] { 0 }, new int[] { 100 }, new int[] { -60 }, new int[] { 0 },
                new int[] { 200 }, new int[] { 0 }, new int[] { 0 }))));
        tables.put("fvar", fvar());
        tables.put("cmap", TextLineTest.cmap(new int[][] { { letters.charAt(0), 1 }, { letters.charAt(1), 2 },
                { letters.charAt(2), 3 }, { ACUTE.charAt(0), 5 }, { CIRCUMFLEX.charAt(0), 6 } }));
        tables.put("GDEF", VariationBuilder.withStore(GposKerningTest.gdef(), GposVariationsTest.STORE));
        byte[] pairs = new Data().bytes(words(1, 2, -50, 8)).bytes(VariationBuilder.variationIndex(0, 1)).toArray();
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("kern", feature(0)), tagged("mark", feature(2, 3)), tagged("mkmk", feature(4)),
                        tagged("smcp", feature(1))),
                offsets(lookup(2, 0, GposKerningTest.glyphPairs(0x44, 0, coverage(1), pairs)),
                        lookup(1, 0, varyingAdvance(2)), lookup(4, 0, attachment(1, 3, false)),
                        lookup(5, 0, attachment(4, 4, true)), lookup(6, 0, attachment(6, 5, false)))));
        tables.put("GSUB", GsubSubstitutionTest.gsub(lookup(4, 0, ligatures(new int[] { 4, 1, 2 }))));
        return tables;
    }

    private static byte[] fvar() {
        return FvarTableTest.table(false, List.of(new Axis("wght", 100, 400, 900, 0, 256)));
    }
}
