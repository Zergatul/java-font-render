package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CffBuilder.Font;
import com.zergatul.font.ttf.FontFace.OutlineFormat;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/** Faces that read their outlines from the {@code CFF} table, alone and in lines of text. */
class CffFaceTest {

    private static final String CURVE = "10 20 rmoveto 100 0 50 60 0 70 rrcurveto -30 5 rlineto endchar";
    private static final String BOX = "0 0 rmoveto 100 hlineto 200 vlineto -100 hlineto endchar";
    private static final String MALFORMED = "1 rlineto endchar";

    private static final Rasterizer RASTERIZER = new ReferenceSupersamplingRasterizer(8);

    // Glyphs

    @Test
    void keepsLinesAndCubicCurves() throws FontFormatException {
        FontFace face = face(1000, builder(CURVE, "endchar"));
        face.checkOutlines();
        assertEquals(OutlineFormat.CFF, face.outlineFormat());
        FaceOutline outline = face.outline(0);
        assertEquals("M 10 20 C 110 20 160 80 160 150 L 130 155 Z", path(outline));
        assertEquals(1, outline.contourCount());
        assertEquals(5, outline.pointCount());
        assertEquals(0, outline.metricsGlyphId());
        assertEquals(0, face.outline(1).contourCount());
        assertEquals(1, face.outline(1).metricsGlyphId());
        assertEquals(Optional.empty(), face.outline(1).bounds());
        for (int glyphId : new int[] { -1, 2 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> face.outline(glyphId));
        }
        assertEquals("glyphs with CFF outlines have no TrueType description",
                assertThrows(FontFormatException.class, () -> face.glyph(0)).getMessage());
    }

    @ParameterizedTest
    @CsvSource({
            "1000, 0.001, 1",
            "2048, 0.001, 2.048", // The matrix counts, even if it does not match the size of the em.
            "2048, 0.00048828125, 1",
            "1000, 0.0005, 0.5",
            "16, 0.0625, 1",
    })
    void appliesTheMatrixAndTheSizeOfTheEm(int unitsPerEm, double value, double scale) throws FontFormatException {
        FontFace face = face(unitsPerEm, builder(CURVE).top(CffBuilder.FONT_MATRIX, value, 0, 0, value, 0, 0));
        double[] expected = { 10, 20, 110, 20, 160, 80, 160, 150, 130, 155 };
        assertArrayEquals(Arrays.stream(expected).map(coordinate -> scale * coordinate).toArray(),
                coordinates(face.outline(0)), 1e-12);
        if (scale == 1) {
            assertArrayEquals(expected, coordinates(face.outline(0))); // exactly
        }
    }

    @Test
    void usesTheDefaultMatrixIfThereIsNone() throws FontFormatException {
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(face(1000, builder(BOX)).outline(0)));
        assertEquals(new OutlineBounds(0, 0, 204.8, 409.6), face(2048, builder(BOX)).outline(0).bounds().orElseThrow());
    }

    @Test
    void transformsAllControlPointsAndTheTranslation() throws FontFormatException {
        CffBuilder builder = builder(CURVE).top(CffBuilder.FONT_MATRIX, 0.5, 0.25, -0.125, 2, 3, -4);
        // x = 8x - 2y + 48 and y = 4x + 32y - 64 with 16 units per em
        assertEquals("M 88 616 C 888 1016 1168 3136 1028 5376 L 778 5416 Z", path(face(16, builder).outline(0)));
        assertEquals("M 176 1232 C 1776 2032 2336 6272 2056 10752 L 1556 10832 Z",
                path(face(32, builder).outline(0)));
    }

    @Test
    void everyFontDictionaryHasItsOwnMatrix() throws FontFormatException {
        Font plain = new Font();
        Font moved = new Font().dict(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 2, 10, 0);
        Font rotated = new Font().dict(CffBuilder.FONT_MATRIX, 0, 1, -1, 0, 0, 0);
        byte[] selection = { 0, 0, 1, 2 };

        // With a matrix of the font, those of the dictionaries apply first.
        FontFace both = face(100, builder(BOX, BOX, BOX).cid(selection, plain, moved, rotated)
                .top(CffBuilder.FONT_MATRIX, 0.25, 0, 0, 0.5, 0, 1));
        assertEquals("M 0 100 L 2500 100 L 2500 10100 L 0 10100 Z", path(both.outline(0)));
        assertEquals("M 250 100 L 1500 100 L 1500 20100 L 250 20100 Z", path(both.outline(1)));
        assertEquals("M 0 100 L 0 5100 L -5000 5100 L -5000 100 Z", path(both.outline(2)));

        // Otherwise, they are complete, and the default only applies to glyphs without one.
        FontFace own = face(1000, builder(BOX, BOX, BOX).cid(selection, plain, moved, rotated));
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(own.outline(0)));
        assertEquals("M 10000 0 L 60000 0 L 60000 400000 L 10000 400000 Z", path(own.outline(1)));
        assertEquals("M 0 0 L 0 100000 L -200000 100000 L -200000 0 Z", path(own.outline(2)));
    }

    @Test
    void rawCharstringsStayAvailable() throws FontFormatException {
        Map<String, byte[]> tables = tables(2048, builder("777 " + CURVE)
                .top(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 0.5, 0, 0)
                .font(new Font().value(CffBuilder.NOMINAL_WIDTH_X, 1)));
        CffGlyphOutline outline = assertInstanceOf(CffGlyphOutline.class, FontFaceTest.face(tables).outline(0));
        assertEquals(new CffMatrix(1024, 0, 0, 1024, 0, 0), outline.matrix());
        CharStringOutline raw = CffTable.read(FontFaceTest.file(tables).directory(0)).outline(0);
        String expected = "M 10 20 C 110 20 160 80 160 150 L 130 155 Z";
        for (CharStringOutline charString : List.of(raw, outline.charString())) {
            assertEquals(expected, path(charString));
            assertEquals(778, charString.width());
        }
    }

    @Test
    void metricsOnlyComeFromTheirOwnTable() throws FontFormatException {
        FontFace face = face(1000, builder("777 " + CURVE, "555 endchar", MALFORMED)
                .top(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 0.5, 0, 0));
        assertEquals(Optional.of(new GlyphMetrics(500, 0)), face.metrics(0));
        assertEquals(face.metrics(0), face.metrics(face.outline(0)));
        assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(face.outline(1)));
        assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(2)); // does not need the outline
        ScaledFont font = new ScaledFont(face, 10);
        assertEquals(6, font.metrics(face.outline(1)).orElseThrow().advanceWidth());
    }

    @ParameterizedTest
    @CsvSource({
            "0.001, 0, 0, 0.001, 0, 0",
            "-0.001, 0, 0, 0.001, 0.2, 0", // mirrored
            "0, 0.001, -0.001, 0, 0, 0", // rotated
            "0.0007, 0.0001, 0.0003, 0.0011, -0.05, 0.03",
    })
    void boundsAndMasksDescribeTheTransformedOutline(double a, double b, double c, double d, double tx, double ty)
            throws FontFormatException {
        Outline actual = face(1000, builder(CURVE).top(CffBuilder.FONT_MATRIX, a, b, c, d, tx, ty)).outline(0);
        CffMatrix matrix = new CffMatrix(a, b, c, d, tx, ty).scale(1000);
        double[] raw = { 10, 20, 110, 20, 160, 80, 160, 150, 130, 155 };
        double[] p = new double[raw.length];
        for (int i = 0; i < raw.length; i += 2) {
            p[i] = matrix.x(raw[i], raw[i + 1]);
            p[i + 1] = matrix.y(raw[i], raw[i + 1]);
        }
        CharStringOutline.Builder expected = new CharStringOutline.Builder();
        expected.moveTo(p[0], p[1]);
        expected.cubicTo(p[2], p[3], p[4], p[5], p[6], p[7]);
        expected.lineTo(p[8], p[9]);
        assertEquals(expected.build(0).bounds(), actual.bounds());
        CoverageMask expectedMask = RASTERIZER.rasterize(expected.build(0), 0.1, 0.25, 0.5);
        CoverageMask mask = RASTERIZER.rasterize(actual, 0.1, 0.25, 0.5);
        assertTrue(mask.width() > 5 && mask.height() > 5);
        assertEquals(List.of(expectedMask.left(), expectedMask.top(), expectedMask.width(), expectedMask.height()),
                List.of(mask.left(), mask.top(), mask.width(), mask.height()));
        assertArrayEquals(expectedMask.coverage(), mask.coverage());
    }

    // Errors

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        FontFace face = face(1000, builder(BOX, MALFORMED, "0 0 65 66 endchar", BOX));
        assertTrue(face.supportsTextLines());
        for (int glyphId : new int[] { 1, 2 }) { // The second one is an accented character.
            String message = assertThrows(FontFormatException.class, () -> face.outline(glyphId)).getMessage();
            assertTrue(message.startsWith("glyph " + glyphId + ": "), message);
        }
        assertEquals(face.outline(0).bounds(), face.outline(3).bounds());
    }

    @ParameterizedTest
    @CsvSource({
            "0, 0, 0, 0, 0, 0, font matrix is not invertible",
            "0.001, 0, 0, 0, 0, 0, font matrix is not invertible",
            "0.001, 0.002, 0.002, 0.004, 0, 0, font matrix is not invertible",
            "1e306, 0, 0, 1e306, 0, 0, font matrix makes the outline too large", // only after scaling
            "1e303, 0, 0, 1e303, 0, 0, font matrix makes the outline too large", // only for some coordinates
            "0.001, 0, 0, 0.001, 1e306, 0, font matrix makes the outline too large",
    })
    void unusableMatricesOnlyAffectTheirGlyphs(
            double a, double b, double c, double d, double tx, double ty, String message) throws FontFormatException {
        FontFace face = face(1000, builder(BOX, BOX).cid(new byte[] { 0, 0, 1 }, new Font(),
                new Font().dict(CffBuilder.FONT_MATRIX, a, b, c, d, tx, ty)));
        assertTrue(face.supportsTextLines());
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(face.outline(0)));
        assertEquals("glyph 1: " + message,
                assertThrows(FontFormatException.class, () -> face.outline(1)).getMessage());
        assertTrue(face.metrics(1).isPresent());

        ScaledFont font = new ScaledFont(face, 10);
        assertEquals(0, TextLine.layOut(font, "?").glyphs().getFirst().glyphId());
        assertThrows(FontFormatException.class, () -> TextLine.layOut(font, "B"));
    }

    @Test
    void scalingTheMatrixCanOverflowEvenForAnEmptyGlyph() throws FontFormatException {
        FontFace face = face(1000, builder("endchar").top(CffBuilder.FONT_MATRIX, 1e306, 0, 0, 1e306, 0, 0));
        assertEquals("glyph 0: font matrix makes the outline too large",
                assertThrows(FontFormatException.class, () -> face.outline(0)).getMessage());
    }

    @Test
    void hugeOutlinesAreRejectedWhenTheyAreDrawn() throws FontFormatException {
        FaceOutline outline = face(1000, builder(CURVE)
                .top(CffBuilder.FONT_MATRIX, 1e302, 0, 0, 1e302, 0, 0)).outline(0);
        OutlineBounds bounds = outline.bounds().orElseThrow();
        assertTrue(Double.isFinite(bounds.xMax()) && Double.isFinite(bounds.yMax()));
        assertThrows(IllegalArgumentException.class, () -> RASTERIZER.rasterize(outline, 1, 0, 0));
    }

    @Test
    void malformedTablesOnlyMakeOutlinesUnavailable() throws FontFormatException {
        byte[] valid = builder(BOX, BOX, BOX).build();
        byte[] truncated = Arrays.copyOf(valid, valid.length - 10);
        byte[] tooFewGlyphs = builder(BOX, BOX).build();
        byte[] type1 = builder(BOX, BOX, BOX).top(CffBuilder.CHARSTRING_TYPE, 1).build();
        for (byte[] table : List.of(new byte[0], new byte[4], truncated, tooFewGlyphs, type1)) {
            Map<String, byte[]> tables = tables(1000, builder(BOX, BOX, BOX));
            tables.put("CFF ", table);
            FontFace face = FontFaceTest.face(tables);
            String reason = assertThrows(FontFormatException.class, () -> CffTable.read(
                    new FontReader(table), new MaxpTable(3))).getMessage().replace("font file: ", "table 'CFF ': ");
            String message = assertThrows(FontFormatException.class, face::checkOutlines).getMessage();
            assertEquals(reason, message.replaceAll(" \\(file offset \\d+\\)", ""));
            assertEquals(message, assertThrows(FontFormatException.class, () -> face.outline(1)).getMessage());
            assertThrows(FontFormatException.class, () -> face.colorGlyph(1).bounds());
            assertFalse(face.supportsTextLines());
            assertEquals(1, face.glyphId('B'));
            assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(1));
            assertEquals(LineMetrics.Source.HHEA, face.lineMetrics().source());
            assertThrows(FontFormatException.class, () -> TextLine.layOut(new ScaledFont(face, 10), "B"));

            FontFace provided = face.withOutlines(CffFaceTest::empty);
            provided.checkOutlines();
            assertTrue(provided.supportsTextLines());
            assertEquals(1, TextLine.layOut(new ScaledFont(provided, 10), "B").glyphs().size());
        }
    }

    /** The table of version 2 takes precedence, as in other libraries. */
    @Test
    void version2IsNotReplacedByVersion1() throws FontFormatException {
        Map<String, byte[]> tables = tables(1000, builder(BOX));
        tables.put("CFF2", new byte[5]);
        FontFace face = FontFaceTest.face(tables);
        assertEquals(OutlineFormat.CFF2, face.outlineFormat());
        assertEquals("CFF2 outlines are not supported",
                assertThrows(FontFormatException.class, face::checkOutlines).getMessage());
    }

    // Providers

    @Test
    void providersReplaceAllOutlinesOfTheFont() throws FontFormatException {
        FontFace raw = face(1000, builder(BOX, BOX));
        FontFace provided = raw.withOutlines(id -> {
            if (id == 1) {
                throw new FontFormatException("not available");
            }
            return empty(id);
        });
        assertEquals(0, provided.outline(0).contourCount());
        assertInstanceOf(GlyphOutline.class, provided.outline(0));
        // The font has this glyph, but using it instead would hide the problem.
        assertEquals("not available",
                assertThrows(FontFormatException.class, () -> provided.outline(1)).getMessage());
        assertEquals(1, raw.outline(0).contourCount());
    }

    // Colors

    @Test
    void colorGlyphsConsistOfTheirOwnOutline() throws FontFormatException {
        Map<String, byte[]> tables = tables(1000, builder(BOX, CURVE));
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 1, 0, 1 } }, new int[][] { { 0, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFF0000FF));
        FontFace face = FontFaceTest.face(tables);
        assertFalse(face.hasColorGlyphs());
        ColorGlyph glyph = face.colorGlyph(1);
        assertFalse(glyph.isColored());
        assertEquals(face.outline(1).bounds(), glyph.bounds());
        assertEquals(6, ColorGlyph.complexity(face.outline(1)));
    }

    // Lines

    /** Kerning, marks, positions, bounds and masks do not depend on the kind of outlines. */
    @ParameterizedTest
    @ValueSource(ints = { 1, 4 })
    void linesMatchTheSameFontWithTrueTypeOutlines(int unitsPerCharStringUnit) throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", table(
                list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(0)), tagged("mark", feature(1))),
                offsets(lookup(2, 0, pairs(1, 6, -3)), lookup(4, 0, simple(4, -2, 9, 1, 3, 8)))));
        ScaledFont trueType = new ScaledFont(FontFaceTest.face(tables), 23.5);
        ScaledFont cff = new ScaledFont(FontFaceTest.face(toCff(tables, unitsPerCharStringUnit)), 23.5);
        String text = "bfb\u0301 j.\uD83D\uDE00?";
        TextLine expectedLine = layOut(trueType, FontFallback.NONE, text);
        TextLine actualLine = layOut(cff, FontFallback.NONE, text);
        assertEquals(-3, actualLine.glyphs().getFirst().kerning());
        assertTrue(actualLine.glyphs().get(3).attachment().isPresent());
        assertSameLine(expectedLine, actualLine);
    }

    @Test
    void advancesNeverComeFromComponentsOrCharstrings() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        // The TrueType composite takes the advance of its component, and CFF has the entry of the glyph itself.
        assertEquals(6, layOut(font(tables), FontFallback.NONE, "c").advanceWidth());
        assertEquals(99, layOut(font(toCff(tables, 1)), FontFallback.NONE, "c").advanceWidth());
    }

    @Test
    void bothKindsOfOutlinesCanBeCombinedInALine() throws FontFormatException {
        Map<String, byte[]> primary = TextLineTest.tables();
        Map<String, byte[]> other = TextLineTest.tables();
        other.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 }, { 'i', 2 }, { 'm', 8 } }));
        String text = "bhij?h";
        TextLine expected = layOut(font(primary), FontFallback.of(FontFaceTest.face(other)), text);
        assertEquals(4, expected.runs().size());
        for (boolean isPrimaryCff : new boolean[] { false, true }) {
            for (boolean isOtherCff : new boolean[] { false, true }) {
                ScaledFont font = font(isPrimaryCff ? toCff(primary, 4) : primary);
                FontFace fallback = FontFaceTest.face(isOtherCff ? toCff(other, 2) : other);
                for (FallbackStrategy strategy : FallbackStrategy.values()) {
                    TextLine line = layOut(font, FontFallback.of(fallback).with(strategy), text);
                    assertSameLine(expected, line);
                    assertSame(fallback, line.glyphs().get(1).font().face());
                    assertSame(font.face(), line.glyphs().get(4).font().face());
                }
                // A malformed glyph is an error instead of a reason to try the next font.
                assertThrows(FontFormatException.class, () -> layOut(
                        font, FontFallback.of(fallback, fallback), "m"));
            }
        }
    }

    /** A font without any outlines cannot supply characters, but the next one can. */
    @Test
    void fallbackSkipsMalformedTables() throws FontFormatException {
        Map<String, byte[]> other = TextLineTest.tables();
        other.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 } }));
        Map<String, byte[]> malformed = toCff(other, 1);
        malformed.put("CFF ", new byte[4]);
        FontFace usable = FontFaceTest.face(toCff(other, 1));
        TextLine line = layOut(font(TextLineTest.tables()),
                FontFallback.of(FontFaceTest.face(malformed), usable), "h");
        assertSame(usable, line.glyphs().getFirst().font().face());
    }

    @Test
    void collectionsCanCombineAllKindsOfFaces() throws FontFormatException {
        Map<String, byte[]> malformed = tables(1000, builder(BOX));
        malformed.put("CFF ", new byte[4]);
        FontFile file = new FontFile(new FontReader(FontFaceTest.collection(FontFaceTest.trueType(), malformed,
                tables(1000, builder(BOX)), tables(2000, builder(CURVE)), FontFaceTest.cff("CFF2"))));
        assertEquals(1, file.face(0).outline(1).pointCount());
        assertThrows(FontFormatException.class, () -> file.face(1).checkOutlines());
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(file.face(2).outline(0)));
        assertEquals("M 20 40 C 220 40 320 160 320 300 L 260 310 Z", path(file.face(3).outline(0)));
        assertThrows(FontFormatException.class, () -> file.face(4).checkOutlines());
        assertEquals(List.of(OutlineFormat.TRUETYPE, OutlineFormat.CFF, OutlineFormat.CFF, OutlineFormat.CFF,
                OutlineFormat.CFF2), Stream.of(0, 1, 2, 3, 4).map(i -> {
                    try {
                        return file.face(i).outlineFormat();
                    } catch (FontFormatException e) {
                        throw new AssertionError(e);
                    }
                }).toList());
    }

    // Helpers

    private static TextLine layOut(ScaledFont font, FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(font, fallback, text, Kerning.GPOS, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED,
                "latn", "dflt", _ -> {});
    }

    private static void assertSameLine(TextLine expectedLine, TextLine actualLine) {
        assertEquals(expectedLine.advanceWidth(), actualLine.advanceWidth());
        PlacedTextLine expected = expectedLine.place(3.3, 40.6, UNRESTRICTED);
        PlacedTextLine actual = actualLine.place(3.3, 40.6, UNRESTRICTED);
        assertEquals(expected.logicalBounds(), actual.logicalBounds());
        assertEquals(expected.inkBounds(), actual.inkBounds());
        assertEquals(expected.glyphs().size(), actual.glyphs().size());
        for (int i = 0; i < expected.glyphs().size(); i++) {
            PlacedGlyph left = expected.glyphs().get(i);
            PlacedGlyph right = actual.glyphs().get(i);
            assertEquals(left.glyph().glyphId(), right.glyph().glyphId());
            assertEquals(left.position(), right.position());
            assertEquals(left.advance(), right.advance());
            assertEquals(left.glyph().attachment(), right.glyph().attachment());
        }
        List<PlacedMask> expectedMasks = new ArrayList<>();
        List<PlacedMask> actualMasks = new ArrayList<>();
        expected.draw(RASTERIZER, (_, mask) -> expectedMasks.add(mask));
        actual.draw(RASTERIZER, (_, mask) -> actualMasks.add(mask));
        assertEquals(expectedMasks.size(), actualMasks.size());
        assertFalse(actualMasks.isEmpty());
        for (int i = 0; i < expectedMasks.size(); i++) {
            assertEquals(expectedMasks.get(i).left(), actualMasks.get(i).left());
            assertEquals(expectedMasks.get(i).top(), actualMasks.get(i).top());
            assertArrayEquals(expectedMasks.get(i).mask().coverage(), actualMasks.get(i).mask().coverage());
        }
    }

    /**
     * Replaces TrueType outlines by CFF ones of the same shape. They must consist of lines between whole coordinates.
     * Malformed glyphs stay malformed.
     *
     * @param precision number of charstring units for each font unit, which the matrix makes up for
     */
    private static Map<String, byte[]> toCff(Map<String, byte[]> trueType, int precision) throws FontFormatException {
        FontFace face = FontFaceTest.face(trueType);
        String[] programs = new String[face.numGlyphs()];
        for (int i = 0; i < programs.length; i++) {
            StringBuilder program = new StringBuilder();
            try {
                face.outline(i).traceTo(new PathSink() {
                    private int x;
                    private int y;

                    @Override
                    public void moveTo(double x, double y) {
                        add(x, y, "rmoveto");
                    }

                    @Override
                    public void lineTo(double x, double y) {
                        add(x, y, "rlineto");
                    }

                    @Override
                    public void quadTo(double controlX, double controlY, double x, double y) {
                        fail();
                    }

                    @Override
                    public void cubicTo(double control1X, double control1Y, double control2X, double control2Y,
                                        double x, double y) {
                        fail();
                    }

                    @Override
                    public void closePath() {}

                    private void add(double x, double y, String operator) {
                        int newX = (int) (precision * x);
                        int newY = (int) (precision * y);
                        program.append(newX - this.x).append(' ').append(newY - this.y).append(' ')
                                .append(operator).append(' ');
                        this.x = newX;
                        this.y = newY;
                    }
                });
                programs[i] = program + "endchar";
            } catch (FontFormatException _) {
                programs[i] = MALFORMED;
            }
        }
        double scale = 1.0 / (face.unitsPerEm() * precision);
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        tables.putAll(trueType);
        tables.remove("glyf");
        tables.remove("loca");
        tables.put("maxp", MaxpTableTest.table(0x00005000, programs.length, 6));
        tables.put("CFF ", builder(programs).top(CffBuilder.FONT_MATRIX, scale, 0, 0, scale, 0, 0).build());
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16);
    }

    private static CffBuilder builder(String... programs) {
        return new CffBuilder(Arrays.stream(programs).map(CharStrings::encode).toArray(byte[][]::new));
    }

    private static FontFace face(int unitsPerEm, CffBuilder builder) throws FontFormatException {
        return FontFaceTest.face(tables(unitsPerEm, builder));
    }

    /** Creates a font with the same metrics as {@link FontFaceTest#cff}. "B" is glyph 1, and "C" glyph 2. */
    private static Map<String, byte[]> tables(int unitsPerEm, CffBuilder builder) {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        int count = builder.glyphCount();
        int[][] metrics = { { 500, 0 }, { 600, -10 }, { 700, 20 }, { 800, 0 } };
        Data hmtx = new Data();
        for (int i = 0; i < count; i++) {
            hmtx.int16(metrics[i][0]).int16(metrics[i][1]);
        }
        tables.put("head", HeadTableTest.validTable().putShort(18, (short) unitsPerEm).array());
        tables.put("hhea", HheaTableTest.validTable(count).array());
        tables.put("hmtx", hmtx.toArray());
        tables.put("maxp", MaxpTableTest.table(0x00005000, count, 6));
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'B', 1 }, { 'C', 2 } }));
        tables.put("CFF ", builder.build());
        return tables;
    }

    private static GlyphOutline empty(int glyphId) {
        return new GlyphOutline(new int[0], new boolean[0], new double[0], new double[0], false, glyphId);
    }

    private static String path(Outline outline) {
        return CharStrings.Path.of(outline).toString();
    }

    private static double[] coordinates(Outline outline) {
        return CharStrings.Path.of(outline).coordinates().stream().mapToDouble(Double::doubleValue).toArray();
    }
}
