package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.zergatul.font.ttf.HintFontBuilder.os2;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Hints glyphs of fonts with 1000 units per em, see {@link HintAssembler} for the notation of programs. Single points
 * and advance widths are in units of 1/64 of a pixel, and paths in pixels.
 */
class HintedFaceTest {

    private static final int[] SQUARE = { 100, 0, 500, 0, 500, 700, 100, 700 };

    /** Rounds the height and stem of the square, which has the points 0 to 3, and interpolates the rest. */
    private static final String ROUND_SQUARE = "SVTCA[0] PUSHB 0 MDAP[1] PUSHB 2 MDRP[01101] IUP[0] "
            + "SVTCA[1] PUSHB 0 MDAP[1] PUSHB 1 MDRP[01101] IUP[1]";

    @Test
    void hintsGlyphs() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes(ROUND_SQUARE)));
        // Unhinted, the square goes from 1.5 to 7.5 and up to 10.5.
        HintedGlyph glyph = face.atSize(15).glyph(0);
        assertPoints("128 0 512 0 512 704 128 704", glyph);
        assertEquals("M 2 0 L 8 0 L 8 11 L 2 11 Z", path(glyph));
        assertEquals(new OutlineBounds(2, 0, 8, 11), glyph.bounds().orElseThrow());
        assertEquals(9 * 64, glyph.advanceWidth());
        assertEquals(1, glyph.contourCount());
        assertEquals(3, glyph.contourEnd(0));
        // The rest of the font does not change.
        assertEquals(500, ((SimpleGlyph) face.glyph(0)).x(1));
    }

    @Test
    void sizesAndGlyphsAreIndependent() throws FontFormatException {
        // The first glyph changes the storage area, a control value and the twilight zone that the second one uses.
        HintedFace face = read(new HintFontBuilder().table("cvt ", 0, 100)
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 0 99 WS PUSHB 0 99 WCVTP PUSHB 0 SZPS PUSHB 0 99 SCFS"))
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 0 PUSHB 0 RS PUSHB 0 RCVT ADD PUSHB 0 SZP2 PUSHB 0 GC[0] "
                        + "PUSHB 1 SZP2 ADD SCFS")));
        HintedSize size = face.atSize(10);
        HintedGlyph first = size.glyph(1);
        assertEquals(64, first.x(0));
        face.atSize(20).glyph(0);
        size.glyph(0);
        assertEquals(64, size.glyph(1).x(0));
        assertEquals(128, face.atSize(20).glyph(1).x(0));
    }

    /** At 10 pixels per em, a font unit has 0.64 units of a pixel. */
    @Test
    void roundsOriginWithoutInstructions() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE).table("hmtx", metrics(570, 60)));
        // The origin is at 40 units or 26 / 64, which is rounded to 0, and 610 units are 390 / 64 or 6 pixels.
        HintedGlyph glyph = face.atSize(10).glyph(0);
        assertPoints("64 0 320 0 320 448 64 448", glyph);
        assertEquals(6 * 64, glyph.advanceWidth());
        // At 20 pixels, it is at 51 / 64, which is rounded to 1 pixel, and the other point at 12.2.
        glyph = face.atSize(20).glyph(0);
        assertPoints("64 0 576 0 576 896 64 896", glyph);
        assertEquals(11 * 64, glyph.advanceWidth());
    }

    @Test
    void prepCanDisableHinting() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes("POP"))
                .table("hmtx", metrics(570, 60))
                .table("prep", HintAssembler.bytes("MPPEM PUSHB 15 GT IF PUSHB 1 1 INSTCTRL EIF")));
        assertThrows(FontFormatException.class, () -> face.atSize(10).glyph(0));
        HintedSize size = face.atSize(20);
        assertTrue(size.state.skipsGlyphs());
        // Nothing is rounded except for the advance width: 781 - 51 = 730.
        HintedGlyph glyph = size.glyph(0);
        assertPoints("77 0 589 0 589 896 77 896", glyph);
        assertEquals(11 * 64, glyph.advanceWidth());
    }

    @Test
    void programsMoveOriginAndAdvance() throws FontFormatException {
        // The phantom points are 4 to 7. The origin moves by 10 / 64, and the advance width ends at 7.5 pixels.
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE,
                HintAssembler.bytes("SVTCA[1] PUSHB 4 10 SCFS PUSHW 5 480 SCFS SVTCA[0] PUSHB 4 20 SCFS")));
        HintedGlyph glyph = face.atSize(10).glyph(0);
        assertPoints("54 0 310 0 310 448 54 448", glyph);
        assertEquals(7 * 64, glyph.advanceWidth()); // 470 is rounded.
        face = read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes("SVTCA[1] PUSHW 5 -160 SCFS")));
        assertEquals(-2 * 64, face.atSize(10).glyph(0).advanceWidth()); // Ties go up.
    }

    @Test
    void drawsCurvesWithFinalFlags() throws FontFormatException {
        int[] outline = { 0, 0, 1000, 0, 1000, 1000, 0, 1000, 0, 500 };
        boolean[] onCurve = { true, false, true, true, true };
        HintedFace face = read(new HintFontBuilder()
                .contours(new int[] { 4 }, onCurve, outline)
                .contours(new int[] { 4 }, onCurve, outline, HintAssembler.bytes("PUSHB 1 2 3 3 SLOOP FLIPPT")));
        HintedSize size = face.atSize(10);
        assertEquals("M 0 0 Q 10 0 10 10 L 0 10 L 0 5 Z", path(size.glyph(0)));
        HintedGlyph glyph = size.glyph(1);
        assertTrue(glyph.onCurve(1));
        assertFalse(glyph.onCurve(2));
        assertEquals("M 0 0 L 10 0 Q 10 10 5 10 Q 0 10 0 5 Z", path(glyph));
        assertEquals(new OutlineBounds(0, 0, 10, 10), size.glyph(0).bounds().orElseThrow());
    }

    @Test
    void keepsImpliedPointsBetweenAdjacent26Dot6Values() throws FontFormatException {
        HintedGlyph glyph = read(new HintFontBuilder().contours(new int[] { 3 },
                new boolean[] { true, false, false, true }, new int[] { 0, 0, 100, 200, 101, 200, 200, 0 }))
                .atSize(10).glyph(0);
        // The two controls are at 64/64 and 65/64 px. Their shared endpoint needs one more bit.
        assertEquals("M 0 0 Q 1 2 1.0078125 2 Q 1.015625 2 2 0 Z", path(glyph));
    }

    @Test
    void keepsAllContours() throws FontFormatException {
        HintedGlyph glyph = read(new HintFontBuilder().polygons(new int[] { 2, 3, 6 },
                new int[] { 0, 0, 100, 0, 0, 100, 300, 300, 500, 0, 600, 0, 500, 100 })).atSize(10).glyph(0);
        assertEquals("M 0 0 L 1 0 L 0 1 Z M 3 3 Z M 5 0 L 6 0 L 5 1 Z", path(glyph));
        assertEquals(3, glyph.contourCount());
        assertEquals(7, glyph.pointCount());
    }

    /** The second glyph has a program that would fail, but no contours. */
    @Test
    void emptyGlyphsOnlyHaveAnAdvanceWidth() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder()
                .glyph(new byte[0]).withoutContours(HintAssembler.bytes("POP"))
                .glyph(new byte[10]); // only a header
        for (String prep : new String[] { "", "PUSHB 1 1 INSTCTRL" }) {
            HintedFace face = read(builder.table("prep", HintAssembler.bytes(prep))
                    .table("hmtx", metrics(570, 60, 570, 0, 240, 0)));
            HintedSize size = face.atSize(10);
            for (int glyphId = 0; glyphId < 3; glyphId++) {
                HintedGlyph glyph = size.glyph(glyphId);
                assertEquals(0, glyph.contourCount());
                assertEquals(0, glyph.pointCount());
                assertEquals("", path(glyph));
                assertTrue(glyph.bounds().isEmpty());
            }
            assertEquals(6 * 64, size.glyph(0).advanceWidth()); // 326 + 38 = 364
            assertEquals(6 * 64, size.glyph(1).advanceWidth());
            assertEquals(2 * 64, size.glyph(2).advanceWidth());
        }
    }

    // Phantom points

    @Test
    void horizontalPhantomPointsFollowTheLeftSideBearing() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE).table("hmtx", metrics(65535, -20)));
        assertEquals("120 0 65655 0", join(Arrays.copyOf(face.phantomPoints(0, 100, 700), 4)));
    }

    @Test
    void verticalPhantomPointsUseTheirTables() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE).polygon(SQUARE);
        assertVertical(800, -200, builder); // from hhea

        builder.table("OS/2", os2(0, 750, -300));
        assertVertical(750, -300, builder);

        // Neither table counts without the other one, and empty ones do not count either.
        byte[] vhea = verticalHeader(1);
        builder.tables.put("vhea", vhea);
        assertVertical(750, -300, builder);
        builder.table("vmtx");
        assertVertical(750, -300, builder);
        builder.table("vmtx", 0x03, 0xE8, 0, 50, 0xFF, 0xF6); // height 1000 with bearings of 50 and -10
        assertVertical(750, -250, builder);
        assertEquals("0 690 0 -310", vertical(read(builder), 1));
        builder.tables.remove("vhea");
        assertVertical(750, -300, builder);
    }

    /** The descender can be above the ascender, and the bearing has 16 bits. */
    @Test
    void verticalMetricsHaveTheRangeOfTheTables() throws FontFormatException {
        assertVertical(-300, -1350, new HintFontBuilder().polygon(SQUARE).table("OS/2", os2(4, -300, 750)));
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE).table("OS/2", os2(4, 32767, -32768)));
        assertEquals("0 -32769 0 -98304", join(Arrays.copyOfRange(face.phantomPoints(0, 0, -100), 4, 8)));
    }

    @Test
    void onlyNeedsTypographicMetricsOfStyleTable() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE);
        assertVertical(750, -300, builder.table("OS/2", os2(6, 750, -300)));
        assertVertical(750, -300, builder.table("OS/2", Arrays.copyOf(os2(4, 750, -300), 72)));
        assertVertical(800, -200, builder.table("OS/2", Arrays.copyOf(os2(0, 750, -300), 68))); // Apple's version
        assertVertical(800, -200, builder.table("OS/2", 0));
        assertVertical(800, -200, builder.table("OS/2"));
        int[] invalid = os2(4, 750, -300);
        invalid[0] = 0xFF;
        invalid[1] = 0xFF;
        assertVertical(800, -200, builder.table("OS/2", invalid));
    }

    /** The program copies the heights of the last two phantom points, first the current ones and then the original. */
    @Test
    void programsGetVerticalPhantomPoints() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().table("OS/2", os2(4, 770, -230)).polygon(SQUARE,
                HintAssembler.bytes("SVTCA[0] PUSHB 0 6 GC[0] SCFS PUSHB 1 7 GC[0] SCFS PUSHB 2 6 GC[1] SCFS "
                        + "PUSHB 3 7 GC[1] SCFS")));
        assertPoints("64 512 320 -128 320 493 64 -147", face.atSize(10).glyph(0));
    }

    // Problems

    @Test
    void rejectsCompositeGlyphs() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE).polygon(SQUARE).composite(0, 1, 0);
        for (String prep : new String[] { "", "PUSHB 1 1 INSTCTRL" }) {
            HintedSize size = read(builder.table("prep", HintAssembler.bytes(prep))).atSize(10);
            assertMessage("glyph 2: hinting does not support composite glyphs yet", size, 2);
            assertEquals(4, size.glyph(0).pointCount());
        }
    }

    @Test
    void failureOfOneGlyphDoesNotAffectOthers() throws FontFormatException {
        byte[] truncated = { 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0 };
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes("PUSHB 1 POP POP"))
                .polygon(SQUARE).glyph(truncated).glyph(new byte[] { 0, 1 }));
        HintedSize size = face.atSize(10);
        assertMessage("glyph 0: glyph program, byte 3 (POP): there are too few elements on the stack", size, 0);
        assertThrows(FontFormatException.class, () -> size.glyph(2));
        assertThrows(FontFormatException.class, () -> size.glyph(3));
        assertEquals(6 * 64, size.glyph(1).advanceWidth());
        assertEquals(4, face.numGlyphs());
        assertThrows(IndexOutOfBoundsException.class, () -> size.glyph(4));
        assertThrows(IndexOutOfBoundsException.class, () -> size.glyph(-1));
    }

    @Test
    void failureOfPrepAffectsOneSize() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE)
                .table("prep", HintAssembler.bytes("MPPEM PUSHB 12 EQ IF POP EIF")));
        assertThrows(FontFormatException.class, () -> face.atSize(12));
        assertEquals(4, face.atSize(13).glyph(0).pointCount());
        assertThrows(IllegalArgumentException.class, () -> face.atSize(0));
    }

    /** All points are at the origin and have the same flags. Four numbers are left for the phantom points. */
    @ParameterizedTest
    @ValueSource(ints = { 65531, 65532, 65536 })
    void limitsPoints(int count) throws FontFormatException {
        int runs = (count + 255) / 256;
        ByteBuffer glyph = ByteBuffer.allocate(14 + 2 * runs).putShort((short) 1).putShort(10, (short) (count - 1));
        glyph.position(14);
        for (int i = 0; i < runs; i++) {
            // on the curve, repeated, and with the same coordinates as the previous point
            glyph.put((byte) 0x39).put((byte) (Math.min(256, count - 256 * i) - 1));
        }
        HintedSize size = read(new HintFontBuilder().glyph(glyph.array())).atSize(10);
        if (count == 65531) {
            assertEquals(count, size.glyph(0).pointCount());
        } else {
            assertMessage("glyph 0: hinting supports up to 65531 points, but there are " + count, size, 0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "head", "maxp", "hhea", "hmtx", "loca", "glyf" })
    void requiresTables(String tag) {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE);
        builder.table(tag);
        if (tag.equals("glyf")) {
            builder.table("loca", 0, 0, 0, 0, 0, 0, 0, 9); // beyond the end
        }
        assertThrows(FontFormatException.class, () -> read(builder));
    }

    @Test
    void rejectsMalformedFonts() {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE);
        builder.tables.put("vhea", verticalHeader(1));
        builder.table("vmtx", 0, 0, 0); // too short
        assertThrows(FontFormatException.class, () -> read(builder));
        HintFontBuilder fpgm = new HintFontBuilder().polygon(SQUARE).table("fpgm", HintAssembler.bytes("POP"));
        assertThrows(FontFormatException.class, () -> read(fpgm));
        byte[] cff = new HintFontBuilder().polygon(SQUARE).build();
        ByteBuffer.wrap(cff).putInt(0x4F54544F); // OTTO
        assertThrows(FontFormatException.class,
                () -> HintedFace.read(new FontFile(new FontReader(cff)).directory(0)));
    }

    @Test
    void readsFacesOfCollections() throws FontFormatException {
        FontFile file = new FontFile(new FontReader(new HintFontBuilder()
                .polygon(SQUARE, HintAssembler.bytes(ROUND_SQUARE)).buildCollection(2)));
        for (int i = 0; i < 2; i++) {
            assertEquals("M 2 0 L 8 0 L 8 11 L 2 11 Z",
                    path(HintedFace.read(file.directory(i)).atSize(15).glyph(0)));
        }
    }

    /** Hinting is separate from the face, which still opens the font and returns the original outline. */
    @Test
    void doesNotAffectUnhintedFaces() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes(ROUND_SQUARE))
                .table("fpgm", HintAssembler.bytes("POP"));
        assertThrows(FontFormatException.class, () -> read(builder));
        FontFace face = new FontFile(new FontReader(builder.build())).face(0);
        assertEquals("M 100 0 L 500 0 L 500 700 L 100 700 Z", path(face.outline(0)));
    }

    private static HintedFace read(HintFontBuilder builder) throws FontFormatException {
        return HintedFace.read(new FontFile(new FontReader(builder.build())).directory(0));
    }

    private static void assertMessage(String expected, HintedSize size, int glyphId) {
        assertEquals(expected, assertThrows(FontFormatException.class, () -> size.glyph(glyphId)).getMessage());
    }

    private static void assertPoints(String expected, HintedGlyph glyph) {
        int[] coordinates = new int[2 * glyph.pointCount()];
        for (int i = 0; i < glyph.pointCount(); i++) {
            coordinates[2 * i] = glyph.x(i);
            coordinates[2 * i + 1] = glyph.y(i);
        }
        assertEquals(expected, join(coordinates));
    }

    private static void assertVertical(int top, int bottom, HintFontBuilder builder) throws FontFormatException {
        assertEquals("0 " + top + " 0 " + bottom, vertical(read(builder), 0));
    }

    private static String vertical(HintedFace face, int glyphId) {
        return join(Arrays.copyOfRange(face.phantomPoints(glyphId, 100, 700), 4, 8));
    }

    private static String path(Outline outline) {
        return CharStrings.Path.of(outline).toString();
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }

    /** Returns {@code hmtx} for pairs of advance width and left side bearing. */
    private static int[] metrics(int... values) {
        int[] table = new int[2 * values.length];
        for (int i = 0; i < values.length; i++) {
            table[2 * i] = values[i] >> 8;
            table[2 * i + 1] = values[i];
        }
        return table;
    }

    private static byte[] verticalHeader(int metricCount) {
        return ByteBuffer.allocate(36).putShort(0, (short) 1).putShort(34, (short) metricCount).array();
    }
}
