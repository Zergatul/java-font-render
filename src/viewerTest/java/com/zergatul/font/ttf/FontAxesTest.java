package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TestFont.Axis;
import com.zergatul.font.ttf.TestFont.Instance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FontAxesTest {

    @Test
    void variableOutlinesCanBeAdjusted() throws FontFormatException {
        FontAxes axes = TestFont.variable().open().axes();
        assertTrue(axes.isVariable() && axes.isAdjustable());
        assertEquals("", axes.explanation());
        assertEquals(List.of(400.0, 100.0), axes.defaults());
        assertEquals(List.of(), axes.instances());
        assertTrue(axes.instance(axes.defaults()).coordinates().isDefault());

        List<Double> bold = axes.with(axes.defaults(), 0, 5000); // limited to the range
        assertEquals(List.of(900.0, 100.0), bold);
        assertEquals(List.of(900.0, 50.0), axes.with(bold, 1, -1));
        assertEquals(List.of(400.0, 100.0), axes.defaults());
        assertEquals(new NormalizedCoordinates(NormalizedCoordinates.ONE, 0), axes.instance(bold).coordinates());
    }

    @Test
    void trueTypeOutlinesCanBeAdjusted() throws FontFormatException {
        FontAxes axes = TestFont.variableTrueType(new Instance("Bold", 900, 100)).open().axes();
        assertTrue(axes.isVariable() && axes.isAdjustable());
        assertEquals("", axes.explanation());
        assertEquals(List.of("Default", "Bold"), axes.instances().stream().map(FontAxes.Instance::label).toList());
        assertEquals(new NormalizedCoordinates(NormalizedCoordinates.ONE, 0),
                axes.instance(axes.instances().get(1).values()).coordinates());
    }

    @Test
    void namedInstancesIncludeTheDefaultOne() throws FontFormatException {
        FontAxes axes = TestFont.variable(new Instance("Bold", 700, 100), new Instance(null, 2000, 0),
                new Instance("Bold", 700, 100)).open().axes();
        assertEquals(List.of("Default", "Bold", "Instance 2", "Bold"),
                axes.instances().stream().map(FontAxes.Instance::label).toList());
        assertEquals(axes.defaults(), axes.instances().getFirst().values());
        assertEquals(List.of(900.0, 50.0), axes.instances().get(2).values());
        assertNotEquals(axes.instances().get(1), axes.instances().get(3)); // Both can be selected.

        axes = TestFont.variable(new Instance("Bold", 700, 100), new Instance("Regular", 400, 200)).open().axes();
        assertEquals(List.of("Bold", "Regular (default)"),
                axes.instances().stream().map(FontAxes.Instance::label).toList());
    }

    @Test
    void tellsWhatTheAxesChange() throws FontFormatException {
        assertEquals("The outline and its advance can change.",
                TestFont.variable().hvar(false).open().axes().effect());
        assertEquals("Using the default advance (the font has no 'HVAR' table).",
                TestFont.variable().open().axes().effect());
        TestFont trueType = TestFont.variableTrueType(); // The outlines provide the advances.
        assertEquals("The outline and its advance can change.", trueType.open().axes().effect());
        trueType.tables.remove("hmtx");
        assertEquals("Only the outline changes. This font has no usable horizontal metrics.",
                trueType.open().axes().effect());
        TestFont broken = TestFont.variable();
        broken.tables.put("HVAR", ByteBuffer.allocate(3));
        assertTrue(broken.open().axes().isAdjustable());
        assertTrue(broken.open().axes().effect().contains("table 'HVAR'"), broken.open().axes().effect());
    }

    /** The library applies the value of a setting to both axes, but an instance can have different ones. */
    @Test
    void axesWithTheSameTagAreSeparate() throws FontFormatException {
        TestFont font = TestFont.variable().axes(List.of(new Axis("wght", 0, 0, 100, false, null),
                new Axis("wght", 0, 100, 100, true, null)), new Instance("Curve", 50, 0));
        FontAxes axes = font.open().axes();
        assertEquals(new NormalizedCoordinates(NormalizedCoordinates.ONE / 2, -NormalizedCoordinates.ONE),
                axes.instance(axes.instances().get(1).values()).coordinates());
    }

    @Test
    void staticFontsHaveNoAxes() throws FontFormatException {
        TestFont withoutAxes = TestFont.variable().axes(List.of());
        for (TestFont font : List.of(new TestFont(), new TestFont().cff("CFF "), new TestFont().cff("CFF2"),
                withoutAxes)) {
            FontAxes axes = font.open().axes();
            assertFalse(axes.isVariable() || axes.isAdjustable());
            assertEquals("", axes.explanation());
            assertEquals(List.of(), axes.defaults());
            assertTrue(axes.instance(List.of()).coordinates().isDefault());
        }
    }

    @Test
    void unsupportedVariationsAreExplained() throws FontFormatException {
        TestFont trueType = new TestFont().axes(TestFont.AXES, new Instance("Bold", 700, 100));
        assertUnsupported("the outlines, horizontal metrics and positions of this font do not vary. Axes: wght, wdth.",
                trueType);
        trueType.tables.put("gvar", ByteBuffer.allocate(1));
        assertUnsupported("table 'gvar'", trueType);
        trueType.tables.put("gvar", ByteBuffer.wrap(GvarBuilder.table(1, true, new double[0][])));
        assertUnsupported("there are regions for 1 axes, but the font has 2", trueType);
        assertUnsupported("do not vary", new TestFont().cff("CFF ").axes(TestFont.AXES));
        assertUnsupported("do not vary", new TestFont().cff("CFF2").axes(TestFont.AXES));

        TestFont mapping = TestFont.variable();
        mapping.tables.put("avar", ByteBuffer.allocate(16).putInt(0, 0x00020000));
        assertUnsupported("unsupported version 2.0", mapping);
        mapping.tables.put("avar", ByteBuffer.allocate(1));
        assertUnsupported("table 'avar'", mapping);
        assertUnsupported("there are regions for 2 axes, but the font has 1",
                TestFont.variable().axes(TestFont.AXES.subList(0, 1)));
        assertUnsupported("wght, wght, wght, wght, wght, wght and 3 more.",
                new TestFont().axes(Collections.nCopies(9, TestFont.AXES.getFirst())));
    }

    private static void assertUnsupported(String reason, TestFont builder) throws FontFormatException {
        ViewerFont font = builder.open();
        FontAxes axes = font.axes();
        assertTrue(axes.isVariable());
        assertFalse(axes.isAdjustable());
        assertTrue(axes.explanation().contains(reason), axes.explanation());
        assertEquals(List.of(), axes.instances());
        assertTrue(axes.instance(axes.defaults()).coordinates().isDefault());
        font.render(0, new RenderSettings(10, 1, 1, 1, 0, 0));
    }

    @Test
    void malformedAxesDoNotPreventOpening() throws FontFormatException {
        TestFont truncated = TestFont.variable();
        truncated.tables.put("fvar", ByteBuffer.allocate(9).putInt(0, 0x00010000));
        TestFont unordered = TestFont.variable().axes(List.of(new Axis("wght", 5, 4, 9, false, null)));
        for (TestFont builder : List.of(truncated, unordered)) {
            ViewerFont font = builder.open();
            assertTrue(font.axes().isVariable());
            assertFalse(font.axes().isAdjustable());
            assertTrue(font.axes().explanation().startsWith("The axes of this font cannot be read: "),
                    font.axes().explanation());
            assertEquals(4, font.glyph(1).points().count());
        }
    }

    @ParameterizedTest
    @CsvSource({ "0.3, 0.3", "0.300003, 0.3", "400, 400", "-9.4, -9.4", "0.00002, 0.00002", "14.125, 14.125",
            "-32768, -32768", "1.33333, 1.33333" })
    void showsTheShortestNumber(double value, double expected) {
        assertEquals(expected, FontAxes.shortest(Fixed.toDouble(Fixed.of(value))));
    }

    @Test
    void shortestNumbersStayDifferent() {
        double previous = FontAxes.shortest(-1);
        for (int fixed = 1 - Fixed.ONE; fixed <= Fixed.ONE; fixed++) {
            double shortest = FontAxes.shortest(Fixed.toDouble(fixed));
            assertEquals(fixed, Fixed.of(shortest));
            assertTrue(shortest > previous);
            previous = shortest;
        }
    }
}
