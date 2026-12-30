package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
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

    /** The last glyph has no program. */
    @Test
    void programsSelectDropOutControl() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes("PUSHB 1 POP"))
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 4 SCANTYPE"))
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 0 SCANCTRL"))
                .polygon(SQUARE, HintAssembler.bytes("PUSHW 511 SCANCTRL"))
                .polygon(SQUARE);
        // Without instructions, it is off. SCANTYPE alone does not turn it on.
        assertDropOutControls("DISABLED DISABLED DISABLED SIMPLE_WITH_STUBS DISABLED", builder, "", 10);
        assertDropOutControls("DISABLED DISABLED DISABLED SMART DISABLED", builder, "PUSHB 5 SCANTYPE", 10);
        String prep = "PUSHW 268 SCANCTRL PUSHB 5 SCANTYPE"; // up to 12 pixels per em
        assertDropOutControls("SMART SMART_WITH_STUBS DISABLED SMART SMART", builder, prep, 12);
        assertDropOutControls("DISABLED DISABLED DISABLED SMART DISABLED", builder, prep, 13);
        // Types without a rule turn it off, but a glyph can still select another one.
        assertDropOutControls("DISABLED SMART_WITH_STUBS DISABLED DISABLED DISABLED",
                builder, "PUSHW 511 SCANCTRL PUSHB 2 SCANTYPE", 10);
        // If the programs of glyphs are disabled, the settings of prep still apply, unless it reverts these as well.
        assertDropOutControls("SMART SMART SMART SMART SMART", builder, prep + " PUSHB 1 1 INSTCTRL", 10);
        assertDropOutControls("DISABLED DISABLED DISABLED SIMPLE_WITH_STUBS DISABLED",
                builder, prep + " PUSHB 2 2 INSTCTRL", 10);
    }

    @Test
    void componentsKeepTheirDropOutControl() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE)
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 4 SCANTYPE"))
                .composite(1, 0, null).composite(2, 1, HintAssembler.bytes("PUSHB 1 POP"))
                .composite(2, 1, HintAssembler.bytes("PUSHB 0 SCANTYPE")).composite(0, 4, null);
        HintedSize size = read(builder.table("prep", HintAssembler.bytes("PUSHW 511 SCANCTRL PUSHB 5 SCANTYPE")))
                .atSize(10);
        assertEquals("SMART_WITH_STUBS SMART", dropOutControls(size.glyph(2)));
        // A program that does not change the settings leaves those of the components.
        assertEquals("SMART_WITH_STUBS SMART SMART_WITH_STUBS", dropOutControls(size.glyph(3)));
        assertEquals("SIMPLE_WITH_STUBS SIMPLE_WITH_STUBS SIMPLE_WITH_STUBS", dropOutControls(size.glyph(4)));
        assertEquals("SMART SIMPLE_WITH_STUBS SIMPLE_WITH_STUBS SIMPLE_WITH_STUBS", dropOutControls(size.glyph(5)));
    }

    @Test
    void compositeCanExplicitlyRestoreThePreparedMode() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes("PUSHW 511 SCANCTRL"))
                .composite(0, 0, HintAssembler.bytes("PUSHB 0 SCANCTRL"))
                .composite(0, 0, HintAssembler.bytes("PUSHW 2058 SCANCTRL")) // disable only above 10 ppem
                .composite(0, 0, HintAssembler.bytes("PUSHB 5 SCANTYPE"));
        HintedFace face = read(builder.table("prep", HintAssembler.bytes("PUSHB 5 SCANTYPE")));
        assertEquals("DISABLED DISABLED", dropOutControls(face.atSize(10).glyph(1)));
        assertEquals("SMART SMART", dropOutControls(face.atSize(10).glyph(2)));
        assertEquals("DISABLED DISABLED", dropOutControls(face.atSize(11).glyph(2)));
        assertEquals("DISABLED DISABLED", dropOutControls(face.atSize(10).glyph(3)));
    }

    private static void assertDropOutControls(String expected, HintFontBuilder builder, String prep, int pixelsPerEm)
            throws FontFormatException {
        HintedSize size = read(builder.table("prep", HintAssembler.bytes(prep))).atSize(pixelsPerEm);
        List<String> actual = new ArrayList<>();
        for (int glyphId = 0; glyphId < 5; glyphId++) {
            actual.add(dropOutControls(size.glyph(glyphId)));
        }
        assertEquals(expected, String.join(" ", actual), prep);
    }

    private static String dropOutControls(HintedGlyph glyph) {
        return IntStream.range(0, glyph.contourCount()).mapToObj(contour -> glyph.dropOutControl(contour).name())
                .collect(Collectors.joining(" "));
    }

    // Composite glyphs, at 15 pixels per em if not noted otherwise. The hinted square is 128 0 512 0 512 704 128 704.

    @Test
    void movesHintedComponents() throws FontFormatException {
        // Both coordinates are rounded after scaling: 31.68 to 32, which is half a pixel and goes up, and 96.
        assertPoints("128 0 512 0 512 704 128 704 160 96 544 96 544 800 160 800",
                squares(null, new int[] { XY, 0, 33, 100 }));
        HintedGlyph glyph = squares(null, new int[] { XY | ROUND, 0, 33, 100 });
        assertPoints("128 0 512 0 512 704 128 704 192 128 576 128 576 832 192 832", glyph);
        assertEquals("M 2 0 L 8 0 L 8 11 L 2 11 Z M 3 2 L 9 2 L 9 13 L 3 13 Z", path(glyph));
        assertEquals(9 * 64, glyph.advanceWidth());
    }

    @Test
    void transformsHintedComponents() throws FontFormatException {
        String first = "128 0 512 0 512 704 128 704 ";
        assertPoints(first + "160 96 352 96 352 448 160 448",
                squares(null, new int[] { XY | SCALE, 0, 100, 100, 0x2000 }));
        assertPoints(first + "-32 96 -416 96 -416 448 -32 448",
                squares(null, new int[] { XY | XY_SCALE, 0, 100, 100, -0x4000, 0x2000 }));
        // x is the negative y, and y is x.
        assertPoints(first + "96 224 96 608 -608 608 -608 224",
                squares(null, new int[] { XY | TWO_BY_TWO, 0, 100, 100, 0, 0x4000, -0x4000, 0 }));
    }

    /** Scaling an offset does not mirror or rotate it. FreeType also scales it if both flags are set. */
    @Test
    void scalesOffsets() throws FontFormatException {
        String moved = "128 0 512 0 512 704 128 704 -16 48 -208 48 -208 400 -16 400";
        int[] component = { XY | XY_SCALE | SCALED_OFFSET, 0, 100, 100, -0x2000, 0x2000 };
        assertPoints(moved, squares(null, component));
        component[0] |= UNSCALED_OFFSET;
        assertPoints(moved, squares(null, component));
        component[0] = XY | XY_SCALE | UNSCALED_OFFSET;
        assertPoints("128 0 512 0 512 704 128 704 32 96 -160 96 -160 448 32 448", squares(null, component));
        // Without a matrix, there is nothing to scale with.
        assertPoints("128 0 512 0 512 704 128 704 224 96 608 96 608 800 224 800",
                squares(null, new int[] { XY | SCALED_OFFSET, 0, 100, 100 }));
    }

    @Test
    void attachesHintedPoints() throws FontFormatException {
        assertPoints("128 0 512 0 512 704 128 704 512 704 896 704 896 1408 512 1408",
                squares(null, new int[] { 0, 0, 2, 0 }));
        // The matrix applies first, and a component without points is not attached at all.
        assertPoints("128 0 512 0 512 704 128 704 512 704 704 704 704 1056 512 1056",
                squares(null, new int[] { SCALE, 0, 2, 0, 0x2000 }));
        assertPoints("128 0 512 0 512 704 128 704", squares(null, new int[] { 0, 1, 99, 99 }));
    }

    /** At 10 pixels per em, both glyphs have their origin at 26 / 64. */
    @Test
    void componentsCanProvideMetrics() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE)
                .composite(100, 700, new int[][] { { XY, 0, 0, 0 } }, (int[]) null)
                .composite(100, 700, new int[][] { { XY, 0, 0, 0 }, { XY | INSTRUCTIONS, 0, 0, 0 } })
                .composite(100, 700, new int[][] { { XY | USE_MY_METRICS, 0, 100, 0 } }, (int[]) null)
                .table("hmtx", metrics(570, 60, 1000, 60, 1000, 60, 1000, 60));
        HintedSize size = read(builder).atSize(10);
        // Neither missing nor empty instructions round the origin of the composite glyph itself.
        for (int glyphId = 1; glyphId < 3; glyphId++) {
            assertEquals(38, size.glyph(glyphId).x(0));
            assertEquals(10 * 64, size.glyph(glyphId).advanceWidth());
        }
        // The component has rounded its own one, which does not follow the offset.
        assertPoints("128 0 384 0 384 448 128 448", size.glyph(3));
        assertEquals(6 * 64, size.glyph(3).advanceWidth());
        size = read(builder.table("prep", HintAssembler.bytes("PUSHB 1 1 INSTCTRL"))).atSize(10);
        assertEquals(128 - 26, size.glyph(3).x(0));
    }

    /** The program copies the original and current position of the first phantom point, and moves the second one. */
    @Test
    void compositeProgramsUseHintedComponents() throws FontFormatException {
        HintedFace face = read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes(ROUND_SQUARE))
                .composite(100, 700, new int[][] { { XY, 0, 0, 0 }, { XY | INSTRUCTIONS, 0, 100, 0 } },
                        HintAssembler.bytes("SVTCA[1] PUSHB 0 8 GC[1] SCFS PUSHB 1 8 GC[0] SCFS PUSHW 9 700 SCFS "
                                + "PUSHB 2 6 7 MD[1] SCFS PUSHB 3 7 GC[1] SCFS"))
                .table("hmtx", metrics(570, 60, 570, 60)));
        HintedGlyph glyph = face.atSize(15).glyph(1);
        // The origin is at 38 before and 64 after rounding. The hinted square is 384 wide and starts at 128 + 96.
        assertPoints("-26 0 0 0 320 704 160 704 160 0 544 0 544 704 160 704", glyph);
        assertEquals(10 * 64, glyph.advanceWidth()); // 636
    }

    @Test
    void doesNotRoundOffsetsIfPrepDisablesHinting() throws FontFormatException {
        HintedSize size = read(new HintFontBuilder().polygon(SQUARE)
                .composite(0, 0, new int[][] { { XY | ROUND | INSTRUCTIONS, 0, 33, 100 } }, HintAssembler.bytes("POP"))
                .table("prep", HintAssembler.bytes("PUSHB 1 1 INSTCTRL"))).atSize(15);
        assertPoints("128 96 512 96 512 768 128 768", size.glyph(1));
    }

    /** The program needs 36 points in the twilight zone. The one of a small component only leaves 30 of them. */
    @Test
    void twilightZoneDoesNotGrowAgain() throws FontFormatException {
        int[] program = HintAssembler.bytes("PUSHB 0 SZPS PUSHB 35 MDAP");
        int[] same = { XY | INSTRUCTIONS, 0, 0, 0 };
        HintedSize size = read(new HintFontBuilder().limits(2, 100, 64, 32, 8, 256, 1000)
                .polygon(SQUARE).polygon(SQUARE, HintAssembler.bytes("PUSHB 0 MDAP"))
                .composite(0, 0, new int[][] { same, same, same, same }, program)
                .composite(0, 0, new int[][] { { XY, 1, 0, 0 }, same, same, same }, program)).atSize(10);
        assertEquals(16, size.glyph(2).pointCount());
        assertMessage("glyph 3: glyph program, byte 5 (MDAP[0]): point 35 does not exist, the twilight zone has 30 "
                + "points", size, 3);
    }

    /** IUP would not move anything if the points were still touched by the programs of the components. */
    @Test
    void compositeProgramsStartWithUntouchedPoints() throws FontFormatException {
        assertPoints("128 64 512 64 512 768 128 768 128 0 512 0 512 704 128 704",
                squares("SVTCA[0] PUSHB 0 64 SCFS IUP[0]", new int[] { XY | INSTRUCTIONS, 0, 0, 0 }));
    }

    @Test
    void onlyLastComponentEnablesInstructions() throws FontFormatException {
        HintedSize size = read(new HintFontBuilder().polygon(SQUARE).glyph(new byte[0])
                .composite(0, 0, new int[][] { { XY | INSTRUCTIONS, 0, 0, 0 }, { XY, 0, 0, 0 } },
                        HintAssembler.bytes("POP"))
                .composite(0, 0, new int[][] { { XY | INSTRUCTIONS, 1, 0, 0 } }, HintAssembler.bytes("POP")))
                .atSize(10);
        assertEquals(8, size.glyph(2).pointCount());
        HintedGlyph empty = size.glyph(3); // Its instructions do not run either.
        assertEquals(0, empty.contourCount());
        assertEquals(6 * 64, empty.advanceWidth());
    }

    /** Each program increases numbers in the storage area, the control values and the twilight zone. */
    @Test
    void programsOfOneGlyphShareTheirState() throws FontFormatException {
        String increase = "SVTCA[1] PUSHB 0 DUP RS PUSHB 1 ADD WS PUSHB 0 DUP RCVT PUSHB 2 ADD WCVTP "
                + "PUSHB 0 SZPS PUSHB 0 DUP GC[0] PUSHB 4 ADD SCFS PUSHB 0 GC[0] PUSHB 1 SZPS ";
        // Record the rounded value before disabling rounding for the rest of this program.
        String copy = increase + "PUSHB 0 RS ADD PUSHB 0 RCVT ADD PUSHB 0 SWAP SCFS PUSHB 2 77 ROUND[00] ROFF SCFS";
        HintedFace face = read(new HintFontBuilder().table("cvt ", 0, 0).polygon(SQUARE, HintAssembler.bytes(copy))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY, 0, 0, 0 }, { XY | INSTRUCTIONS, 0, 0, 0 } },
                        HintAssembler.bytes(copy.replace("PUSHB 0 SWAP", "PUSHB 1 SWAP"))));
        HintedSize size = face.atSize(10);
        for (int i = 0; i < 2; i++) { // The next glyph does not see any of it.
            assertEquals(7, size.glyph(0).x(0));
            HintedGlyph glyph = size.glyph(1);
            assertEquals("7 14 21 28", join(new int[] { glyph.x(0), glyph.x(4), glyph.x(8), glyph.x(1) }));
            assertEquals("64 64 64", join(new int[] { glyph.x(2), glyph.x(6), glyph.x(10) }));
        }
    }

    @Test
    void nestedGlyphsNumberTheirOwnPoints() throws FontFormatException {
        // The inner glyph moves its second contour, and the outer one attaches the inner one to its first component.
        HintedGlyph glyph = read(new HintFontBuilder().polygon(SQUARE)
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { INSTRUCTIONS, 0, 2, 0 } },
                        HintAssembler.bytes("SVTCA[1] PUSHB 4 0 SCFS PUSHB 4 SRP1 PUSHB 1 SHC[1]"))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { 0, 1, 1, 4 } }, (int[]) null)).atSize(10).glyph(2);
        assertPoints("64 0 320 0 320 448 64 448 384 -448 640 -448 640 0 384 0 320 0 576 0 576 448 320 448", glyph);
        assertEquals(3, glyph.contourCount());
        assertEquals(11, glyph.contourEnd(2));
    }

    @Test
    void nestedZoneShiftPreservesTheOrigin() throws FontFormatException {
        // SHZ must stop at the last local contour point even when another component precedes this one.
        HintedGlyph glyph = read(new HintFontBuilder().polygon(SQUARE)
                .composite(0, 0, new int[][] { { XY | INSTRUCTIONS, 0, 0, 0 } },
                        HintAssembler.bytes("SVTCA[1] PUSHB 0 64 SHPIX PUSHB 0 SRP1 PUSHB 1 SHZ[1]"))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY | USE_MY_METRICS, 1, 0, 0 } }, (int[]) null))
                .atSize(10).glyph(2);
        assertPoints("64 0 320 0 320 448 64 448 128 0 384 0 384 448 128 448", glyph);
        assertEquals(6 * 64, glyph.advanceWidth());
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
    void rejectsMalformedCompositeGlyphs() throws FontFormatException {
        HintedSize size = read(new HintFontBuilder().polygon(SQUARE).polygon(SQUARE, HintAssembler.bytes("POP"))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY, 1, 0, 0 } }, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY | INSTRUCTIONS, 0, 0, 0 } },
                        HintAssembler.bytes("PUSHB 12 MDAP"))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { 0, 0, 4, 0 } }, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { 0, 0, 0, 4 } }, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 7, 0, 0 } }, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY, 6, 0, 0 } }, (int[]) null)).atSize(10);
        assertMessage("glyph 1: glyph program, byte 0 (POP): there are too few elements on the stack", size, 2);
        assertMessage("glyph 3: glyph program, byte 2 (MDAP[0]): point 12 does not exist, the glyph has 12 points",
                size, 3);
        String unsupported = " such points and phantom points are not supported";
        assertMessage("glyph 4: component 1 is attached by preceding point 4, but there are only 4" + unsupported,
                size, 4);
        assertMessage("glyph 5: component 1 is attached by its own point 4, but there are only 4" + unsupported,
                size, 5);
        assertMessage("glyph 6: glyph is a component of itself", size, 6);
        assertMessage("glyph 7: glyph is a component of itself", size, 7);
        assertEquals(4, size.glyph(0).pointCount());
    }

    /** Every glyph from 1 on only contains the previous one. */
    @Test
    void limitsNestedGlyphs() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().polygon(SQUARE);
        for (int i = 0; i < 65; i++) {
            builder.composite(0, 0, new int[][] { { XY, i, 100, 0 } }, (int[]) null);
        }
        HintedSize size = read(builder).atSize(10);
        assertEquals(64 + 64 * 64, size.glyph(64).x(0));
        assertMessage("glyph 1: composite glyphs are nested more than 64 levels deep", size, 65);
    }

    @Test
    void limitsPointsAndComponentsInTotal() throws FontFormatException {
        int[][] many = new int[16382][];
        Arrays.fill(many, new int[] { XY, 0, 0, 0 });
        int[][] empty = new int[40000][];
        Arrays.fill(empty, new int[] { XY, 1, 0, 0 });
        HintedSize size = read(new HintFontBuilder().polygon(SQUARE).glyph(new byte[0])
                .composite(0, 0, many, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 2, 0, 0 }, { XY, 0, 0, 0 } }, (int[]) null)
                .composite(0, 0, empty, (int[]) null)
                .composite(0, 0, new int[][] { { XY, 4, 0, 0 }, { XY, 4, 0, 0 } }, (int[]) null)).atSize(10);
        assertEquals(65528, size.glyph(2).pointCount());
        assertMessage("glyph 0: hinting supports up to 65531 points, but there are 65532", size, 3);
        assertEquals(0, size.glyph(4).pointCount());
        assertMessage("glyph 4: outline exceeds 65535 components in total", size, 5);
    }

    @Test
    void limitsStepsOfAllPrograms() throws FontFormatException {
        int[][] many = new int[1000][];
        Arrays.fill(many, new int[] { XY, 2, 0, 0 });
        // The 70th storage copy alone takes the total over the limit. There is no later program to catch it.
        int[][] writers = new int[70][];
        Arrays.fill(writers, new int[] { XY, 3, 0, 0 });
        HintFontBuilder builder = new HintFontBuilder().limits(2, 16, 60000, 32, 8, 256, 1000)
                .table("fpgm", HintAssembler.bytes("PUSHB 0 FDEF " + "NOT ".repeat(1000) + "ENDF"))
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 0 PUSHW 2500 0 LOOPCALL"))
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, { XY, 0, 0, 0 } }, (int[]) null)
                // Few steps, but a program that is long, and one that copies the storage area
                .polygon(SQUARE, HintAssembler.bytes("PUSHW 30001 JMPR " + "NOT ".repeat(30000)))
                .polygon(SQUARE, HintAssembler.bytes("PUSHB 0 1 WS"))
                .composite(0, 0, many, (int[]) null)
                .composite(0, 0, writers, (int[]) null)
                .composite(0, 0, Arrays.copyOf(writers, 69), (int[]) null);
        HintedSize size = read(builder).atSize(10);
        assertEquals(69 * 4, size.glyph(6).pointCount());
        for (int glyphId : new int[] { 0, 2, 3 }) {
            assertEquals(4, size.glyph(glyphId).pointCount());
        }
        for (int glyphId : new int[] { 1, 4, 5 }) {
            String message = assertThrows(FontFormatException.class, () -> size.glyph(glyphId)).getMessage();
            assertTrue(message.endsWith("this program and those of preceding components need more than 4194304 steps"),
                    message);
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

    /**
     * Hints a glyph at 15 pixels per em, whose first component is the unchanged square. Glyph 1 is empty.
     *
     * @param program null for no instructions
     */
    private static HintedGlyph squares(String program, int[] second) throws FontFormatException {
        return read(new HintFontBuilder().polygon(SQUARE, HintAssembler.bytes(ROUND_SQUARE)).glyph(new byte[0])
                .composite(0, 0, new int[][] { { XY, 0, 0, 0 }, second },
                        program == null ? null : HintAssembler.bytes(program))).atSize(15).glyph(2);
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
