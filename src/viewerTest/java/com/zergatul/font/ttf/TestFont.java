package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GvarBuilder.Tuple;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a minimal font with 1000 units per em. Glyph 0 is a square, glyph 1 is empty, glyph 2 is a square that extends
 * below the baseline, and glyph 3 is malformed.
 */
final class TestFont {

    static final int NUM_GLYPHS = 4;

    final Map<String, ByteBuffer> tables = new LinkedHashMap<>();

    /** Axis for {@link #axes}. The name can be null. */
    record Axis(String tag, double min, double defaultValue, double max, boolean hidden, String name) {}

    /** Named instance for {@link #axes}. The name can be null. */
    record Instance(String name, double... values) {}

    /** Axes of {@link #variable()}. */
    static final List<Axis> AXES = List.of(
            new Axis("wght", 100, 400, 900, false, "Weight"), new Axis("wdth", 50, 100, 100, false, "Width"));

    private record Feature(String tag, ByteBuffer lookup) {}

    private final List<Feature> substitutions = new ArrayList<>();
    private final List<Feature> positions = new ArrayList<>();

    TestFont() {
        ByteBuffer square = square(0, 0, 500);
        ByteBuffer descending = square(100, -200, 500);
        int first = square.capacity();
        int second = first + descending.capacity();
        ByteBuffer glyf = ByteBuffer.allocate(second + 4);
        glyf.put(square).put(descending).putInt(0x00010000); // The last glyph ends within its header.
        tables.put("glyf", glyf.flip());
        tables.put("loca", shorts(0, first / 2, first / 2, second / 2, second / 2 + 2));
        tables.put("maxp", ByteBuffer.allocate(32).putInt(0, 0x00010000).putShort(4, (short) NUM_GLYPHS));
        tables.put("head", ByteBuffer.allocate(54)
                .putShort(0, (short) 1).putInt(12, 0x5F0F3CF5).putShort(18, (short) 1000));
        tables.put("hhea", ByteBuffer.allocate(36).putShort(0, (short) 1).putShort(34, (short) 1));
        tables.put("hmtx", shorts(600, 0, 0, 0, 0));
    }

    /** Adds a character mapping. Every group is the first code point, the last one and the first glyph ID. */
    TestFont map(int... groups) {
        int length = 16 + groups.length * 4;
        ByteBuffer cmap = ByteBuffer.allocate(12 + length);
        cmap.putShort((short) 0).putShort((short) 1).putShort((short) 3).putShort((short) 10).putInt(12);
        cmap.putShort((short) 12).putShort((short) 0).putInt(length).putInt(0).putInt(groups.length / 3);
        for (int value : groups) {
            cmap.putInt(value);
        }
        tables.put("cmap", cmap.flip());
        return this;
    }

    /**
     * Adds a character with a single variation selector to the character mapping, which has to exist already.
     *
     * @param glyphIds glyph for each selector from U+FE00 on, where 0 stands for the usual one of the character, and -1
     *                 for a sequence that is not supported
     */
    TestFont variations(int codePoint, int... glyphIds) {
        ByteBuffer characters = tables.get("cmap").duplicate();
        int start = characters.limit() + 8;
        int listsOffset = 10 + 11 * glyphIds.length;
        ByteBuffer cmap = ByteBuffer.allocate(start + listsOffset + 9 * glyphIds.length);
        cmap.putShort((short) 0).putShort((short) 2);
        cmap.putShort((short) 0).putShort((short) 5).putInt(start);
        cmap.putShort((short) 3).putShort((short) 10).putInt(20);
        cmap.put(characters.position(12));
        cmap.putShort((short) 14).putInt(cmap.capacity() - start).putInt(glyphIds.length);
        for (int i = 0; i < glyphIds.length; i++) {
            int list = listsOffset + 9 * i;
            cmap.put((byte) 0).putShort((short) (0xFE00 + i));
            cmap.putInt(glyphIds[i] == 0 ? list : 0).putInt(glyphIds[i] > 0 ? list : 0);
            cmap.putInt(start + list, 1).putInt(start + list + 4, codePoint << 8);
            if (glyphIds[i] > 0) {
                cmap.putShort(start + list + 7, (short) glyphIds[i]);
            }
        }
        tables.put("cmap", cmap.position(0));
        return this;
    }

    /** Adds a legacy kern table. Every pair is the left glyph ID, the right one and the adjustment. */
    TestFont kern(int... pairs) {
        int length = 14 + pairs.length * 2;
        ByteBuffer kern = ByteBuffer.allocate(4 + length);
        kern.putShort((short) 0).putShort((short) 1); // version, subtables
        kern.putShort((short) 0).putShort((short) length).putShort((short) 1).putShort((short) (pairs.length / 3));
        kern.position(18);
        for (int value : pairs) {
            kern.putShort((short) value);
        }
        tables.put("kern", kern.flip());
        return this;
    }

    /** Adds GPOS kerning for Latin text with a single pair, which adjusts only the left glyph. */
    TestFont gpos(int left, int right, int xPlacement, int yPlacement, int xAdvance) {
        tables.put("GPOS", shorts(
                1, 0, 10, 30, 44, // version, offsets of the scripts, features and lookups
                1, 0x6C61, 0x746E, 8, 4, 0, 0, 0xFFFF, 1, 0, // latn with the first feature by default
                1, 0x6B65, 0x726E, 8, 0, 1, 0, // kern with the first lookup
                1, 4, 2, 0, 1, 8, // one subtable for pairs
                1, 12, 7, 0, 1, 18, // format 1
                1, 1, left, 1, right, xPlacement, yPlacement, xAdvance));
        return this;
    }

    /**
     * Adds GPOS kerning for Latin text with two lookups for the same pair. The first one lists it, and has the given
     * values for both glyphs. The second one is an extension with classes, 0 for the left glyph and 1 for the right
     * one. It only changes the left advance.
     */
    TestFont twoLookups(int left, int right, ValueRecord leftValue, ValueRecord rightValue, int secondAdvance) {
        tables.put("GPOS", shorts(
                1, 0, 10, 30, 48, // version, offsets of the scripts, features and lookups
                1, 0x6C61, 0x746E, 8, 4, 0, 0, 0xFFFF, 1, 0, // latn with the first feature by default
                1, 0x6B65, 0x726E, 8, 0, 2, 0, 1, 0, // kern with both lookups, and padding
                2, 6, 48,
                2, 0, 1, 8, // pairs
                1, 12, 7, 7, 1, 18, // format 1
                1, 1, left, 1, right, leftValue.xPlacement(), leftValue.yPlacement(), leftValue.xAdvance(),
                rightValue.xPlacement(), rightValue.yPlacement(), rightValue.xAdvance(),
                9, 0, 1, 8, 1, 2, 0, 8, // extension
                2, 20, 4, 0, 26, 32, 1, 2, 0, secondAdvance, // format 2
                1, 1, left, 1, 0, 0, 1, right, 1, 1));
        return this;
    }

    /** Adds a standard ligature for Latin text. */
    TestFont ligature(int ligature, int... components) {
        return ligature(0, ligature, components);
    }

    /** Adds a standard ligature for Latin text, which skips the marks between its components. */
    TestFont ligatureAcrossMarks(int ligature, int... components) {
        return ligature(8, ligature, components);
    }

    private TestFont ligature(int flags, int ligature, int... components) {
        int[] table = {
                4, flags, 1, 8, // one subtable for ligatures
                1, 8, 1, 14, // format 1 with one set
                1, 1, components[0], 1, 4, ligature, components.length };
        int[] values = Arrays.copyOf(table, table.length + components.length - 1);
        System.arraycopy(components, 1, values, table.length, components.length - 1);
        return feature("liga", shorts(values));
    }

    /**
     * Adds a feature for Latin text that replaces one glyph by one or several others. It can be used several times
     * with different tags and together with ligatures. The lookups are in the order of the calls.
     */
    TestFont replace(String tag, int glyph, int... replacement) {
        if (replacement.length == 1) {
            return feature(tag, shorts(1, 0, 1, 8, 2, 8, 1, replacement[0], 1, 1, glyph));
        }
        int[] table = Arrays.copyOf(
                new int[] { 2, 0, 1, 8, 1, 8, 1, 14, 1, 1, glyph, replacement.length }, 12 + replacement.length);
        System.arraycopy(replacement, 0, table, 12, replacement.length);
        return feature(tag, shorts(table));
    }

    /**
     * Adds a feature for Latin text that adjusts single glyphs. Like {@link #positionPair}, it can be used several
     * times, but not together with the other methods for GPOS.
     */
    TestFont position(String tag, int glyph, int xPlacement, int yPlacement, int xAdvance) {
        return feature("GPOS", positions, tag, shorts(
                1, 0, 1, 8, // one subtable for single glyphs
                1, 12, 7, xPlacement, yPlacement, xAdvance, 1, 1, glyph));
    }

    /** Adds a feature for Latin text that adjusts the left glyph of a pair. */
    TestFont positionPair(String tag, int left, int right, int xPlacement, int yPlacement, int xAdvance) {
        return feature("GPOS", positions, tag, shorts(
                2, 0, 1, 8, // one subtable for pairs
                1, 12, 7, 0, 1, 18, 1, 1, left, 1, right, xPlacement, yPlacement, xAdvance));
    }

    /**
     * Attaches a mark to a base glyph in Latin text, and classifies it as a mark. All of the coordinates are those of
     * the anchors. It can only be used once.
     */
    TestFont mark(int mark, int markX, int markY, int base, int baseX, int baseY) {
        tables.put("GDEF", shorts(1, 0, 12, 0, 0, 0, 1, mark, 1, 3)); // version, offset of the classes, one of them
        return attach("mark", 4, mark, markX, markY, base, baseX, baseY);
    }

    /** Attaches a mark to another mark, or to the same one, in Latin text. This does not classify any glyphs. */
    TestFont stackedMark(int mark, int markX, int markY, int earlier, int earlierX, int earlierY) {
        return attach("mkmk", 6, mark, markX, markY, earlier, earlierX, earlierY);
    }

    /**
     * Attaches a mark to the components of a ligature in Latin text, and classifies it as a mark.
     *
     * @param anchors X and Y coordinates of the anchor for each component
     */
    TestFont ligatureMark(int mark, int markX, int markY, int ligature, int... anchors) {
        tables.put("GDEF", shorts(1, 0, 12, 0, 0, 0, 1, mark, 1, 3));
        int count = anchors.length / 2;
        int[] table = Arrays.copyOf(new int[] {
                5, 0, 1, 8, // one subtable for marks and ligatures
                1, 12, 18, 1, 24, 36, // format 1 with one class
                1, 1, mark, 1, 1, ligature, // coverage tables
                1, 0, 6, 1, markX, markY, // one mark with its class and anchor
                1, 4, count }, 25 + 4 * count); // one ligature with an offset for each component, and their anchors
        for (int i = 0; i < count; i++) {
            table[25 + i] = 2 + 2 * count + 6 * i;
            table[25 + count + 3 * i] = 1;
            table[26 + count + 3 * i] = anchors[2 * i];
            table[27 + count + 3 * i] = anchors[2 * i + 1];
        }
        return feature("GPOS", positions, "mark", shorts(table));
    }

    /**
     * Adds a value in {@code GPOS} for Latin text that varies with the first of the {@link #AXES}. It is either a
     * kerning of -50, which is 30 greater at the greatest weight, or the anchor of the left glyph for the right one,
     * which is then a mark. The mark is 70 units to the right of the left glyph, and 40 more at the greatest weight.
     */
    TestFont varyingPosition(boolean isMark, int left, int right) {
        byte[] store = VariationBuilder.store(2, new double[][] { { 0, 1, 1, 0, 0, 0 } },
                VariationBuilder.list(1, new int[] { 0 }, new int[] { 30 }, new int[] { 40 }));
        byte[] gdef = isMark ? shortArray(1, 2, 14, 0, 0, 0, 0, 1, right, 1, 3) : shortArray(1, 2, 0, 0, 0, 0, 0);
        tables.put("GDEF", ByteBuffer.wrap(VariationBuilder.withStore(gdef, store)));
        return isMark
                ? feature("GPOS", positions, "mark", shorts(
                        4, 0, 1, 8, // as in the method below
                        1, 12, 18, 1, 24, 36,
                        1, 1, right, 1, 1, left,
                        1, 0, 6, 1, 20, 0,
                        1, 4, 3, 90, 0, 10, 0, 0, 1, 0x8000)) // anchor with the second delta set for x
                : feature("GPOS", positions, "kern", shorts(
                        2, 0, 1, 8, // one subtable for pairs
                        1, 12, 0x44, 0, 1, 18, // format 1, with an advance and its variation
                        1, 1, left, 1, right, -50, 8, 0, 0, 0x8000));
    }

    private TestFont attach(String tag, int type, int mark, int markX, int markY, int base, int baseX, int baseY) {
        return feature("GPOS", positions, tag, shorts(
                type, 0, 1, 8, // one subtable for marks and the glyphs that they are attached to
                1, 12, 18, 1, 24, 36, // format 1 with one class
                1, 1, mark, 1, 1, base, // coverage tables
                1, 0, 6, 1, markX, markY, // one mark with its class and anchor
                1, 4, 1, baseX, baseY)); // one base glyph with its anchor
    }

    private TestFont feature(String tag, ByteBuffer data) {
        return feature("GSUB", substitutions, tag, data);
    }

    private TestFont feature(String tableTag, List<Feature> features, String tag, ByteBuffer data) {
        features.add(new Feature(tag, data));
        int count = features.size();
        List<ByteBuffer> tables = features.stream().map(feature -> feature.lookup().duplicate()).toList();
        int featuresOffset = 28 + 2 * count;
        int lookups = featuresOffset + 2 + 12 * count;
        ByteBuffer table = ByteBuffer.allocate(
                lookups + 2 + 2 * count + tables.stream().mapToInt(ByteBuffer::limit).sum());
        table.put(shorts(1, 0, 10, featuresOffset, lookups)); // version, offsets of the scripts, features and lookups
        table.put(shorts(1, 0x6C61, 0x746E, 8, 4, 0, 0, 0xFFFF, count)); // latn with all features by default
        for (int i = 0; i < count; i++) {
            table.putShort((short) i);
        }
        table.putShort((short) count);
        for (int i = 0; i < count; i++) {
            table.put(features.get(i).tag.getBytes(StandardCharsets.US_ASCII));
            table.putShort((short) (2 + 6 * count + 6 * i));
        }
        for (int i = 0; i < count; i++) {
            table.put(shorts(0, 1, i)); // one lookup for each
        }
        table.putShort((short) count);
        int offset = 2 + 2 * count;
        for (ByteBuffer lookup : tables) {
            table.putShort((short) offset);
            offset += lookup.limit();
        }
        tables.forEach(table::put);
        this.tables.put(tableTag, table.flip());
        return this;
    }

    /** Adds a GSUB table that replaces a glyph before another one in Latin text, with a chained context. */
    TestFont replaceBefore(int glyph, int following, int replacement) {
        tables.put("GSUB", shorts(
                1, 0, 10, 30, 44, // version, offsets of the scripts, features and lookups
                1, 0x6C61, 0x746E, 8, 4, 0, 0, 0xFFFF, 1, 0, // latn with the first feature by default
                1, 0x6C69, 0x6761, 8, 0, 1, 0, // liga with the first lookup
                2, 6, 46, // the second lookup is only used by the first one
                6, 0, 1, 8, // one subtable for chained contexts
                3, 0, 1, 20, 1, 26, 1, 0, 1, // format 3 with one glyph of input, one after it and one action
                0, 1, 1, glyph, 1, 1, following, // padding and coverage tables
                1, 0, 1, 8, 2, 8, 1, replacement, 1, 1, glyph));
        return this;
    }

    /**
     * Adds color layers and palettes with two entries each. The records for compatibility are in a table of version 1.
     *
     * @param baseGlyphs glyph ID, index of the first layer and number of layers for each
     * @param layers     glyph ID and palette entry for each
     * @param colors     ARGB colors of all palettes
     */
    TestFont colors(int[][] baseGlyphs, int[][] layers, int... colors) {
        int layersOffset = 34 + 6 * baseGlyphs.length;
        ByteBuffer colr = ByteBuffer.allocate(layersOffset + 4 * layers.length);
        colr.putShort((short) 1).putShort((short) baseGlyphs.length).putInt(34).putInt(layersOffset);
        colr.putShort((short) layers.length).position(34);
        for (int[][] records : new int[][][] { baseGlyphs, layers }) {
            for (int[] record : records) {
                for (int value : record) {
                    colr.putShort((short) value);
                }
            }
        }
        int paletteCount = colors.length / 2;
        ByteBuffer cpal = ByteBuffer.allocate(12 + 2 * paletteCount + 4 * colors.length);
        cpal.putShort((short) 0).putShort((short) 2).putShort((short) paletteCount).putShort((short) colors.length);
        cpal.putInt(12 + 2 * paletteCount);
        for (int i = 0; i < paletteCount; i++) {
            cpal.putShort((short) (2 * i));
        }
        for (int color : colors) {
            cpal.putInt(Integer.reverseBytes(color));
        }
        tables.put("COLR", colr.flip());
        tables.put("CPAL", cpal.flip());
        return this;
    }

    /**
     * Replaces the outlines by CFF ones of the same shape, except that glyph 3 is a curve. All other tables stay the
     * same.
     *
     * @param tag {@code "CFF "} or {@code "CFF2"}
     */
    TestFont cff(String tag) {
        return charStrings(tag, "0 0 rmoveto 500 vlineto 500 hlineto -500 vlineto", "",
                "100 -200 rmoveto 500 vlineto 500 hlineto -500 vlineto",
                "0 0 rmoveto 0 600 600 0 0 -600 rrcurveto");
    }

    /**
     * Replaces the outlines by the given charstrings, see {@link CharStrings#encode}.
     *
     * @param tag {@code "CFF "} or {@code "CFF2"}. Only the first one needs an operator at the end, which is added.
     */
    TestFont charStrings(String tag, String... charStrings) {
        boolean isVersion2 = tag.equals("CFF2");
        byte[][] encoded = Arrays.stream(charStrings)
                .map(program -> CharStrings.encode(isVersion2 ? program : program + " endchar")).toArray(byte[][]::new);
        return isVersion2 ? cff2(new Cff2Builder(encoded)) : cff(new CffBuilder(encoded));
    }

    /**
     * Creates a variable CFF2 font with the {@link #AXES} and four glyphs, which are empty, a box for "a", a curve for
     * "b", and a glyph for "c" that is only valid up to the default weight. The box is 200 units high and 100 wide. The
     * width is 200 at the greatest weight, 60 at the least one, and 50 less in the narrowest design. The curve ends at
     * 300 units, and at 500 with the greatest weight.
     */
    static TestFont variable(Instance... instances) {
        Cff2Builder table = new Cff2Builder(CharStrings.encode(""),
                CharStrings.encode("0 0 rmoveto 100 100 -40 -50 1 blend hlineto 200 vlineto -100 -100 40 50 1 blend"
                        + " hlineto"),
                CharStrings.encode("0 0 rmoveto 0 600 300 200 0 0 1 blend 0 0 0 rrcurveto"),
                CharStrings.encode("32000 1000 0 0 1 blend hmoveto"));
        double[][] regions = { { 0, 1, 1, 0, 0, 0 }, { -1, -1, 0, 0, 0, 0 }, { 0, 0, 0, -1, -1, 0 } };
        return new TestFont().map('a', 'c', 1)
                .cff2(table.store(Cff2Builder.store(2, regions, new int[] { 0, 1, 2 }))).axes(AXES, instances);
    }

    /**
     * Creates a variable TrueType font with the {@link #AXES} and six glyphs. The deltas are in {@code gvar} only, and
     * all advances are 600 by default. At the greatest weight:
     *
     * <pre>
     * 1  a  a box from 0 to 100, 200 units high, whose origin moves: it is from -20 to 180, with an advance of 750
     * 2  b  a contour with two control points and an implied one between them, from 0 to 300: it ends at 500
     * 3  c  a square with malformed variations, but only above the default weight
     * 4  d  1 as a component from 50 to 150: it is from 80 to 280, with an advance of 640
     * 5  e  an empty glyph
     * </pre>
     *
     * The box is 60 wide at the least weight. In the narrowest design it is 50 less, with an advance of 499.
     */
    static TestFont variableTrueType(Instance... instances) {
        TestFont font = new TestFont().map('a', 'e', 1);
        byte[] component = shortArray(-1, 50, 0, 150, 200, 3, 1, 50, 0); // offsets as words
        font.glyphs(new byte[0], contour(0, 0, 1, 0, 200, 1, 100, 200, 1, 100, 0, 1),
                contour(0, 0, 1, 0, 600, 0, 300, 600, 0, 300, 0, 1),
                contour(0, 0, 1, 0, 100, 1, 100, 100, 1, 100, 0, 1), component, new byte[0]);
        double[] bold = { 1, 0 };
        Tuple malformed = new Tuple(GvarBuilder.EMBEDDED_PEAK | GvarBuilder.PRIVATE_POINTS, bold, new byte[] { 0, 7 });
        font.tables.put(GvarTable.TAG, ByteBuffer.wrap(GvarBuilder.table(AXES.size(), true, new double[0][],
                new byte[0],
                GvarBuilder.glyph(null, horizontal(bold, 0, 0, 100, 100, 20, 170),
                        horizontal(new double[] { -1, 0 }, 0, 0, -40, -40, 0, 0),
                        horizontal(new double[] { 0, -1 }, 0, 0, -50, -50, 0, -101)),
                GvarBuilder.glyph(null, horizontal(bold, 0, 0, 200, 200, 0, 0)),
                GvarBuilder.glyph(null, malformed),
                GvarBuilder.glyph(null, horizontal(bold, 30, 0, 40)), new byte[0])));
        return font.axes(AXES, instances);
    }

    /** Variation of all points or components in horizontal direction, followed by the origin and the advance. */
    private static Tuple horizontal(double[] peak, int... deltas) {
        ByteBuffer data = ByteBuffer.allocate(4 + 2 * deltas.length);
        data.put((byte) 0).put((byte) (0x40 | deltas.length - 1)).put(shorts(deltas)); // 16 bits each
        data.put((byte) 0x81).put((byte) (0x80 | deltas.length + 1)); // zeros for the vertical phantom points and y
        return new Tuple(GvarBuilder.EMBEDDED_PEAK | GvarBuilder.PRIVATE_POINTS, peak, data.array());
    }

    /** Replaces the TrueType glyphs. All of them have an advance width of 600, and a bearing that fits. */
    private void glyphs(byte[]... glyphs) {
        ByteArrayOutputStream glyf = new ByteArrayOutputStream();
        int[] loca = new int[glyphs.length + 1];
        int[] hmtx = new int[glyphs.length + 1];
        hmtx[0] = 600;
        for (int i = 0; i < glyphs.length; i++) {
            glyf.writeBytes(glyphs[i]);
            loca[i + 1] = glyf.size() / 2;
            hmtx[i + 1] = glyphs[i].length == 0 ? 0 : ByteBuffer.wrap(glyphs[i]).getShort(2);
        }
        tables.put("glyf", ByteBuffer.wrap(glyf.toByteArray()));
        tables.put("loca", shorts(loca));
        tables.put("hmtx", shorts(hmtx));
        tables.get("maxp").putShort(4, (short) glyphs.length);
    }

    /** Writes a glyph with one contour. Each point has its coordinates, and 1 if it is on the curve or else 0. */
    private static byte[] contour(int... points) {
        int count = points.length / 3;
        int[] bounds = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
        ByteBuffer glyph = ByteBuffer.allocate(14 + 5 * count);
        glyph.putShort(0, (short) 1).putShort(10, (short) (count - 1)).position(14);
        for (int i = 0; i < count; i++) {
            glyph.put((byte) points[3 * i + 2]);
        }
        for (int axis = 0; axis < 2; axis++) {
            int previous = 0;
            for (int i = 0; i < count; i++) {
                int value = points[3 * i + axis];
                glyph.putShort((short) (value - previous));
                previous = value;
                bounds[axis] = Math.min(bounds[axis], value);
                bounds[axis + 2] = Math.max(bounds[axis + 2], value);
            }
        }
        return glyph.put(2, shortArray(bounds)).array();
    }

    /**
     * Adds adjustments of the metrics to {@link #variable()}. The greatest weight adds 150 to the advance width, and
     * the narrowest design subtracts 101. The left side bearings do not vary unless the font has data for them, which
     * adds 20 at the greatest weight.
     */
    TestFont hvar(boolean hasBearings) {
        double[][] regions = { { 0, 1, 1, 0, 0, 0 }, { 0, 0, 0, -1, -1, 0 } };
        byte[] store = VariationBuilder.store(2, regions,
                VariationBuilder.list(2, new int[] { 0, 1 }, new int[] { 150, -101 }, new int[] { 20, 0 }));
        byte[] advances = VariationBuilder.map(0, 1, 1, new int[] { 0, 0 });
        tables.put(HvarTable.TAG, ByteBuffer.wrap(hasBearings
                ? VariationBuilder.hvar(store, advances, VariationBuilder.map(0, 1, 1, new int[] { 0, 1 }))
                : VariationBuilder.hvar(store, advances)));
        return this;
    }

    /** Adds axes, named instances and a table with their names. Values of instances are not checked. */
    TestFont axes(List<Axis> axes, Instance... instances) {
        List<String> names = new ArrayList<>();
        int instanceSize = 4 + 4 * axes.size();
        ByteBuffer fvar = ByteBuffer.allocate(16 + 20 * axes.size() + instanceSize * instances.length);
        fvar.put(shorts(1, 0, 16, 2, axes.size(), 20, instances.length, instanceSize));
        for (Axis axis : axes) {
            fvar.put(axis.tag.getBytes(StandardCharsets.US_ASCII));
            putFixed(fvar, axis.min, axis.defaultValue, axis.max);
            fvar.putShort((short) (axis.hidden ? 1 : 0)).putShort(nameId(names, axis.name));
        }
        for (Instance instance : instances) {
            fvar.putShort(nameId(names, instance.name)).putShort((short) 0);
            putFixed(fvar, instance.values);
        }
        tables.put("fvar", fvar.flip());

        int storage = 6 + 12 * names.size();
        ByteBuffer name = ByteBuffer.allocate(storage + 2 * names.stream().mapToInt(String::length).sum());
        name.put(shorts(0, names.size(), storage));
        int offset = 0;
        for (int i = 0; i < names.size(); i++) {
            byte[] text = names.get(i).getBytes(StandardCharsets.UTF_16BE);
            name.put(shorts(3, 1, 0x409, 256 + i, text.length, offset)).put(storage + offset, text);
            offset += text.length;
        }
        tables.put("name", name.position(0));
        return this;
    }

    /** Returns the ID of another name, or one that does not exist. */
    private static short nameId(List<String> names, String name) {
        if (name == null) {
            return 999;
        }
        names.add(name);
        return (short) (255 + names.size());
    }

    private static void putFixed(ByteBuffer buffer, double... values) {
        for (double value : values) {
            buffer.putInt((int) Math.round(value * 65536));
        }
    }

    /** Replaces the outlines by a complete table. */
    TestFont cff(CffBuilder table) {
        return withoutTrueType("CFF ", table.glyphCount(), table.build());
    }

    /** Replaces the outlines by a complete table. */
    TestFont cff2(Cff2Builder table) {
        return withoutTrueType(Cff2Table.TAG, table.glyphCount(), table.build());
    }

    private TestFont withoutTrueType(String tag, int numGlyphs, byte[] table) {
        tables.remove("glyf");
        tables.remove("loca");
        tables.put("maxp", ByteBuffer.allocate(6).putInt(0, 0x00005000).putShort(4, (short) numGlyphs));
        tables.put(tag, ByteBuffer.wrap(table));
        return this;
    }

    ViewerFont open() throws FontFormatException {
        return new ViewerFile(Path.of("test.ttf"), bytes()).openFace(0);
    }

    byte[] bytes() {
        int size = 12 + tables.size() * 16 + tables.values().stream().mapToInt(ByteBuffer::capacity).sum();
        ByteBuffer file = ByteBuffer.allocate(size);
        file.putInt(tables.containsKey("glyf") ? 0x00010000 : 0x4F54544F);
        file.putShort((short) tables.size()).position(12);
        int offset = 12 + tables.size() * 16;
        for (var entry : tables.entrySet()) {
            byte[] data = entry.getValue().array();
            file.put(entry.getKey().getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(offset).putInt(data.length);
            file.put(offset, data);
            offset += data.length;
        }
        return file.array();
    }

    private static ByteBuffer square(int x, int y, int size) {
        ByteBuffer glyph = ByteBuffer.allocate(34);
        glyph.putShort((short) 1); // contours
        glyph.putShort((short) x).putShort((short) y).putShort((short) (x + size)).putShort((short) (y + size));
        glyph.putShort((short) 3).putShort((short) 0); // last point, instructions
        glyph.put(new byte[] { 1, 1, 1, 1 });
        for (int delta : new int[] { x, 0, size, 0, y, size, 0, -size }) {
            glyph.putShort((short) delta);
        }
        return glyph.flip();
    }

    private static byte[] shortArray(int... values) {
        return shorts(values).array();
    }

    private static ByteBuffer shorts(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 2);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.flip();
    }
}
