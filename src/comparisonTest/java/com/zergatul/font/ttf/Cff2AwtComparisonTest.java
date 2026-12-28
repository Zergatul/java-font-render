package com.zergatul.font.ttf;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the outlines of faces with a {@code CFF2} table with the paths that AWT reads from the same file, see
 * {@link AwtFont}. All lines, cubic curves and control points have to be the same as far as AWT provides them, see
 * {@link #describe}. Fonts that the JDK does not support are left out and listed in the output.
 */
@Execution(ExecutionMode.CONCURRENT)
class Cff2AwtComparisonTest {

    /** AWT calculates with 16 bits before the binary point. */
    private static final double MAX_COORDINATE = 32000;

    /** AWT multiplies by a rounded matrix, which can take a fraction close to a whole number to its other side. */
    private static final double ROUNDING = 0.0005;

    private static final String PROGRAM = "10 20 rmoveto 100 0 50 60 0 70 rrcurveto -30 5 rlineto";

    /** What was compared. */
    private static final class Counts {
        int faces;
        int glyphs;
        int curves;
        int malformed;
        int tooLarge;
        final List<String> skipped = new ArrayList<>();

        @Override
        public String toString() {
            return glyphs + " glyphs with " + curves + " curves in " + faces + " CFF2 faces. " + malformed
                    + " more glyphs are malformed and " + tooLarge + " too large. " + skipped.size()
                    + " faces were skipped";
        }
    }

    @Test
    void generatedFonts() throws IOException {
        assumeSupport();
        RandomCharStrings generator = new RandomCharStrings(new Random(38));
        Counts counts = new Counts();
        for (int i = 0; i < 1000; i++) {
            Cff2Builder builder = generator.cff2Table();
            Cff2Table table = Cff2Table.read(new FontReader(builder.build()), new MaxpTable(builder.glyphCount()));
            int unitsPerEm = (int) Math.round(1 / table.fontMatrix().a());
            compare(font(builder, unitsPerEm, table.variationStore().orElseThrow().axisCount()), "font " + i, counts);
        }
        System.out.println("Compared generated fonts with AWT: " + counts);
        // AWT has no outlines at all for some of the fonts. Cff2ComparisonTest covers these too.
        assertTrue(counts.faces >= 500, counts::toString);
        assertTrue(counts.curves >= 30_000, counts::toString);
        assertEquals(0, counts.malformed);
    }

    @Test
    void realFonts() throws IOException {
        Counts counts = new Counts();
        for (Path path : FontTools.availableFonts()) {
            compare(Files.readAllBytes(path), path.toString(), counts);
        }
        System.out.println("Compared fonts with AWT: " + counts);
        counts.skipped.forEach(System.out::println);
        Assumptions.assumeTrue(counts.faces > 0, "There are no fonts with a CFF2 table that AWT supports");
    }

    @Test
    void detectsDifferences() throws IOException, AwtFont.UnsupportedException {
        assumeSupport();
        byte[] font = font(program(PROGRAM), 1000);
        String expected = describe(AwtFont.load(font, 1).face(0, 1, 1000).path(0));
        assertEquals("M 10 20 C 110 20 160 80 160 150 L 130 155 L 10 20", expected);
        assertEquals(expected, describe(AwtPath.of(outline(PROGRAM))));
        for (String other : List.of(PROGRAM.replace("60", "61"), PROGRAM.replace("60", "59"),
                PROGRAM.replace("-30 5 rlineto", ""), PROGRAM + " 1 hmoveto 2 hlineto")) {
            assertNotEquals(expected, describe(AwtPath.of(outline(other))));
        }
    }

    /** Compares all faces of a file that have the table. */
    private static void compare(byte[] bytes, String name, Counts counts) throws FontFormatException {
        FontFile file = new FontFile(new FontReader(bytes));
        AwtFont awt = null;
        for (int i = 0; i < file.faceCount(); i++) {
            TableDirectory tables = file.directory(i);
            if (!tables.isCff() || tables.find(Cff2Table.TAG).isEmpty()) {
                continue;
            }
            FontFace face = file.face(i);
            String message = name + ", face " + i;
            try {
                face.checkOutlines();
            } catch (FontFormatException e) {
                counts.skipped.add(message + ": " + e.getMessage());
                continue;
            }
            try {
                awt = awt == null ? AwtFont.load(bytes, file.faceCount()) : awt;
                compare(face, awt.face(i, face.numGlyphs(), face.unitsPerEm()), message, counts);
            } catch (AwtFont.UnsupportedException e) {
                counts.skipped.add(message + ": " + e.getMessage());
            }
        }
    }

    private static void compare(FontFace face, AwtFont.Glyphs awt, String name, Counts counts)
            throws AwtFont.UnsupportedException {
        // AWT can return empty paths for the entire face. Keep only the first difference until we know.
        record Difference(int glyphId, String expected, String actual) {}
        Difference first = null;
        boolean hasAwtOutline = false;
        int compared = 0;
        int curves = 0;
        int malformed = 0;
        int tooLarge = 0;
        for (int glyphId = 0; glyphId < face.numGlyphs(); glyphId++) {
            CffGlyphOutline outline;
            try {
                outline = assertInstanceOf(CffGlyphOutline.class, face.outline(glyphId));
            } catch (FontFormatException e) {
                malformed++; // AWT does not report this. Its path can be empty or damaged.
                continue;
            }
            if (Math.abs(outline.matrix().a() - 1) > 1e-6) {
                throw new AwtFont.UnsupportedException("AWT ignores that the matrix does not match unitsPerEm");
            }
            if (CharStrings.Path.of(outline).coordinates().stream().anyMatch(c -> Math.abs(c) > MAX_COORDINATE)) {
                tooLarge++;
                continue;
            }
            String expected = describe(awt.path(glyphId));
            Shape path = AwtPath.of(outline);
            hasAwtOutline |= !expected.isEmpty();
            if (first == null && !matches(expected, path)) {
                first = new Difference(glyphId, expected, describe(path));
            }
            compared++;
            curves += (int) expected.chars().filter(c -> c == 'C').count();
        }
        counts.malformed += malformed;
        counts.tooLarge += tooLarge;
        if (compared == 0) {
            throw new AwtFont.UnsupportedException("No comparable glyphs");
        }
        if (first != null) {
            if (!hasAwtOutline) {
                throw new AwtFont.UnsupportedException("AWT has no outlines for any glyph");
            }
            assertEquals(first.expected(), first.actual(), name + ", glyph " + first.glyphId());
        }
        counts.faces++;
        counts.glyphs += compared;
        counts.curves += curves;
    }

    /** Tells whether a path of the library has the given {@linkplain #describe description} of one from AWT. */
    private static boolean matches(String expected, Shape path) {
        if (expected.equals(describe(path))) {
            return true;
        }
        String[] tokens = expected.split(" ");
        String[] low = describe(path, -ROUNDING).split(" ");
        String[] high = describe(path, ROUNDING).split(" ");
        if (tokens.length != low.length || tokens.length != high.length) {
            return false;
        }
        for (int i = 0; i < tokens.length; i++) {
            if (!tokens[i].equals(low[i]) && !tokens[i].equals(high[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * Describes the lines and curves of a path in whole font units with y pointing up. To match AWT the coordinates
     * of the library are rounded down. Segments without a length, and contours
     * without any others, are left out, because AWT does not always have them. Every contour is closed explicitly.
     */
    private static String describe(Shape path) {
        return describe(path, 0);
    }

    /** @param rounding added to all coordinates that are not whole numbers */
    private static String describe(Shape path, double rounding) {
        List<String> segments = new ArrayList<>();
        double[] c = new double[6];
        String start = null;
        String current = null;
        for (PathIterator i = path.getPathIterator(AffineTransform.getScaleInstance(1, -1)); !i.isDone(); i.next()) {
            int type = i.currentSegment(c);
            switch (type) {
                case PathIterator.SEG_MOVETO -> {
                    close(segments, start, current);
                    start = point(c, 0, rounding);
                    current = start;
                    segments.add("M" + start);
                }
                case PathIterator.SEG_LINETO -> {
                    String end = point(c, 0, rounding);
                    if (!end.equals(current)) {
                        segments.add("L" + end);
                    }
                    current = end;
                }
                case PathIterator.SEG_CUBICTO -> {
                    String end = point(c, 4, rounding);
                    String points = point(c, 0, rounding) + point(c, 2, rounding) + end;
                    if (!points.equals(current + current + current)) {
                        segments.add("C" + points);
                    }
                    current = end;
                }
                case PathIterator.SEG_CLOSE -> {} // The next contour or the end of the path follows.
                default -> fail("Quadratic curve in a CFF2 outline");
            }
        }
        close(segments, start, current);
        return String.join(" ", segments);
    }

    private static void close(List<String> segments, String start, String current) {
        if (start != null && !start.equals(current)) {
            segments.add("L" + start);
        }
        if (!segments.isEmpty() && segments.getLast().startsWith("M")) {
            segments.removeLast();
        }
    }

    private static String point(double[] coordinates, int index, double rounding) {
        return " " + integerPart(coordinates[index], rounding) + " " + integerPart(coordinates[index + 1], rounding);
    }

    private static long integerPart(double value, double rounding) {
        long nearest = Math.round(value);
        // The matrix and unitsPerEm of the library do not always cancel out completely.
        return Math.abs(value - nearest) < 1e-6 ? nearest : (long) Math.floor(value + rounding);
    }

    /** Skips the test if the JDK cannot read a simple font with this table. */
    private static void assumeSupport() {
        try {
            AwtFont.Glyphs glyphs = AwtFont.load(font(program(PROGRAM), 1000), 1).face(0, 1, 1000);
            Assumptions.assumeFalse(describe(glyphs.path(0)).isEmpty(), "AWT has no CFF2 outlines");
        } catch (AwtFont.UnsupportedException e) {
            Assumptions.abort("AWT does not support CFF2: " + e.getMessage());
        }
    }

    private static Cff2Builder program(String program) {
        return new Cff2Builder(CharStrings.encode(program));
    }

    private static FaceOutline outline(String program) throws FontFormatException {
        return new FontFile(new FontReader(font(program(program), 1000))).face(0).outline(0);
    }

    private static byte[] font(Cff2Builder table, int unitsPerEm) {
        return font(table, unitsPerEm, 0);
    }

    /** Creates a font with everything that AWT requires, including names. "A" is glyph 0. */
    private static byte[] font(Cff2Builder table, int unitsPerEm, int axes) {
        int glyphCount = table.glyphCount();
        byte[] name = "Generated".getBytes(StandardCharsets.UTF_16BE);
        List<Integer> ids = new ArrayList<>(List.of(1, 4, 6)); // family, full name, PostScript name
        Map<String, byte[]> tables = new TreeMap<>();
        if (axes > 0) {
            // Without fvar, AWT can ignore even those deltas that apply at the default position.
            ByteBuffer fvar = ByteBuffer.allocate(16 + 20 * axes)
                    .putInt(0x00010000).putShort((short) 16).putShort((short) 2)
                    .putShort((short) axes).putShort((short) 20).putShort((short) 0).putShort((short) (4 + 4 * axes));
            for (int i = 0; i < axes; i++) {
                ids.add(256 + i);
                fvar.putInt(0x41584930 + i).putInt(-65536).putInt(0).putInt(65536) // AXI0 etc., range -1 to 1
                        .putShort((short) 0).putShort((short) (256 + i));
            }
            tables.put("fvar", fvar.array());
        }
        int offset = 6 + 12 * ids.size();
        ByteBuffer names = ByteBuffer.allocate(offset + name.length)
                .putShort((short) 0).putShort((short) ids.size()).putShort((short) offset);
        for (int id : ids) {
            names.putShort((short) 3).putShort((short) 1).putShort((short) 0x409).putShort((short) id)
                    .putShort((short) name.length).putShort((short) 0);
        }
        tables.put(Cff2Table.TAG, table.build());
        tables.put("cmap", ByteBuffer.allocate(40)
                .putShort((short) 0).putShort((short) 1).putShort((short) 3).putShort((short) 10).putInt(12)
                .putShort((short) 12).putShort((short) 0).putInt(28).putInt(0).putInt(1)
                .putInt('A').putInt('A').putInt(0).array());
        tables.put("head", ByteBuffer.allocate(54)
                .putInt(0, 0x00010000).putInt(12, 0x5F0F3CF5).putShort(18, (short) unitsPerEm).array());
        tables.put("hhea", ByteBuffer.allocate(36).putInt(0, 0x00010000)
                .putShort(4, (short) 800).putShort(6, (short) -200).putShort(34, (short) glyphCount).array());
        tables.put("hmtx", new byte[4 * glyphCount]);
        tables.put("maxp", ByteBuffer.allocate(6).putInt(0x00005000).putShort((short) glyphCount).array());
        tables.put("name", names.put(name).array());
        byte[] font = RandomFont.sfnt(tables, 0);
        ByteBuffer.wrap(font).putInt(0, 0x4F54544F); // 'OTTO'
        return font;
    }
}
