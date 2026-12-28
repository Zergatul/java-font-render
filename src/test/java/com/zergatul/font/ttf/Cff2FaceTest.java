package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Cff2Builder.Font;
import com.zergatul.font.ttf.FontFace.OutlineFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CffFaceTest.*;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/** Faces that read their outlines from the {@code CFF2} table, alone and in lines of text. */
class Cff2FaceTest {

    private static final String CURVE = "10 20 rmoveto 100 0 50 60 0 70 rrcurveto -30 5 rlineto";
    private static final String BOX = "0 0 rmoveto 100 hlineto 200 vlineto -100 hlineto";
    private static final String MALFORMED = "1 rlineto";

    // Glyphs

    @Test
    void keepsLinesAndCubicCurves() throws FontFormatException {
        FontFace face = face(1000, builder(CURVE, ""));
        face.checkOutlines();
        assertTrue(face.supportsTextLines());
        assertEquals(OutlineFormat.CFF2, face.outlineFormat());
        CffGlyphOutline outline = assertInstanceOf(CffGlyphOutline.class, face.outline(0));
        assertEquals("M 10 20 C 110 20 160 80 160 150 L 130 155 Z", path(outline));
        assertEquals(1, outline.contourCount());
        assertEquals(5, outline.pointCount());
        assertEquals(0, outline.metricsGlyphId());
        assertTrue(Double.isNaN(outline.charString().width()));
        assertEquals(0, face.outline(1).contourCount());
        assertEquals(1, face.outline(1).metricsGlyphId());
        assertEquals(Optional.empty(), face.outline(1).bounds());
        for (int glyphId : new int[] { -1, 2 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> face.outline(glyphId));
        }
        assertEquals("glyphs with CFF2 outlines have no TrueType description",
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
        CffGlyphOutline outline = (CffGlyphOutline) face.outline(0);
        assertArrayEquals(expected, coordinates(outline.charString()));
        assertEquals(scale, outline.matrix().a(), 1e-12);
    }

    @Test
    void usesTheDefaultMatrixAndIgnoresThoseOfFontDictionaries() throws FontFormatException {
        Font font = new Font().dict(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 0.5, 0, 0);
        assertEquals(new OutlineBounds(0, 0, 204.8, 409.6),
                face(2048, builder(BOX).fonts(null, font)).outline(0).bounds().orElseThrow());
    }

    /** Only regions that include the default position contribute to it. */
    @Test
    void variableFontsUseTheirDefaultInstance() throws FontFormatException {
        double[][] regions = { { 0, 1, 1 }, { -1, -1, 0 }, { 0, 0, 0 } };
        FontFace face = face(1000, builder(
                "10 20 700 800 2 blend rmoveto 100 0 50 60 0 70 900 -900 900 -900 900 -900 6 blend rrcurveto",
                "1 vsindex 10 20 700 1 800 2 2 blend rmoveto 30 hlineto")
                .store(Cff2Builder.store(1, regions, new int[] { 0 }, new int[] { 1, 2 })));
        assertEquals("M 10 20 C 110 20 160 80 160 150 Z", path(face.outline(0)));
        assertEquals("M 11 22 L 41 22 Z", path(face.outline(1)));
    }

    @Test
    void metricsOnlyComeFromTheirOwnTable() throws FontFormatException {
        FontFace face = face(1000, builder(CURVE, "", MALFORMED).top(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 0.5, 0, 0));
        assertEquals(Optional.of(new GlyphMetrics(500, 0)), face.metrics(0));
        assertEquals(face.metrics(0), face.metrics(face.outline(0)));
        assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(face.outline(1)));
        assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(2)); // does not need the outline
        assertEquals(6, new ScaledFont(face, 10).metrics(face.outline(1)).orElseThrow().advanceWidth());
    }

    // Errors

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        // The second one has the width that version 1 allows, and the third one calls a subroutine that does not exist.
        FontFace face = face(1000, builder(BOX, "500 " + BOX, "0 callsubr", BOX));
        assertTrue(face.supportsTextLines());
        for (int glyphId : new int[] { 1, 2 }) {
            String message = assertThrows(FontFormatException.class, () -> face.outline(glyphId)).getMessage();
            assertTrue(message.startsWith("glyph " + glyphId + ": "), message);
            assertTrue(face.metrics(glyphId).isPresent());
        }
        assertEquals(path(face.outline(0)), path(face.outline(3)));
        ScaledFont font = new ScaledFont(face, 10);
        assertEquals(1, TextLine.layOut(font, "?").glyphs().size());
        assertThrows(FontFormatException.class, () -> TextLine.layOut(font, "?B"));
    }

    @Test
    void malformedFontDictionariesOnlyAffectTheirGlyphs() throws FontFormatException {
        FontFace face = face(1000, builder(BOX, BOX, BOX).fonts(new byte[] { 0, 0, 1, 0 }, new Font(),
                new Font().dict(CffBuilder.PRIVATE, 10, 1_000_000))); // far beyond the end
        face.checkOutlines();
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(face.outline(0)));
        assertEquals(path(face.outline(0)), path(face.outline(2)));
        for (int i = 0; i < 2; i++) {
            String message = assertThrows(FontFormatException.class, () -> face.outline(1)).getMessage();
            assertTrue(message.startsWith("glyph 1: "), message);
        }
    }

    @Test
    void outlinesHaveToBeFinite() throws FontFormatException {
        FontFace tooLarge = face(1000, builder(BOX).top(CffBuilder.FONT_MATRIX, 1e303, 0, 0, 1e303, 0, 0));
        assertEquals("glyph 0: font matrix makes the outline too large",
                assertThrows(FontFormatException.class, () -> tooLarge.outline(0)).getMessage());
        // The square of this value is 0 when it is rounded, but the matrix is still invertible.
        FontFace small = face(1000, builder(BOX).top(CffBuilder.FONT_MATRIX, 1e-200, 0, 0, 1e-200, 0, 0));
        assertEquals(1e-195, small.outline(0).bounds().orElseThrow().xMax(), 1e-207);
    }

    @Test
    void malformedTablesOnlyMakeOutlinesUnavailable() throws FontFormatException {
        byte[] valid = builder(BOX, BOX, BOX).build();
        byte[] tooFewGlyphs = builder(BOX, BOX).build(); // as in fonts that need VARC
        byte[] skewed = builder(BOX, BOX, BOX).top(CffBuilder.FONT_MATRIX, 0.001, 0, 0.001, 0.001, 0, 0).build();
        for (byte[] table : List.of(
                new byte[0], new byte[4], Arrays.copyOf(valid, valid.length - 10), tooFewGlyphs, skewed)) {
            FontFile file = FontFaceTest.file(tables(1000, "CFF2", 3, table));
            FontFace face = file.face(0);
            assertEquals(OutlineFormat.CFF2, face.outlineFormat());
            String message = assertThrows(FontFormatException.class, face::checkOutlines).getMessage();
            assertEquals(assertThrows(FontFormatException.class, () -> Cff2Table.read(file.directory(0)))
                    .getMessage(), message);
            assertEquals(message, assertThrows(FontFormatException.class, () -> face.outline(1)).getMessage());
            assertFalse(face.supportsTextLines());
            assertEquals(1, face.glyphId('B'));
            assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(1));
            assertEquals(LineMetrics.Source.HHEA, face.lineMetrics().source());
            assertThrows(FontFormatException.class, () -> TextLine.layOut(new ScaledFont(face, 10), "B"));

            FontFace provided = face.withOutlines(CffFaceTest::empty);
            provided.checkOutlines();
            assertEquals(1, TextLine.layOut(new ScaledFont(provided, 10), "B").glyphs().size());
        }
    }

    /** Version 2 takes precedence, even if only version 1 can be read. */
    @Test
    void version2IsNotReplacedByVersion1() throws FontFormatException {
        Map<String, byte[]> tables = tables(1000, "CFF2", 1, builder(BOX).build());
        tables.put("CFF ", new CffBuilder(CharStrings.encode("5 5 rmoveto 1 hlineto endchar")).build());
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(FontFaceTest.face(tables).outline(0)));
        tables.put("CFF2", new byte[5]);
        FontFace face = FontFaceTest.face(tables);
        assertEquals(OutlineFormat.CFF2, face.outlineFormat());
        assertThrows(FontFormatException.class, face::checkOutlines);
        assertThrows(FontFormatException.class, () -> face.outline(0));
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
        assertInstanceOf(GlyphOutline.class, provided.outline(0));
        assertEquals(0, provided.outline(0).contourCount());
        // The font has this glyph, but using it instead would hide the problem.
        assertEquals("not available",
                assertThrows(FontFormatException.class, () -> provided.outline(1)).getMessage());
        assertInstanceOf(CffGlyphOutline.class, raw.outline(1));
    }

    // Colors

    @Test
    void colorGlyphsConsistOfTheirOwnOutline() throws FontFormatException {
        Map<String, byte[]> tables = tables(1000, "CFF2", 2, builder(BOX, CURVE).build());
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { 1, 0, 1 } }, new int[][] { { 0, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFF0000FF));
        FontFace face = FontFaceTest.face(tables);
        assertFalse(face.hasColorGlyphs());
        assertEquals(face.outline(1).bounds(), face.colorGlyph(1).bounds());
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
        String text = "bfb\u0301 j.\uD83D\uDE00?";
        TextLine expected = layOut(font(tables), FontFallback.NONE, text);
        TextLine actual = layOut(font(toCff("CFF2", tables, unitsPerCharStringUnit)), FontFallback.NONE, text);
        assertEquals(-3, actual.glyphs().getFirst().kerning());
        assertTrue(actual.glyphs().get(3).attachment().isPresent());
        assertSameLine(expected, actual);
    }

    /** Every kind of outlines as the primary font, with every kind as the fallback. */
    @Test
    void allKindsOfOutlinesCanBeCombinedInALine() throws FontFormatException {
        Map<String, byte[]> primary = TextLineTest.tables();
        Map<String, byte[]> other = TextLineTest.tables();
        other.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 }, { 'i', 2 }, { 'm', 8 } }));
        String text = "bhij?h";
        TextLine expected = layOut(font(primary), FontFallback.of(FontFaceTest.face(other)), text);
        for (Map<String, byte[]> first : List.of(primary, toCff("CFF ", primary, 2), toCff("CFF2", primary, 4))) {
            for (Map<String, byte[]> second : List.of(other, toCff("CFF ", other, 4), toCff("CFF2", other, 2))) {
                ScaledFont font = font(first);
                FontFace fallback = FontFaceTest.face(second);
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
        Map<String, byte[]> malformed = toCff("CFF2", other, 1);
        malformed.put("CFF2", new byte[4]);
        FontFace usable = FontFaceTest.face(toCff("CFF2", other, 1));
        TextLine line = layOut(font(TextLineTest.tables()),
                FontFallback.of(FontFaceTest.face(malformed), usable), "h");
        assertSame(usable, line.glyphs().getFirst().font().face());
    }

    @Test
    void collectionsCanContainSeveralFaces() throws FontFormatException {
        FontFile file = new FontFile(new FontReader(FontFaceTest.collection(FontFaceTest.trueType(),
                FontFaceTest.cff("CFF2"), tables(1000, "CFF2", 1, builder(BOX).build()),
                tables(2000, "CFF2", 1, builder(CURVE).build()))));
        assertThrows(FontFormatException.class, () -> file.face(1).checkOutlines());
        assertEquals("M 0 0 L 100 0 L 100 200 L 0 200 Z", path(file.face(2).outline(0)));
        assertEquals("M 20 40 C 220 40 320 160 320 300 L 260 310 Z", path(file.face(3).outline(0)));
    }

    // Helpers

    static Cff2Builder builder(String... programs) {
        return new Cff2Builder(Arrays.stream(programs).map(CharStrings::encode).toArray(byte[][]::new));
    }

    private static FontFace face(int unitsPerEm, Cff2Builder builder) throws FontFormatException {
        return FontFaceTest.face(tables(unitsPerEm, "CFF2", builder.glyphCount(), builder.build()));
    }
}
