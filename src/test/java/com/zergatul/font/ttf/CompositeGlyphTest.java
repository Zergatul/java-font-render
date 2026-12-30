package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CompositeGlyph.Component;
import com.zergatul.font.ttf.CompositeGlyph.Placement;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompositeGlyphTest {

    static final int WORDS = 0x0001;
    static final int XY = 0x0002;
    static final int ROUND = 0x0004;
    static final int SCALE = 0x0008;
    static final int MORE = 0x0020;
    static final int XY_SCALE = 0x0040;
    static final int TWO_BY_TWO = 0x0080;
    static final int INSTRUCTIONS = 0x0100;
    static final int USE_MY_METRICS = 0x0200;
    static final int OVERLAP = 0x0400;
    static final int SCALED_OFFSET = 0x0800;
    static final int UNSCALED_OFFSET = 0x1000;

    @Test
    void readsEveryArgumentEncoding() throws IOException {
        CompositeGlyph glyph = read(composite()
                .int16(XY | MORE).int16(1).int8(127, -128)
                .int16(XY | WORDS | MORE).int16(2).int16(32767).int16(-32768)
                .int16(MORE).int16(3).int8(127, 255)
                .int16(WORDS).int16(4).int16(32768).int16(65535));
        assertEquals(GlyfTableTest.BOUNDS, glyph.bounds());
        assertEquals(List.of(
                unscaled(1, new Placement.Offset(127, -128, false, false, false)),
                unscaled(2, new Placement.Offset(32767, -32768, false, false, false)),
                unscaled(3, new Placement.PointMatch(127, 255)),
                unscaled(4, new Placement.PointMatch(32768, 65535))), glyph.components());
        assertFalse(glyph.overlap());
    }

    @Test
    void readsEveryTransform() throws IOException {
        CompositeGlyph glyph = read(composite()
                .int16(XY | SCALE | MORE).int16(1).int8(1, 2).int16(0x7FFF)
                .int16(XY | XY_SCALE | MORE).int16(2).int8(3, 4).int16(0x8000).int16(0x2000)
                .int16(XY | TWO_BY_TWO).int16(3).int8(5, 6).int16(0x4000).int16(0xE000).int16(0x1000).int16(1));
        assertEquals(List.of(
                new Component(1, 32767 / 16384.0, 0, 0, 32767 / 16384.0, offset(1, 2), false),
                new Component(2, -2, 0, 0, 0.5, offset(3, 4), false),
                new Component(3, 1, -0.5, 0.25, 1 / 16384.0, offset(5, 6), false)), glyph.components());
    }

    @ParameterizedTest
    @CsvSource({
            "0, false, false",
            SCALED_OFFSET + ", true, false",
            UNSCALED_OFFSET + ", false, false",
            (SCALED_OFFSET | UNSCALED_OFFSET) + ", false, true" // contradictory, so the default applies
    })
    void offsetsAreUnscaledByDefault(int flags, boolean scaled, boolean ambiguous) throws IOException {
        CompositeGlyph glyph = read(composite().int16(XY | flags).int16(0).int8(1, 2));
        assertEquals(List.of(unscaled(0, new Placement.Offset(1, 2, scaled, ambiguous, false))), glyph.components());
    }

    @Test
    void preservesRoundingAndMetricsFlags() throws IOException {
        CompositeGlyph glyph = read(composite()
                .int16(XY | ROUND | MORE).int16(0).int8(1, 2)
                .int16(XY | USE_MY_METRICS).int16(0).int8(1, 2));
        assertEquals(List.of(
                unscaled(0, new Placement.Offset(1, 2, false, false, true)),
                new Component(0, 1, 0, 0, 1, offset(1, 2), true)), glyph.components());
    }

    @Test
    void overlapIsTakenFromTheFirstComponent() throws IOException {
        assertTrue(read(composite()
                .int16(XY | OVERLAP | MORE).int16(0).int8(0, 0)
                .int16(XY).int16(0).int8(0, 0)).overlap());
        assertFalse(read(composite()
                .int16(XY | MORE).int16(0).int8(0, 0)
                .int16(XY | OVERLAP).int16(0).int8(0, 0)).overlap());
    }

    @Test
    void ignoresReservedFlags() throws IOException {
        assertEquals(read(composite().int16(XY).int16(0).int8(1, 2)),
                read(composite().int16(XY | 0xE010).int16(0).int8(1, 2)));
    }

    @Test
    void skipsInstructionsDeclaredByAnyComponent() throws IOException {
        CompositeGlyph glyph = read(composite()
                .int16(XY | INSTRUCTIONS | MORE).int16(0).int8(0, 0)
                .int16(XY).int16(0).int8(0, 0)
                .int16(3).int8(1, 2, 3)
                .int8(0)); // padding
        assertEquals(2, glyph.components().size());
        assertFalse(glyph.runsInstructions());
        assertTrue(read(composite()
                .int16(XY | MORE).int16(0).int8(0, 0)
                .int16(XY | INSTRUCTIONS).int16(0).int8(0, 0)
                .int16(0)).runsInstructions());
    }

    @Test
    void rejectsInstructionsOutsideOfGlyph() {
        assertError("glyph 0, offset 18: cannot skip 3 bytes, 2 remaining",
                composite().int16(XY | INSTRUCTIONS).int16(0).int8(0, 0).int16(3).int8(1, 2));
        assertError("glyph 0, offset 24: cannot skip 3 bytes, 2 remaining",
                composite().int16(XY | INSTRUCTIONS | MORE).int16(0).int8(0, 0)
                        .int16(XY).int16(0).int8(0, 0).int16(3).int8(1, 2));
    }

    @Test
    void rejectsUnknownGlyph() {
        assertError("glyph 0, offset 18: component 1 refers to glyph 5, but there are only 5 glyphs",
                composite().int16(XY | MORE).int16(4).int8(0, 0).int16(XY).int16(5).int8(0, 0));
    }

    @Test
    void rejectsFirstComponentAttachedToPoint() {
        assertError("glyph 0, offset 10: component 0 has no preceding points to be attached to",
                composite().int16(0).int16(1).int8(0, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = { SCALE | XY_SCALE, SCALE | TWO_BY_TWO, XY_SCALE | TWO_BY_TWO, SCALE | XY_SCALE | TWO_BY_TWO })
    void rejectsConflictingScales(int flags) {
        assertError(String.format("glyph 0, offset 10: component 0 has conflicting scale flags 0x%04X", flags),
                composite().int16(XY | flags).int16(1).int8(0, 0).bytes(new byte[14]));
    }

    @Test
    void rejectsEveryTruncatedLength() throws IOException {
        byte[] glyph = composite()
                .int16(XY | WORDS | SCALE | MORE).int16(1).int16(1).int16(2).int16(3)
                .int16(XY_SCALE | MORE).int16(1).int8(1, 2).int16(3).int16(4)
                .int16(XY | TWO_BY_TWO | INSTRUCTIONS).int16(1).int8(1, 2).int16(3).int16(4).int16(5).int16(6)
                .int16(2).int8(1, 2).toArray();
        assertEquals(3, read(new Data().bytes(glyph)).components().size());
        for (int length = 1; length < glyph.length; length++) {
            Data truncated = new Data().bytes(Arrays.copyOf(glyph, length));
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void limitsComponentCount() throws IOException {
        Data data = composite();
        for (int i = 0; i < 65534; i++) {
            data.int16(XY | MORE).int16(1).int8(0, 0);
        }
        byte[] start = data.toArray();
        assertEquals(65535, read(data.int16(XY).int16(1).int8(0, 0)).components().size());
        assertError("glyph 0, offset 393220: more than 65535 components", new Data().bytes(start)
                .int16(XY | MORE).int16(1).int8(0, 0).int16(XY).int16(1).int8(0, 0));
    }

    private static Component unscaled(int glyphId, Placement placement) {
        return new Component(glyphId, 1, 0, 0, 1, placement, false);
    }

    private static Placement offset(int x, int y) {
        return new Placement.Offset(x, y, false, false, false);
    }

    private static Data composite() {
        return new Data().header(-1);
    }

    private static void assertError(String expected, Data glyph) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(glyph));
        assertEquals(expected, e.getMessage());
    }

    /** Reads the first glyph of a font whose other four glyphs are malformed, which must go unnoticed. */
    private static CompositeGlyph read(Data glyph) throws FontFormatException {
        Data malformed = new Data().int8(0);
        return assertInstanceOf(CompositeGlyph.class,
                GlyfTableTest.table(glyph, malformed, malformed, malformed, malformed).glyph(0));
    }
}
