package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a TrueType font with 1000 units per em and instructions. It has no character mapping, and every glyph has an
 * advance width of 600 and a left side bearing that matches its bounds. {@link #tables} can be changed before building.
 */
final class HintFontBuilder {

    /** Limits in {@code maxp}: zones, twilight points, storage, functions, definitions, stack and size. */
    static final int[] LIMITS = { 2, 16, 64, 32, 8, 256, 1000 };

    final Map<String, byte[]> tables = new LinkedHashMap<>();
    private final List<byte[]> glyphs = new ArrayList<>();
    private int[] limits = LIMITS;

    /** Adds a table such as {@code prep}. */
    HintFontBuilder table(String tag, int... bytes) {
        tables.put(tag, bytes(bytes));
        return this;
    }

    /** Replaces {@link #LIMITS}. */
    HintFontBuilder limits(int... limits) {
        this.limits = limits;
        return this;
    }

    /** Adds a glyph description as it is, which can be malformed. */
    HintFontBuilder glyph(byte[] description) {
        glyphs.add(description);
        return this;
    }

    /** Adds a rectangle that starts at the baseline. */
    HintFontBuilder box(int left, int width, int height, int... instructions) {
        ByteBuffer glyph = ByteBuffer.allocate(34 + instructions.length);
        put(glyph, 1, left, 0, left + width, height, 3, instructions.length);
        glyph.put(bytes(instructions)).put(bytes(1, 1, 1, 1));
        put(glyph, left, 0, width, 0, 0, height, 0, -height);
        return glyph(glyph.array());
    }

    /**
     * Adds a glyph with a single contour of straight lines.
     *
     * @param coordinates x and y of each point in turn, in font units
     */
    HintFontBuilder polygon(int[] coordinates, int... instructions) {
        return polygons(new int[] { coordinates.length / 2 - 1 }, coordinates, instructions);
    }

    /**
     * Adds a glyph with any number of contours of straight lines.
     *
     * @param contourEnds number of the last point of each contour
     * @param coordinates x and y of each point in turn, in font units
     */
    HintFontBuilder polygons(int[] contourEnds, int[] coordinates, int... instructions) {
        boolean[] onCurve = new boolean[coordinates.length / 2];
        Arrays.fill(onCurve, true);
        return contours(contourEnds, onCurve, coordinates, instructions);
    }

    /**
     * Adds a glyph with any number of contours, which can have curves.
     *
     * @param contourEnds number of the last point of each contour
     * @param onCurve     false for the control points
     * @param coordinates x and y of each point in turn, in font units
     */
    HintFontBuilder contours(int[] contourEnds, boolean[] onCurve, int[] coordinates, int... instructions) {
        int count = coordinates.length / 2;
        if (coordinates.length % 2 != 0 || onCurve.length != count) {
            throw new IllegalArgumentException("Each point needs two coordinates and one on-curve flag");
        }
        int[] x = new int[count];
        int[] y = new int[count];
        for (int i = 0; i < count; i++) {
            x[i] = coordinates[2 * i];
            y[i] = coordinates[2 * i + 1];
        }
        ByteBuffer glyph = ByteBuffer.allocate(12 + 2 * contourEnds.length + instructions.length + 5 * count);
        put(glyph, contourEnds.length, Arrays.stream(x).min().orElseThrow(), Arrays.stream(y).min().orElseThrow(),
                Arrays.stream(x).max().orElseThrow(), Arrays.stream(y).max().orElseThrow());
        put(glyph, contourEnds);
        put(glyph, instructions.length);
        glyph.put(bytes(instructions));
        for (int i = 0; i < count; i++) {
            glyph.put((byte) (onCurve[i] ? 1 : 0));
        }
        for (int[] axis : new int[][] { x, y }) {
            for (int i = 0; i < count; i++) {
                put(glyph, axis[i] - (i == 0 ? 0 : axis[i - 1]));
            }
        }
        return glyph(glyph.array());
    }

    /** Adds a glyph without contours, but with instructions. */
    HintFontBuilder withoutContours(int... instructions) {
        ByteBuffer glyph = ByteBuffer.allocate(12 + instructions.length);
        put(glyph, 0, 0, 0, 0, 0, instructions.length);
        return glyph(glyph.put(bytes(instructions)).array());
    }

    /**
     * Adds a glyph from two unchanged components.
     *
     * @param instructions null to not declare any
     */
    HintFontBuilder composite(int first, int second, int... instructions) {
        ByteBuffer glyph = ByteBuffer.allocate(22 + (instructions == null ? 0 : 2 + instructions.length));
        put(glyph, -1, 0, 0, 0, 0); // header
        put(glyph, 0x0022, first, 0); // offsets as bytes, and more components
        put(glyph, instructions == null ? 0x0002 : 0x0102, second, 0);
        if (instructions != null) {
            put(glyph, instructions.length);
            glyph.put(bytes(instructions));
        }
        return glyph(glyph.array());
    }

    /**
     * Adds a glyph from any components.
     *
     * @param xMin         declared left side, which the origin depends on. The left side bearing is the same.
     * @param yMax         declared top, which the vertical phantom points depend on
     * @param components   for each one its flags, glyph ID, two arguments and up to four 2.14 numbers for the matrix.
     *                     The flags for more components and arguments of 16 bits are added.
     * @param instructions null to not write any. The flags of the components have to declare them.
     */
    HintFontBuilder composite(int xMin, int yMax, int[][] components, int... instructions) {
        int size = 10 + (instructions == null ? 0 : 2 + instructions.length);
        for (int[] component : components) {
            size += 2 * component.length;
        }
        ByteBuffer glyph = ByteBuffer.allocate(size);
        put(glyph, -1, xMin, 0, 0, yMax);
        for (int i = 0; i < components.length; i++) {
            put(glyph, components[i][0] | 0x0001 | (i < components.length - 1 ? 0x0020 : 0));
            put(glyph, Arrays.copyOfRange(components[i], 1, components[i].length));
        }
        if (instructions != null) {
            put(glyph, instructions.length);
            glyph.put(bytes(instructions));
        }
        return glyph(glyph.array());
    }

    byte[] build() {
        return build(0);
    }

    /** Builds a collection whose faces are all the same and share every table. */
    byte[] buildCollection(int faceCount) {
        byte[] header = new byte[12 + 4 * faceCount];
        ByteBuffer buffer = ByteBuffer.wrap(header).put("ttcf".getBytes(StandardCharsets.US_ASCII));
        buffer.putInt(0x00010000).putInt(faceCount);
        for (int i = 0; i < faceCount; i++) {
            buffer.putInt(header.length);
        }
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(header);
        file.writeBytes(build(header.length));
        return file.toByteArray();
    }

    private byte[] build(int start) {
        addRequiredTables();
        int offset = 12 + 16 * tables.size();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        ByteBuffer directory = ByteBuffer.allocate(offset);
        directory.putInt(0x00010000);
        put(directory, tables.size(), 0, 0, 0);
        List<String> tags = new ArrayList<>(tables.keySet()); // The directory has to be sorted.
        Collections.sort(tags);
        for (String tag : tags) {
            byte[] table = tables.get(tag);
            directory.put(tag.getBytes(StandardCharsets.US_ASCII)).putInt(0);
            directory.putInt(start + offset + data.size()).putInt(table.length);
            data.writeBytes(table);
            data.writeBytes(new byte[-table.length & 3]);
        }
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(directory.array());
        file.writeBytes(data.toByteArray());
        return file.toByteArray();
    }

    /** Adds the tables that depend on the glyphs, except for those that were set explicitly. */
    private void addRequiredTables() {
        int count = glyphs.size();
        ByteBuffer loca = ByteBuffer.allocate(4 * count + 4);
        ByteBuffer hmtx = ByteBuffer.allocate(4 * count);
        ByteArrayOutputStream glyf = new ByteArrayOutputStream();
        for (byte[] glyph : glyphs) {
            loca.putInt(glyf.size());
            glyf.writeBytes(glyph);
            glyf.writeBytes(new byte[glyph.length & 1]);
            put(hmtx, 600, glyph.length < 4 ? 0 : ByteBuffer.wrap(glyph).getShort(2));
        }
        loca.putInt(glyf.size());
        ByteBuffer maxp = ByteBuffer.allocate(32).putInt(0x00010000);
        put(maxp, count, 64, 8, 64, 8);
        put(maxp, limits);
        put(maxp, 8, 4);
        ByteBuffer head = ByteBuffer.allocate(54).putShort(0, (short) 1).putInt(12, 0x5F0F3CF5);
        head.putShort(18, (short) 1000).putShort(40, (short) 1000).putShort(42, (short) 1000);
        head.putShort(50, (short) 1); // 32-bit locations
        ByteBuffer hhea = ByteBuffer.allocate(36).putShort(0, (short) 1).putShort(4, (short) 800);
        hhea.putShort(6, (short) -200).putShort(10, (short) 600).putShort(34, (short) count);
        tables.putIfAbsent("glyf", glyf.toByteArray());
        tables.putIfAbsent("loca", loca.array());
        tables.putIfAbsent("maxp", maxp.array());
        tables.putIfAbsent("head", head.array());
        tables.putIfAbsent("hhea", hhea.array());
        tables.putIfAbsent("hmtx", hmtx.array());
    }

    /** Returns the bytes of an {@code OS/2} table with nothing but typographic metrics. */
    static int[] os2(int version, int ascender, int descender) {
        int[] table = new int[version == 0 ? 78 : 100];
        table[1] = version;
        table[68] = ascender >> 8;
        table[69] = ascender;
        table[70] = descender >> 8;
        table[71] = descender;
        return table;
    }

    static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }

    private static void put(ByteBuffer buffer, int... values) {
        for (int value : values) {
            buffer.putShort((short) value);
        }
    }
}
