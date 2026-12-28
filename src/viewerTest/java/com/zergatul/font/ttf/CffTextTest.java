package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines of fonts with CFF outlines, which come from AWT for CFF2. The rest has to be the same as for TrueType outlines
 * with the same shapes.
 */
class CffTextTest {

    private static final int ACUTE = 0x301;

    /** Turns on everything that can move or replace glyphs. */
    private static RenderSettings settings(FallbackStrategy strategy) {
        return new RenderSettings(37, 5, 4, 2, 0.3, -0.2, Kerning.GPOS, Substitutions.STANDARD,
                MarkPositioning.GPOS_STACKED, Coloring.MONOCHROME, strategy);
    }

    /** Has a ligature for "ss", which looks like "p", and kerning between "s" and "p". */
    private static TestFont builder() {
        TestFont font = new TestFont()
                .map('p', 'p', 2, 's', 's', 1)
                .ligature(2, 1, 1)
                .positionPair("kern", 1, 2, 10, 20, -150);
        font.tables.put("hmtx", ByteBuffer.allocate(16)
                .putShort(0, (short) 550).putShort(4, (short) 300).putShort(8, (short) 620).putShort(12, (short) 640));
        font.tables.get("hhea").putShort(4, (short) 900).putShort(6, (short) -300).putShort(34, (short) 4);
        return font;
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void linesOnlyDifferInTheSourceOfTheirOutlines(String tag) throws FontFormatException {
        ViewerFont expected = builder().open();
        ViewerFont actual = builder().cff(tag).open();
        for (String text : List.of("", "p", "spsspp?s", "ssssp")) {
            TextRender trueType = expected.renderText(text, settings(FallbackStrategy.CHARACTER));
            TextRender cff = actual.renderText(text, settings(FallbackStrategy.CHARACTER));
            assertSameLine(trueType, cff);
            assertEquals(Optional.empty(), trueType.outlineSource());
            assertEquals(text.isEmpty() || tag.equals("CFF ") ? Optional.empty()
                    : Optional.of("CFF2 outlines from AWT"), cff.outlineSource());
        }
        TextRender render = actual.renderText("spss", settings(FallbackStrategy.CHARACTER));
        assertEquals(1, render.adjustedPairs().size());
        assertTrue(render.glyphs().getLast().glyph().isLigature());
        assertEquals(Kerning.GPOS, render.line().line().kerning());
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void attachesMarks(String tag) throws FontFormatException {
        TestFont trueType = marked();
        TestFont cff = marked().cff(tag);
        String text = "x\u0301\u0301s\u0301";
        RenderSettings settings = settings(FallbackStrategy.CHARACTER);
        // The glyph of "x" is malformed in the TrueType font, so only "s" can be compared.
        assertSameLine(trueType.open().renderText("s\u0301\u0301", settings),
                cff.open().renderText("s\u0301\u0301", settings));
        TextRender render = cff.open().renderText(text, settings);
        assertEquals(List.of(1, 3), render.glyphs().stream()
                .flatMap(glyph -> glyph.glyph().attachment().stream()).map(MarkAttachment::base).toList());
    }

    /** Has anchors for accents on "s" and on other accents, but not on "x". */
    private static TestFont marked() {
        return new TestFont().map('s', 's', 1, 'x', 'x', 3, ACUTE, ACUTE, 2)
                .mark(2, 350, -10, 1, 300, 500).stackedMark(2, 350, -10, 2, 350, 490);
    }

    /** Both roles of the fallback, with each kind of outlines. */
    @Test
    void fallbackCombinesBothKindsOfOutlines() throws FontFormatException {
        for (FallbackStrategy strategy : FallbackStrategy.values()) {
            RenderSettings settings = settings(strategy);
            String text = "sps\u0301x";
            TextRender expected = primary().open().renderText(text, settings, Optional.of(withAccent().open()));
            TextRender both = primary().cff("CFF ").open()
                    .renderText(text, settings, Optional.of(withAccent().cff("CFF2").open()));
            TextRender cffPrimary = primary().cff("CFF ").open()
                    .renderText(text, settings, Optional.of(withAccent().open()));
            TextRender cffFallback = primary().open()
                    .renderText(text, settings, Optional.of(withAccent().cff("CFF ").open()));
            for (TextRender render : List.of(both, cffPrimary, cffFallback)) {
                assertSameLine(expected, render);
                assertEquals(expected.glyphs().stream().map(expected::isFallback).toList(),
                        render.glyphs().stream().map(render::isFallback).toList());
                assertEquals(FallbackText.strategy(expected, OptionalInt.of(2)),
                        FallbackText.strategy(render, OptionalInt.of(2)));
            }
            boolean keepsMarks = strategy == FallbackStrategy.COMBINING_SEQUENCE;
            assertEquals(keepsMarks, both.isFallback(both.glyphs().get(2)));
            assertEquals(keepsMarks, both.glyphs().get(3).glyph().attachment().isPresent());
            assertEquals(Optional.of("CFF2 outlines from AWT"), both.outlineSource());
            assertEquals(Optional.empty(), cffPrimary.outlineSource());
            assertEquals(Optional.empty(), cffFallback.outlineSource());
        }
    }

    private static TestFont primary() {
        return new TestFont().map('p', 'p', 2, 's', 's', 1);
    }

    private static TestFont withAccent() {
        return new TestFont().map('s', 's', 1, ACUTE, ACUTE, 2).mark(2, 350, -10, 1, 300, 500);
    }

    @Test
    void findsFallbackFacesInCollections() throws FontFormatException {
        TestFont withoutMetrics = primary().cff("CFF ");
        withoutMetrics.tables.get("hhea").putShort(34, (short) 100); // more than there are glyphs
        byte[] suitable = primary().cff("CFF ").bytes();
        ViewerFile file = ViewerFileTest.collection(withoutMetrics.bytes(), suitable);
        assertEquals(1, file.firstFallbackFace().faceIndex());
        assertEquals(0, file.firstReadableFace().faceIndex());
        // The first suitable face wins, regardless of its outlines.
        byte[] trueType = primary().bytes();
        assertEquals(0, ViewerFileTest.collection(suitable, trueType).firstFallbackFace().faceIndex());
        assertEquals(0, ViewerFileTest.collection(trueType, suitable).firstFallbackFace().faceIndex());

        // Each face keeps its own outlines.
        TestFont other = new TestFont().map('p', 'p', 3, 's', 's', 1).cff("CFF ");
        ViewerFile faces = ViewerFileTest.collection(suitable, other.bytes());
        RenderSettings settings = settings(FallbackStrategy.CHARACTER);
        FaceOutline box = faces.openFace(0).renderText("p", settings).glyphs().getFirst().glyph().outline();
        assertEquals(new OutlineBounds(100, -200, 600, 300), box.bounds().orElseThrow());
        FaceOutline curve = faces.openFace(1).renderText("p", settings).glyphs().getFirst().glyph().outline();
        assertEquals(new OutlineBounds(0, 0, 600, 450), curve.bounds().orElseThrow());
    }

    @Test
    void fontsWithoutMetricsOnlyShowSingleGlyphs() throws FontFormatException {
        TestFont builder = primary().cff("CFF ");
        builder.tables.get("hhea").putShort(34, (short) 100);
        ViewerFont font = builder.open();
        assertEquals(Optional.empty(), font.glyph(2).metrics());
        assertEquals(4, font.glyph(2).outline().pointCount());
        assertEquals("Font has no usable horizontal metrics", assertThrows(FontFormatException.class,
                () -> font.renderText("p", settings(FallbackStrategy.CHARACTER))).getMessage());
        assertThrows(FontFormatException.class, () -> font.file().firstFallbackFace());
    }

    /** AWT would silently show the glyphs of a system font instead. */
    @Test
    void rejectsFontsThatAwtReplaces() throws IOException, java.awt.FontFormatException {
        TestFont bad = new TestFont().cff("CFF2");
        // Give the face the same glyph count as the replacement on this system. Counts alone cannot detect it.
        Font font = Font.createFonts(new ByteArrayInputStream(bad.bytes()))[0];
        font.getMissingGlyphCode();
        bad.tables.get("maxp").putShort(4, (short) font.getNumGlyphs());
        ViewerFile file = new ViewerFile(Path.of("test.otf"), bad.bytes());
        for (int i = 0; i < 2; i++) {
            assertTrue(assertThrows(FontFormatException.class, () -> file.openFace(0)).getMessage()
                    .startsWith("AWT "));
        }
    }

    @Test
    void singleGlyphsTellWhereTheyComeFrom() throws FontFormatException {
        for (String tag : List.of("CFF ", "CFF2")) {
            boolean isConverted = tag.equals("CFF2");
            ViewerFont font = primary().cff(tag).open();
            GlyphData glyph = font.glyph(2);
            assertEquals(isConverted ? "CFF2 (AWT → quadratic)" : "CFF (cubic)", glyph.kind());
            assertEquals(Optional.of(new OutlineBounds(100, -200, 600, 300)), glyph.bounds());
            assertEquals(Optional.empty(), glyph.declaredBounds());
            assertEquals(Optional.of(new GlyphMetrics(600, 0)), glyph.metrics());
            assertEquals(new GlyphSelection(2, OptionalInt.of('p')), font.initialSelection());
            assertEquals(isConverted ? Optional.of("CFF2 outlines from AWT") : Optional.empty(),
                    font.outlineSource());
            // The font itself has not changed.
            assertThrows(FontFormatException.class, () -> font.face().glyph(2));
        }
        assertEquals(Optional.empty(), primary().open().outlineSource());
    }

    /** Compares everything except for the order of the points, which AWT determines. */
    private static void assertSameLine(TextRender expected, TextRender actual) {
        assertEquals(expected.problem(), actual.problem());
        assertEquals(expected.glyphs().size(), actual.glyphs().size());
        for (int i = 0; i < expected.glyphs().size(); i++) {
            var left = expected.glyphs().get(i);
            var right = actual.glyphs().get(i);
            assertEquals(left.glyph().glyphId(), right.glyph().glyphId());
            assertEquals(left.glyph().textIndex(), right.glyph().textIndex());
            assertEquals(left.glyph().characters().size(), right.glyph().characters().size());
            assertEquals(left.glyph().attachment(), right.glyph().attachment());
            assertEquals(left.advance(), right.advance());
            assertEquals(left.originX(), right.originX());
            assertEquals(left.originY(), right.originY());
            assertEquals(left.position(), right.position());
            assertEquals(left.glyph().outline().bounds(), right.glyph().outline().bounds());
        }
        assertEquals(expected.pairs(), actual.pairs());
        assertEquals(expected.logical(), actual.logical());
        assertEquals(expected.ink(), actual.ink());
        assertEquals(expected.missingCodePoints(), actual.missingCodePoints());
        CoverageMask left = expected.placed().mask();
        CoverageMask right = actual.placed().mask();
        assertEquals(expected.placed().left(), actual.placed().left());
        assertEquals(expected.placed().top(), actual.placed().top());
        assertEquals(left.width(), right.width());
        assertTrue(Arrays.equals(left.coverage(), right.coverage()));
    }
}
