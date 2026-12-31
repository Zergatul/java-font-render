package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.attachments;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with hinted glyphs. The font has 1000 units per em and is mostly used at 16 pixels per em. All advance widths
 * are 600 units, which are 9.6 pixels, or 10 after hinting.
 */
class HintedLineTest {

    private static final int BOX = 1; // "a", from 100 to 500 and up to 700, with rounded sides
    private static final int PLAIN = 2; // "b", from 50 to 350 and up to 500, without instructions
    private static final int WIDE = 3; // "w", with an advance width of 13 pixels
    private static final int BROKEN = 4; // "x"
    private static final int ACCENT = 5; // U+0301, from -200 to -50 and up to 150
    private static final int FAR = 6; // "f", with a point at 500 pixels
    private static final int VAST = 7; // "v", with an advance width of 500 pixels
    private static final int EMPTY = 8; // " "
    private static final int EMOJI = 9; // "e", a plain glyph like "a" with the layers "a" and "b"
    private static final int DASH = 10; // "-", without any height after hinting, but with drop-out control
    private static final int RAISED = 11; // "r", which the font moves by 40, 90 and changes the advance by 100
    private static final int FIRST_LOOP = 12; // "A" to "J", which never end
    private static final int LOOPS = 10;

    private static final String ACUTE = "\u0301";
    private static final String EVERYTHING = "ab w" + ACUTE + "xa" + ACUTE + ACUTE + "fver-ba e\uFE0Eaxr";

    private static final int[] SQUARE = { 100, 0, 500, 0, 500, 700, 100, 700 };
    private static final String ROUND = "SVTCA[0] PUSHB 0 MDAP[1] PUSHB 2 MDRP[01101] IUP[0] "
            + "SVTCA[1] PUSHB 0 MDAP[1] PUSHB 1 MDRP[01101] IUP[1]";

    /** There are no small capitals, but this moves "r". */
    private static final Substitutions SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);

    private static final int RED = 0xFFFF0000;
    private static final GlyphColors COLORS = new GlyphColors(0xFF102030);
    private static final Rasterizer SAMPLES = new ReferenceSupersamplingRasterizer(4);
    private static final Rasterizer MONOCHROME = new HintedMonochromeRasterizer(SAMPLES);

    private final HintCache cache = new HintCache(8, 1 << 20);

    // Advance widths and positions

    @Test
    void movesByWholePixels() throws FontFormatException {
        TextLine unhinted = layOut(font(16), "abwb a");
        TextLine line = unhinted.hinted(cache);
        assertTrue(line.isHinted());
        assertEquals(new RunHinting(false, Optional.empty()), line.runs().getFirst().hinting().orElseThrow());
        // The kerning of -100 units after "a" is -1.6 pixels, and is rounded on its own.
        assertEquals(List.of(0L, 8L, 18L, 31L, 41L, 51L), line.glyphs().stream().map(glyph -> fit(glyph).x()).toList());
        assertEquals(List.of(10L, 10L, 13L, 10L, 10L, 10L),
                line.glyphs().stream().map(glyph -> fit(glyph).advanceWidth()).toList());
        assertEquals(61, line.advanceWidth());
        assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.hinted().isPresent()));

        // The layout itself is the same.
        assertEquals(6 * 9.6 - 1.6, unhinted.advanceWidth(), 1e-9);
        assertFalse(unhinted.isHinted());
        for (int i = 0; i < line.glyphs().size(); i++) {
            LineGlyph glyph = line.glyphs().get(i);
            assertEquals(unhinted.glyphs().get(i),
                    glyph.with(unhinted.runs().getFirst(), Optional.empty()));
            assertSame(line.runs().getFirst(), glyph.run());
        }
        PlacedTextLine placed = line.place(0, 0, UNRESTRICTED);
        assertEquals(61, placed.logicalBounds().right());
        assertEquals(List.of(8.0, 10.0, 10.0), values(placed.glyphs().get(1)));
        assertEquals(List.of(0.0, 10.0, 8.0), values(placed.glyphs().getFirst()));
        assertEquals(-2, placed.glyphs().getFirst().kerning());
    }

    private static List<Double> values(PlacedGlyph glyph) {
        return List.of(glyph.x(), glyph.advanceWidth(), glyph.advance());
    }

    /** The start is rounded only once, so the distances between glyphs do not depend on it. */
    @Test
    void roundsTheStartOfTheLineOnce() throws FontFormatException {
        TextLine line = layOut(font(16), "abb").hinted(cache);
        for (GlyphPositioning positioning : List.of(
                UNRESTRICTED, new SubpixelPositioning(4, 4), new SubpixelPositioning(1, 1))) {
            for (double[] start : new double[][] {
                    { 0, 0, 0, 0 }, { 0.49, 7.49, 0, 7 }, { 0.5, 7.5, 1, 8 }, { -0.5, -0.5, 0, 0 },
                    { -3.51, -3.51, -4, -4 } }) {
                PlacedTextLine placed = line.place(start[0], start[1], positioning);
                int expected = (int) start[2];
                for (PlacedGlyph glyph : placed.glyphs()) {
                    assertEquals(pixel(expected, (int) start[3]), glyph.position());
                    assertEquals(start[0] + expected - (int) start[2], glyph.x(), 1e-12); // still the ideal one
                    expected += (int) glyph.advance();
                }
                assertEquals(expected, (int) start[2] + 28);
            }
        }
    }

    @Test
    void roundsAdjustmentsSeparately() throws FontFormatException {
        // "r" is moved by 0.64, 1.44 and changes its advance by 1.6, and the kerning after it is -1.6. After "b", it is
        // only -0.32.
        TextLine line = layOut(font(16), "barb").hinted(cache);
        assertEquals(List.of(0L, 10L, 20L, 30L), line.glyphs().stream().map(glyph -> fit(glyph).x()).toList());
        GridFit raised = fit(line.glyphs().get(2));
        assertEquals(List.of(10L, -2L, 2L, 21L, 1L), List.of(raised.advanceWidth(), raised.kerning(),
                raised.positioning(), raised.originX(), raised.originY()));
        assertEquals(40, line.advanceWidth());
        PlacedGlyph glyph = line.place(0, 30, UNRESTRICTED).glyphs().get(2);
        assertEquals(List.of(20.0, 21.0, 29.0, 10.0),
                List.of(glyph.x(), glyph.originX(), glyph.originY(), glyph.advance()));
        assertEquals(pixel(21, 29), glyph.position());
        // At twice the size, nothing disappears.
        assertEquals(List.of(0L, 18L, 37L),
                layOut(font(32), "bar").hinted(cache).glyphs().stream().map(other -> fit(other).x()).toList());
    }

    @Test
    void marksKeepTheirDistance() throws FontFormatException {
        TextLine line = layOut(font(16), "ba" + ACUTE + ACUTE + "b").hinted(cache);
        LineGlyph first = line.glyphs().get(2);
        LineGlyph second = line.glyphs().get(3);
        assertTrue(first.isZeroWidthMark() && first.attachment().isPresent() && second.attachment().isPresent());
        // The first mark belongs to 300 + 125, 750 of the base glyph, and the second one is 210 higher.
        assertEquals(425, first.originX() - line.glyphs().get(1).originX());
        assertEquals(List.of(10L + 7, 12L), List.of(fit(first).originX(), fit(first).originY()));
        assertEquals(List.of(10L + 7, 12L + 3), List.of(fit(second).originX(), fit(second).originY()));
        // The kerning of "ab" skips the marks, which do not take up any space.
        assertEquals(List.of(0L, 10L, 18L, 18L, 18L),
                line.glyphs().stream().map(glyph -> fit(glyph).x()).toList());
        assertEquals(0, line.place(0, 0, UNRESTRICTED).glyphs().get(2).advance());
        assertEquals(28, line.advanceWidth());
    }

    @Test
    void marksWithoutABaseGlyphStayAtThePen() throws FontFormatException {
        TextLine line = layOut(font(16), "b" + ACUTE + "b").hinted(cache);
        assertEquals(List.of(0L, 10L, 10L), line.glyphs().stream().map(glyph -> fit(glyph).originX()).toList());
        assertEquals(20, line.advanceWidth());
    }

    @Test
    void letterSpacingIsAddedUpBeforeRounding() throws FontFormatException {
        LayoutSettings settings = new LayoutSettings(Kerning.GPOS, SMALL_CAPS, MarkPositioning.GPOS_STACKED);
        for (double distance : new double[] { 0.3, -0.3, 0.5, 2 }) {
            for (double start : new double[] { 0, 0.4, -7.25 }) {
                TextLine line = TextLine.layOut(font(16), SegmentedText.of("bba" + ACUTE + ACUTE + "bwbxb b"),
                        settings.withLetterSpacing(distance)).hinted(cache);
                int[] gaps = { 0, 1, 2, 2, 2, 3, 4, 5, 6, 7, 8, 9 };
                PlacedTextLine placed = line.place(start, 0, UNRESTRICTED);
                for (int i = 0; i < gaps.length; i++) {
                    LineGlyph glyph = line.glyphs().get(i);
                    PlacedGlyph own = placed.glyphs().get(i);
                    double origin = start + fit(glyph).originX() + gaps[i] * distance;
                    assertEquals(origin, own.originX(), 1e-9);
                    assertEquals(0, own.position().fractionX());
                    assertTrue(Math.abs(own.position().x() - origin) <= 0.5 + 1e-9);
                }
                // The marks keep their whole distance to the letter, and so does everything without a gap.
                assertEquals(7, placed.glyphs().get(3).position().x() - placed.glyphs().get(2).position().x());
                assertEquals(placed.glyphs().get(3).position().x(), placed.glyphs().get(4).position().x());
                double natural = layOut(font(16), "bba" + ACUTE + ACUTE + "bwbxb b").hinted(cache).advanceWidth();
                assertEquals(natural + 9 * distance, line.advanceWidth(), 1e-9);
                assertEquals(start + line.advanceWidth(), placed.logicalBounds().right(), 1e-9);
                assertEquals(start + line.advanceWidth(),
                        placed.glyphs().getLast().x() + placed.glyphs().getLast().advance(), 1e-9);
            }
        }
    }

    @Test
    void handlesEmptyLines() throws FontFormatException {
        TextLine line = layOut(font(16), "").hinted(cache);
        assertEquals(List.of(), line.glyphs());
        assertEquals(0, line.advanceWidth());
        assertFalse(line.isHinted());
        assertEquals(0, cache.sizeCount());
        TextLine space = layOut(font(16), " ").hinted(cache);
        assertEquals(10, space.advanceWidth());
        assertEquals(Optional.empty(), space.place(0, 0, UNRESTRICTED).inkBounds());
        space.place(0, 0, UNRESTRICTED).draw(MONOCHROME, (_, _) -> fail());
    }

    // Programs that run once

    @Test
    void repeatedLettersAreHintedOnce() throws FontFormatException {
        for (HintCache hints : List.of(cache, new HintCache(0, 0))) {
            TextLine line = layOut(font(16), "abaxaxb").hinted(hints);
            assertSame(hinted(line, 0), hinted(line, 2));
            assertSame(hinted(line, 0), hinted(line, 4));
            assertSame(hinted(line, 1), hinted(line, 6));
            assertSame(fit(line.glyphs().get(3)).problem(), fit(line.glyphs().get(5)).problem());
        }
        assertEquals(List.of(1, 1, 3), List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount()));
    }

    @Test
    void laterLinesUseTheCache() throws FontFormatException {
        ScaledFont font = font(16);
        TextLine first = layOut(font, "ab").hinted(cache);
        TextLine second = layOut(font, "ba").hinted(cache);
        assertSame(hinted(first, 0), hinted(second, 1));
        assertSame(hinted(first, 1), hinted(second, 0));
        TextLine other = layOut(new ScaledFont(font.instance(), 17), "a").hinted(cache);
        assertNotSame(hinted(first, 0), hinted(other, 0));
        assertEquals(List.of(1, 2, 3), List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount()));
    }

    // Problems

    @Test
    void brokenGlyphsDoNotAffectOthers() throws FontFormatException {
        TextLine expected = layOut(font(16), "aba").hinted(cache);
        TextLine line = layOut(font(16), "axbfva").hinted(cache);
        assertEquals(List.of(true, false, true, false, false, true),
                line.glyphs().stream().map(glyph -> glyph.hinted().isPresent()).toList());
        assertPoints(hinted(expected, 0), hinted(line, 0));
        assertPoints(hinted(expected, 1), hinted(line, 2));
        assertPoints(hinted(expected, 0), hinted(line, 5));
        assertProblem("glyph 4: glyph program, byte 0 (POP)", line.glyphs().get(1));
        assertProblem("glyph 6: the instructions move points too far away", line.glyphs().get(3));
        assertProblem("glyph 7: the instructions change the advance width too much", line.glyphs().get(4));

        // They have the rounded advance width, and their own outline at a whole pixel.
        assertEquals(List.of(0L, 10L, 20L, 30L, 40L, 50L),
                line.glyphs().stream().map(glyph -> fit(glyph).x()).toList());
        PlacedTextLine placed = line.place(0.3, 0.3, UNRESTRICTED);
        assertEquals(pixel(10, 0), placed.glyphs().get(1).position());
        for (Rasterizer rasterizer : List.of(SAMPLES, MONOCHROME)) {
            List<PlacedMask> masks = new ArrayList<>();
            placed.draw(rasterizer, (_, mask) -> masks.add(mask));
            FaceOutline outline = line.glyphs().get(1).outline();
            assertMask(SAMPLES.rasterizeAt(outline, 0.016, pixel(10, 0)), masks.get(1));
        }
    }

    private static void assertProblem(String expected, LineGlyph glyph) {
        String problem = fit(glyph).problem().orElseThrow();
        assertTrue(problem.contains(expected), problem);
    }

    /** They run once for the line, and all glyphs then look like those of the unhinted one. */
    @Test
    void brokenFontProgramsLeaveTheLineUnhinted() throws FontFormatException {
        for (String tag : new String[] { "fpgm", "prep" }) {
            for (String program : new String[] { "POP", "PUSHW -3 JMPR", "x91" }) {
                TextLine unhinted = layOut(scaled(builder().table(tag, HintAssembler.bytes(program)), 16), EVERYTHING);
                TextLine line = unhinted.hinted(cache);
                assertFalse(line.isHinted(), tag + ": " + program);
                String problem = line.runs().getFirst().hinting().orElseThrow().problem().orElseThrow();
                assertTrue(problem.contains(tag), problem);
                assertSameDrawing(unhinted, line);
                assertSame(problem, unhinted.hinted(cache).runs().getFirst().hinting().get().problem().get());
            }
        }
        assertEquals(0, cache.glyphCount());
    }

    /** Neither the time nor the result may depend on what the cache still knows. */
    @Test
    void limitsTheWorkForALine() throws FontFormatException {
        ScaledFont font = font(16);
        String loops = "ABCDEFGHIJ";
        HintCache warm = new HintCache(8, 1 << 20);
        layOut(font, "ab").hinted(warm);
        for (HintCache hints : List.of(new HintCache(0, 0), cache, cache, warm)) {
            TextLine line = layOut(font, "a" + loops + "ab").hinted(hints);
            assertTrue(line.glyphs().getFirst().hinted().isPresent());
            for (int i = 1; i <= LOOPS; i++) {
                assertProblem(i <= 8 ? "needs more than " + HintInterpreter.MAX_STEPS : "of this line need more than",
                        line.glyphs().get(i));
            }
            assertTrue(line.glyphs().get(LOOPS + 1).hinted().isPresent()); // already known
            assertProblem("of this line need more than " + LineHinter.MAX_STEPS, line.glyphs().get(LOOPS + 2));
            assertEquals(10 * line.glyphs().size() - 2, line.advanceWidth());
        }
        // The next line starts again.
        assertTrue(layOut(font, "b").hinted(cache).glyphs().getFirst().hinted().isPresent());
    }

    @Test
    void explainsWhyFontsAreNotHinted() throws FontFormatException {
        assertUnhinted("a whole number of pixels per em", font(16.5));
        assertUnhinted("a whole number of pixels per em", font(0.5));
        assertUnhinted("up to 8191", new ScaledFont(font(16).instance(), 8192));
        assertTrue(layOut(font(8191), " ").hinted(cache).isHinted());

        HintFontBuilder builder = builder();
        builder.build();
        for (String tag : new String[] { "CFF ", "CFF2" }) {
            ScaledFont cff = new ScaledFont(FontFaceTest.face(CffFaceTest.toCff(tag, builder.tables, 1)), 16);
            assertUnhinted("outlines, which have no TrueType instructions", cff);
        }

        builder = builder();
        builder.tables.put("fvar", FvarTableTest.table(
                false, List.of(new FvarTableTest.Axis("wght", 100, 400, 900, 0, 256))));
        FontFace face = scaled(builder, 16).face();
        assertTrue(layOut(new ScaledFont(face, 16), "a").hinted(cache).isHinted());
        assertUnhinted("only the default instance", new ScaledFont(
                face.instance(VariationSettings.DEFAULT.with("wght", 900)), 16));
    }

    private void assertUnhinted(String expected, ScaledFont font) throws FontFormatException {
        TextLine unhinted = layOut(font, EVERYTHING.replaceAll("[fvx]", ""));
        TextLine line = unhinted.hinted(cache);
        assertFalse(line.isHinted());
        String problem = line.runs().getFirst().hinting().orElseThrow().problem().orElseThrow();
        assertTrue(problem.contains(expected), problem);
        if (font.pixelsPerEm() < 100) {
            assertSameDrawing(unhinted, line);
        }
    }

    /** Compares everything that is visible, with each way of drawing. */
    private static void assertSameDrawing(TextLine expected, TextLine actual) throws FontFormatException {
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        PlacedTextLine first = expected.place(0.3, 10.7, UNRESTRICTED);
        PlacedTextLine second = actual.place(0.3, 10.7, UNRESTRICTED);
        assertEquals(first.inkBounds(), second.inkBounds());
        assertEquals(first.colorInkBounds(), second.colorInkBounds());
        assertEquals(first.logicalBounds(), second.logicalBounds());
        for (int i = 0; i < first.glyphs().size(); i++) {
            PlacedGlyph glyph = first.glyphs().get(i);
            PlacedGlyph other = second.glyphs().get(i);
            assertEquals(List.of(glyph.x(), glyph.baselineY(), glyph.advance(), glyph.position()),
                    List.of(other.x(), other.baselineY(), other.advance(), other.position()));
        }
        assertArrayEquals(image(first, SAMPLES).pixels(), image(second, MONOCHROME).pixels());
    }

    @Test
    void prepCanDisableTheProgramsOfGlyphs() throws FontFormatException {
        HintFontBuilder builder = builder().table("prep", HintAssembler.bytes("PUSHB 1 1 INSTCTRL"));
        TextLine line = layOut(scaled(builder, 16), "axw").hinted(cache);
        assertEquals(new RunHinting(true, Optional.empty()), line.runs().getFirst().hinting().orElseThrow());
        assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.hinted().isPresent()));
        assertEquals(30, line.advanceWidth());
    }

    // Several fonts

    @Test
    void onlyHintsTheRunsOfTrueTypeFonts() throws FontFormatException {
        HintFontBuilder builder = builder();
        builder.build();
        builder.tables.put("cmap", TextLineTest.cmap(new int[][] { { 'c', PLAIN } }));
        ScaledFont cff = new ScaledFont(FontFaceTest.face(CffFaceTest.toCff("CFF ", builder.tables, 1)), 16);
        TextLine line = layOut(font(16), FontFallback.of(cff.face()), "bcca").hinted(cache);
        assertEquals(List.of(true, false, true),
                line.runs().stream().map(run -> run.hinting().orElseThrow().isHinted()).toList());
        assertArrayEquals(new double[] { 0, 10, 29.2 },
                line.runs().stream().mapToDouble(TextLine.Run::x).toArray(), 1e-9);
        assertEquals(39.2, line.advanceWidth(), 1e-9);

        PlacedTextLine placed = line.place(0.25, 5.4, UNRESTRICTED);
        // All of them share a baseline, but the glyphs of the other font keep their exact distances.
        assertEquals(pixel(0, 5), placed.glyphs().get(0).position());
        assertEquals(UNRESTRICTED.resolve(10.25, 5), placed.glyphs().get(1).position());
        GlyphPosition second = placed.glyphs().get(2).position();
        assertEquals(List.of(19, 5, 0.0), List.of(second.x(), second.baselineY(), second.fractionY()));
        assertEquals(0.85, second.fractionX(), 1e-9);
        assertEquals(pixel(29, 5), placed.glyphs().get(3).position());
        assertEquals(5.4, placed.glyphs().get(1).baselineY());

        // The usual steps apply to them.
        assertEquals(new SubpixelPositioning(2, 1).resolve(20, 5),
                line.place(0.25, 5.4, new SubpixelPositioning(2, 1)).glyphs().get(2).position());
        assertDrawsTheSame(line);
    }

    @Test
    void hintsTheFallbackFontOnItsOwn() throws FontFormatException {
        HintFontBuilder other = builder().table("cmap").table("prep", HintAssembler.bytes("POP"));
        other.tables.put("cmap", TextLineTest.cmap(new int[][] { { 'c', PLAIN } }));
        HintFontBuilder third = builder();
        third.tables.put("cmap", TextLineTest.cmap(new int[][] { { 'd', WIDE } }));
        TextLine line = layOut(font(16), FontFallback.of(scaled(other, 16).face(), scaled(third, 16).face()), "acda")
                .hinted(cache);
        assertEquals(List.of(true, false, true, true),
                line.runs().stream().map(run -> run.hinting().orElseThrow().isHinted()).toList());
        assertArrayEquals(new double[] { 0, 10, 19.6, 32.6 },
                line.runs().stream().mapToDouble(TextLine.Run::x).toArray(), 1e-9);
        assertSame(hinted(line, 0), hinted(line, 3));
        assertEquals(3, cache.sizeCount());
    }

    // Drawing

    @Test
    void allWaysOfDrawingAreTheSame() throws FontFormatException {
        for (int size : new int[] { 7, 16, 33 }) {
            assertDrawsTheSame(layOut(font(size), EVERYTHING).hinted(cache));
        }
    }

    /** One cache has all masks, so different ones must not have the same key. */
    private static void assertDrawsTheSame(TextLine line) throws FontFormatException {
        CoverageMaskCache masks = new CoverageMaskCache(1 << 22);
        for (int pass = 0; pass < 2; pass++) {
            for (Rasterizer rasterizer : List.of(SAMPLES, MONOCHROME)) {
                for (double[] start : new double[][] { { 0, 0 }, { 5.6, 3.3 }, { -20.25, 7.5 } }) {
                    double x = start[0];
                    double y = start[1];
                    PlacedTextLine placed = line.place(x, y, UNRESTRICTED);
                    List<PlacedMask> expected = new ArrayList<>();
                    placed.draw(rasterizer, (_, mask) -> expected.add(mask));
                    assertFalse(expected.isEmpty());
                    List<PlacedMask> cached = new ArrayList<>();
                    placed.draw(rasterizer, masks, (_, mask) -> cached.add(place(mask)));
                    List<PlacedMask> direct = new ArrayList<>();
                    line.draw(x, y, UNRESTRICTED, rasterizer, masks, (_, mask) -> direct.add(place(mask)));
                    for (List<PlacedMask> actual : List.of(cached, direct)) {
                        assertEquals(expected.size(), actual.size());
                        for (int i = 0; i < expected.size(); i++) {
                            assertMask(expected.get(i), actual.get(i));
                        }
                    }

                    int[] pixels = image(placed, rasterizer).pixels();
                    ColorImage cachedLayers = image();
                    placed.draw(rasterizer, COLORS, masks,
                            (_, layer) -> cachedLayers.draw(place(layer.mask()), layer.color()));
                    assertArrayEquals(pixels, cachedLayers.pixels());
                    ColorImage directLayers = image();
                    line.draw(x, y, UNRESTRICTED, rasterizer, COLORS, masks,
                            (_, layer) -> directLayers.draw(place(layer.mask()), layer.color()));
                    assertArrayEquals(pixels, directLayers.pixels());
                }
            }
        }
    }

    private static PlacedMask place(CachedMask<CoverageMask> cached) {
        CoverageMask mask = cached.entry();
        return new PlacedMask(cached.x() + mask.left(), cached.y() + mask.top(), mask);
    }

    private static ColorImage image() {
        return new ColorImage(-40, -40, 800, 100);
    }

    private static ColorImage image(PlacedTextLine line, Rasterizer rasterizer) throws FontFormatException {
        ColorImage image = image();
        line.draw(rasterizer, COLORS, (_, layer) -> image.draw(layer.placed(), layer.color()));
        return image;
    }

    @Test
    void drawsHintedOutlines() throws FontFormatException {
        // The box is from 1.6 to 8 and up to 11.2 in the font, and from 2 to 8 and up to 11 after hinting.
        TextLine line = layOut(font(16), "a").hinted(cache);
        PlacedTextLine placed = line.place(3.2, 20.2, UNRESTRICTED);
        assertEquals(Optional.of(new PixelBounds(5, 9, 11, 20)), placed.inkBounds());
        assertEquals(placed.inkBounds(), placed.colorInkBounds());
        for (Rasterizer rasterizer : List.of(SAMPLES, MONOCHROME)) {
            placed.draw(rasterizer, (_, mask) -> {
                for (int y = 9; y < 20; y++) {
                    for (int x = 5; x < 11; x++) {
                        assertEquals((byte) 255, coverageAt(mask, x, y));
                    }
                }
                assertEquals(6 * 11 * 255, sum(mask));
            });
        }
    }

    @Test
    void monochromeHasNoShadesAndUsesDropOutControl() throws FontFormatException {
        PlacedTextLine placed = layOut(font(16), "b-").hinted(cache).place(0, 0, UNRESTRICTED);
        List<PlacedMask> masks = new ArrayList<>();
        placed.draw(MONOCHROME, (_, mask) -> masks.add(mask));
        assertEquals(2, masks.size());
        for (PlacedMask mask : masks) {
            for (byte coverage : mask.mask().coverage()) {
                assertTrue(coverage == 0 || coverage == -1);
            }
        }
        assertTrue(sum(masks.get(1)) >= 5 * 255); // a line without any height
        assertEquals(0, placed.glyphs().get(1).glyph().hinted().orElseThrow().bounds().orElseThrow().yMax());

        // Without samples in it, it disappears. The other glyph has partially covered pixels.
        List<PlacedMask> samples = new ArrayList<>();
        placed.draw(SAMPLES, (_, mask) -> samples.add(mask));
        assertEquals(0, samples.stream().skip(1).mapToInt(HintedLineTest::sum).sum());
        boolean hasShades = false;
        for (byte coverage : samples.getFirst().mask().coverage()) {
            hasShades |= coverage != 0 && coverage != -1;
        }
        assertTrue(hasShades);
    }

    @Test
    void colorLayersStayUnhinted() throws FontFormatException {
        TextLine line = layOut(font(16), "ae\uFE0Ee").hinted(cache);
        assertEquals(30, line.advanceWidth());
        PlacedTextLine placed = line.place(0.4, 0, UNRESTRICTED);
        List<PlacedMask> masks = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        placed.draw(MONOCHROME, COLORS, (_, layer) -> {
            masks.add(layer.placed());
            colors.add(layer.color());
        });
        int text = COLORS.foreground();
        assertEquals(List.of(text, text, RED, text), colors);
        // The second glyph is hinted as text. The layers of the third one use the outlines of the font.
        assertMask(MONOCHROME.rasterizeHinted(hinted(line, 1)), 10, masks.get(1));
        assertMask(SAMPLES.rasterize(line.glyphs().getFirst().outline(), 0.016, 0, 0), 20, masks.get(2));
        PixelBounds ink = placed.colorInkBounds().orElseThrow();
        assertEquals(28, ink.right(), 1e-9); // 500 units after 20 pixels
        assertEquals(-11.2, ink.top(), 1e-9);
    }

    @Test
    void keysTellHintedGlyphsApart() throws FontFormatException {
        ScaledFont font = font(16);
        GlyphPosition origin = pixel(0, 0);
        List<GlyphKey> keys = List.of(
                GlyphKey.of(font.instance(), BOX, font.scale(), origin, SAMPLES),
                GlyphKey.ofHinted(font.instance(), BOX, font.scale(), SAMPLES),
                GlyphKey.ofHinted(font.instance(), BOX, font.scale(), new ReferenceSupersamplingRasterizer(5)),
                GlyphKey.ofHinted(font.instance(), BOX, font.scale(), MONOCHROME),
                GlyphKey.ofHinted(font.instance(), BOX, 2 * font.scale(), MONOCHROME),
                GlyphKey.ofHinted(font.instance(), PLAIN, font.scale(), MONOCHROME));
        assertEquals(keys.size(), keys.stream().distinct().count());
        // Glyphs that are not hinted look the same, and the samples do not matter with one bit per pixel.
        assertEquals(keys.getFirst(), GlyphKey.of(font.instance(), BOX, font.scale(), origin, MONOCHROME));
        assertEquals(keys.get(3), GlyphKey.ofHinted(font.instance(), BOX, font.scale(),
                new HintedMonochromeRasterizer(new ReferenceSupersamplingRasterizer(9))));
    }

    @Test
    void movesGlyphsBackForAPair() throws FontFormatException {
        ValueRecord value = new ValueRecord(40, 50, -100);
        for (boolean isHinted : new boolean[] { false, true }) {
            TextLine line = layOut(font(16), "ab");
            line = isHinted ? line.hinted(cache) : line;
            GlyphPosition position = line.positionWithout(
                    line.glyphs().get(1), -100, value, 0, 0, new SubpixelPositioning(50, 50));
            // The advance of "a" changes by -1.6 without rounding, and the placement is 0.64, 0.8.
            assertEquals(isHinted ? 9 : 8.96, position.x() + position.fractionX(), 1e-9);
            assertEquals(isHinted ? 1 : 0.8, position.baselineY() + position.fractionY(), 1e-9);
        }
    }

    // Helpers

    private static GlyphPosition pixel(int x, int y) {
        return new SubpixelPositioning(1, 1).resolve(x, y);
    }

    private static HintFontBuilder builder() {
        int[] box = SQUARE;
        HintFontBuilder builder = new HintFontBuilder()
                .box(0, 500, 700)
                .polygon(box, HintAssembler.bytes(ROUND))
                .box(50, 300, 500)
                .polygon(box, HintAssembler.bytes("SVTCA[1] PUSHB 5 PUSHW 832 SCFS"))
                .polygon(box, HintAssembler.bytes("POP"))
                .box(-200, 150, 150)
                .polygon(box, HintAssembler.bytes("SVTCA[1] PUSHB 1 PUSHW 32000 SCFS"))
                .polygon(box, HintAssembler.bytes("SVTCA[1] PUSHB 5 PUSHW 32000 SCFS"))
                .glyph(new byte[0])
                .polygon(box, HintAssembler.bytes(ROUND))
                .polygon(new int[] { 100, 0, 500, 0, 500, 60, 100, 60 }, HintAssembler.bytes(
                        "PUSHW 511 SCANCTRL PUSHB 0 SCANTYPE SVTCA[0] PUSHB 2 0 SCFS PUSHB 3 0 SCFS"))
                .polygon(box, HintAssembler.bytes(ROUND));
        int[][] characters = new int[11 + LOOPS][];
        int count = 0;
        characters[count++] = new int[] { ' ', EMPTY };
        characters[count++] = new int[] { '-', DASH };
        for (int i = 0; i < LOOPS; i++) {
            builder.polygon(box, HintAssembler.bytes("PUSHW -3 JMPR"));
            characters[count++] = new int[] { 'A' + i, FIRST_LOOP + i };
        }
        for (int[] mapping : new int[][] {
                { 'a', BOX }, { 'b', PLAIN }, { 'e', EMOJI }, { 'f', FAR }, { 'r', RAISED }, { 'v', VAST },
                { 'w', WIDE }, { 'x', BROKEN }, { 0x301, ACCENT } }) {
            characters[count++] = mapping;
        }
        builder.tables.put("cmap", TextLineTest.cmap(Arrays.copyOf(characters, count)));
        builder.tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 1, GdefTable.MARK));
        byte[] marks = lookup(4, 0, attachments(1, 1, new int[][] { { ACCENT, 0, -125, 0 } },
                new MarkAttachmentTest.Base(BOX, new int[] { 300, 750 })));
        builder.tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("kern", feature(2)), tagged("mark", feature(0)), tagged("mkmk", feature(1)),
                        tagged("smcp", feature(3))),
                offsets(marks, lookup(6, 0, simple(ACCENT, -125, 0, ACCENT, -125, 210)),
                        lookup(2, 8, pairs(BOX, PLAIN, -100, PLAIN, BOX, -20, RAISED, PLAIN, -100)),
                        lookup(1, 0, shared(7, coverage(RAISED), 40, 90, 100)))));
        builder.tables.put("COLR", ColrTableTest.table(
                0, new int[][] { { EMOJI, 0, 2 } }, new int[][] { { BOX, 0 }, { PLAIN, ColorLayer.FOREGROUND } }));
        builder.tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, RED));
        return builder;
    }

    private static ScaledFont font(double pixelsPerEm) throws FontFormatException {
        return scaled(builder(), pixelsPerEm);
    }

    private static ScaledFont scaled(HintFontBuilder builder, double pixelsPerEm) throws FontFormatException {
        return new ScaledFont(new FontFile(new FontReader(builder.build())).face(0), pixelsPerEm);
    }

    private static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return layOut(font, FontFallback.NONE, text);
    }

    private static TextLine layOut(ScaledFont font, FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(font, fallback, text, Kerning.GPOS, SMALL_CAPS, MarkPositioning.GPOS_STACKED,
                TextLine.DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE);
    }

    private static GridFit fit(LineGlyph glyph) {
        return glyph.fit().orElseThrow();
    }

    private static HintedGlyph hinted(TextLine line, int index) {
        return line.glyphs().get(index).hinted().orElseThrow();
    }

    private static void assertPoints(HintedGlyph expected, HintedGlyph actual) {
        assertEquals(expected.pointCount(), actual.pointCount());
        for (int i = 0; i < expected.pointCount(); i++) {
            assertEquals(List.of(expected.x(i), expected.y(i)), List.of(actual.x(i), actual.y(i)));
        }
    }

    private static void assertMask(CoverageMask expected, int x, PlacedMask actual) {
        assertMask(new PlacedMask(x + expected.left(), expected.top(), expected), actual);
    }

    private static void assertMask(PlacedMask expected, PlacedMask actual) {
        assertEquals(List.of(expected.left(), expected.top(), expected.mask().width(), expected.mask().height()),
                List.of(actual.left(), actual.top(), actual.mask().width(), actual.mask().height()));
        assertArrayEquals(expected.mask().coverage(), actual.mask().coverage());
    }

    private static byte coverageAt(PlacedMask mask, int x, int y) {
        return mask.mask().coverage()[(y - mask.top()) * mask.mask().width() + x - mask.left()];
    }

    private static int sum(PlacedMask mask) {
        int sum = 0;
        for (byte coverage : mask.mask().coverage()) {
            sum += Byte.toUnsignedInt(coverage);
        }
        return sum;
    }
}
