package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FontFace.OutlineFormat;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static org.junit.jupiter.api.Assertions.*;

class FontFaceTest {

    private static final int NUM_GLYPHS = 5;

    @Test
    void readsEverythingFromAStandaloneFont() throws FontFormatException {
        FontFace face = face(trueType());
        assertEquals(2048, face.unitsPerEm());
        assertEquals(NUM_GLYPHS, face.numGlyphs());
        assertEquals(OutlineFormat.TRUETYPE, face.outlineFormat());
        assertEquals(Optional.of("Test"), face.fullName());
        assertEquals(new LineMetrics(LineMetrics.Source.HHEA, 1900, -500, 0), face.lineMetrics());
    }

    @Test
    void mapsCharacters() throws FontFormatException {
        FontFace face = face(trueType());
        assertTrue(face.hasCharacterMap());
        assertEquals(1, face.glyphId('A'));
        assertEquals(2, face.glyphId('B'));
        for (int missing : new int[] { 'C', -1, 0xD800, 0x110000 }) {
            assertEquals(0, face.glyphId(missing));
        }
    }

    @Test
    void readsGlyphs() throws FontFormatException {
        FontFace face = face(trueType());
        assertInstanceOf(Glyph.Empty.class, face.glyph(0));
        assertInstanceOf(SimpleGlyph.class, face.glyph(1));
        assertInstanceOf(CompositeGlyph.class, face.glyph(2));
        assertEquals(0, face.outline(0).contourCount());
        GlyphOutline composite = assertInstanceOf(GlyphOutline.class, face.outline(2));
        assertEquals(11, composite.x(0));
        assertEquals(22, composite.y(0));
    }

    @Test
    void componentsCanProvideMetrics() throws FontFormatException {
        FontFace face = face(trueType());
        assertEquals(Optional.of(new GlyphMetrics(500, 0)), face.metrics(0));
        assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(1));
        assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(2)); // no USE_MY_METRICS
        assertEquals(Optional.of(new GlyphMetrics(600, -10)), face.metrics(3));
        assertEquals(face.metrics(3), face.metrics(face.outline(3)));
    }

    @Test
    void malformedGlyphDoesNotAffectOthers() throws FontFormatException {
        FontFace face = face(trueType());
        assertThrows(FontFormatException.class, () -> face.glyph(4));
        assertThrows(FontFormatException.class, () -> face.outline(4));
        assertThrows(FontFormatException.class, () -> face.metrics(4));
        assertEquals(1, face.outline(1).pointCount());
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, NUM_GLYPHS })
    void rejectsUnknownGlyph(int glyphId) throws FontFormatException {
        Map<String, byte[]> withoutMetrics = trueType();
        withoutMetrics.remove("hmtx");
        for (FontFace face : new FontFace[] { face(trueType()), face(cff("CFF ")), face(withoutMetrics) }) {
            assertThrows(IndexOutOfBoundsException.class, () -> face.glyph(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> face.outline(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> face.metrics(glyphId));
        }
    }

    @Test
    void optionalTablesCanBeMissingOrMalformed() throws FontFormatException {
        for (boolean missing : new boolean[] { true, false }) {
            Map<String, byte[]> tables = trueType();
            for (String tag : new String[] {
                    "avar", "cmap", "fvar", "GDEF", "GPOS", "GSUB", "hhea", "hmtx", "kern", "name", "OS/2" }) {
                tables.put(tag, new byte[1]);
                if (missing) {
                    tables.remove(tag);
                }
            }
            FontFace face = face(tables);
            assertFalse(face.hasCharacterMap());
            assertEquals(0, face.glyphId('A'));
            assertEquals(Optional.empty(), face.fullName());
            assertEquals(Optional.empty(), face.variations());
            assertEquals(Optional.empty(), face.metrics(1));
            assertEquals(Optional.empty(), face.metrics(4)); // malformed, but there is nothing to look up
            assertEquals(Optional.empty(), face.metrics(face.outline(3)));
            assertEquals(LineMetrics.Source.EM_SQUARE, face.lineMetrics().source());
            assertFalse(face.hasLegacyKerning());
            assertEquals(0, face.legacyKerning(1, 2));
            assertEquals(Optional.empty(), face.gpos());
            assertEquals(Optional.empty(), face.gposKerning("latn", "dflt"));
            assertThrows(IllegalArgumentException.class, () -> face.gposKerning("latn", "de"));
            assertEquals(Optional.empty(), face.gposPositioning("latn", "dflt", Substitutions.STANDARD));
            assertThrows(IllegalArgumentException.class,
                    () -> face.gposPositioning("latn", "de", Substitutions.STANDARD));
            assertEquals(Optional.empty(), face.gsubSubstitution("latn", "dflt"));
            assertThrows(IllegalArgumentException.class, () -> face.gsubSubstitution("latn", "de"));
            assertEquals(1, face.outline(3).pointCount());
        }
    }

    @Test
    void readsLegacyKerning() throws FontFormatException {
        byte[] kern = KernTableTest.table(KernTableTest.pairs(1, 1, 3, -40));
        Map<String, byte[]> tables = trueType();
        tables.put("kern", kern);
        FontFace face = face(tables);
        assertTrue(face.hasLegacyKerning());
        assertEquals(-40, face.legacyKerning(1, 3));
        assertEquals(0, face.legacyKerning(1, 1)); // glyph 3 only borrows its metrics from glyph 1
        assertThrows(IndexOutOfBoundsException.class, () -> face.legacyKerning(1, NUM_GLYPHS));
        assertThrows(IndexOutOfBoundsException.class, () -> face.legacyKerning(-1, 1));

        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1)));
        assertFalse(face(tables).hasLegacyKerning());

        // OpenType does not support this table together with CFF outlines.
        Map<String, byte[]> cff = cff("CFF ");
        cff.put("kern", kern);
        assertFalse(face(cff).hasLegacyKerning());
        assertEquals(0, face(cff).legacyKerning(1, 3));
    }

    @Test
    void providesGlyphPositioningFeatures() throws FontFormatException {
        for (Map<String, byte[]> tables : List.of(trueType(), cff("CFF "))) {
            tables.put("GPOS", LayoutTableTest.kernTable());
            FontFace face = face(tables);
            LayoutTable gpos = face.gpos().orElseThrow();
            assertEquals(1, gpos.lookupIndexes("latn", LayoutTable.DEFAULT_LANGUAGE, "kern").cardinality());
            assertFalse(face.hasLegacyKerning());
        }
    }

    @Test
    void readsGposKerning() throws FontFormatException {
        byte[] gpos = GposKerningTest.gpos(LayoutTableTest.lookup(
                2, LayoutTable.Lookup.IGNORE_MARKS, GposKerningTest.pairs(1, 3, -40)));
        for (Map<String, byte[]> tables : List.of(trueType(), cff("CFF "))) {
            tables.put("GPOS", gpos);
            tables.put("GDEF", GposKerningTest.gdef());
            GposPositioning kerning = face(tables).gposKerning("latn", "dflt").orElseThrow();
            assertEquals(-40, kerning.adjustments(new int[] { 1, 5, 3 }).kerning()[0].xAdvance()); // glyph 5 is a mark
            assertEquals(Optional.empty(), face(tables).gposKerning("grek", "dflt"));

            tables.put("GDEF", new byte[1]); // glyph 5 is not known to be a mark
            kerning = face(tables).gposKerning("latn", "dflt").orElseThrow();
            assertEquals(0, kerning.adjustments(new int[] { 1, 5, 3 }).kerning()[0].xAdvance());
            assertEquals(-40, kerning.adjustments(new int[] { 1, 3 }).kerning()[0].xAdvance());

            tables.put("GPOS", Arrays.copyOf(gpos, gpos.length - 1));
            assertTrue(face(tables).gpos().isPresent()); // the damage is not visible yet
            assertEquals(Optional.empty(), face(tables).gposKerning("latn", "dflt"));
        }
    }

    @Test
    void lineMetricsDoNotDependOnGlyphMetrics() throws FontFormatException {
        Map<String, byte[]> tables = trueType();
        tables.remove("hmtx");
        assertEquals(LineMetrics.Source.HHEA, face(tables).lineMetrics().source());
    }

    @Test
    void lineMetricsHonorTheFontsPreference() throws FontFormatException {
        Map<String, byte[]> tables = trueType();
        tables.put("OS/2", Os2TableTest.table(4, 0x0080));
        assertEquals(new LineMetrics(LineMetrics.Source.OS2_TYPOGRAPHIC, 1500, -500, 0), face(tables).lineMetrics());
        tables.put("OS/2", Os2TableTest.table(4, 0));
        assertEquals(LineMetrics.Source.HHEA, face(tables).lineMetrics().source());
    }

    @ParameterizedTest
    @ValueSource(strings = { "head", "maxp", "loca", "glyf" })
    void requiresOutlineTables(String tag) {
        Map<String, byte[]> tables = trueType();
        tables.remove(tag);
        FontFormatException e = assertThrows(FontFormatException.class, () -> face(tables));
        assertTrue(e.getMessage().endsWith("required table '" + tag + "' is missing"), e.getMessage());
    }

    @Test
    void facesWithoutUsableOutlinesProvideEverythingElse() throws FontFormatException {
        for (OutlineFormat format : new OutlineFormat[] { OutlineFormat.CFF, OutlineFormat.CFF2 }) {
            FontFace face = face(cff(format == OutlineFormat.CFF ? "CFF " : "CFF2"));
            assertEquals(format, face.outlineFormat());
            assertEquals(1, face.glyphId('A'));
            assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(2));
            assertEquals(LineMetrics.Source.HHEA, face.lineMetrics().source());
            FontFormatException e = assertThrows(FontFormatException.class, () -> face.outline(1));
            assertEquals("table '" + (format == OutlineFormat.CFF ? "CFF " : "CFF2")
                    + "', offset 0 (file offset 302): unsupported major version 0", e.getMessage());
            assertFalse(face.supportsTextLines());
            assertThrows(FontFormatException.class, () -> face.glyph(1));
        }
        Map<String, byte[]> tables = cff("CFF ");
        tables.remove("CFF ");
        assertThrows(FontFormatException.class, () -> face(tables));
    }

    @Test
    void applicationsCanProvideCffOutlines() throws FontFormatException {
        for (String tag : List.of("CFF ", "CFF2")) {
            Map<String, byte[]> tables = cff(tag);
            FontFace raw = face(tables);
            List<Integer> requests = new ArrayList<>();
            FontFace face = raw.withOutlines(id -> {
                requests.add(id);
                if (id == 4) {
                    throw new FontFormatException("glyph 4: malformed");
                }
                return point(id);
            });
            assertEquals(List.of(), requests);
            assertTrue(face.supportsTextLines());
            assertEquals(2, face.outline(2).bounds().orElseThrow().xMin());
            assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(face.outline(2)));
            assertThrows(FontFormatException.class, () -> face.outline(4));
            assertThrows(IndexOutOfBoundsException.class, () -> face.outline(NUM_GLYPHS));
            assertThrows(IndexOutOfBoundsException.class, () -> face.outline(-1));
            assertEquals(List.of(2, 2, 4), requests); // neither cached, nor asked for glyphs that do not exist

            // Everything else is the same as before.
            assertEquals(raw.outlineFormat(), face.outlineFormat());
            assertEquals(raw.unitsPerEm(), face.unitsPerEm());
            assertEquals(raw.numGlyphs(), face.numGlyphs());
            assertEquals(raw.fullName(), face.fullName());
            assertEquals(raw.lineMetrics(), face.lineMetrics());
            assertEquals(1, face.glyphId('A'));
            assertEquals(Optional.of(new GlyphMetrics(700, 20)), face.metrics(2));
            assertThrows(FontFormatException.class, () -> face.glyph(2));

            // The original face still has no outlines.
            assertFalse(raw.supportsTextLines());
            assertThrows(FontFormatException.class, () -> raw.outline(2));

            tables.remove("hmtx");
            FontFace withoutMetrics = face(tables).withOutlines(FontFaceTest::point);
            assertEquals(2, withoutMetrics.outline(2).bounds().orElseThrow().xMin());
            assertFalse(withoutMetrics.supportsTextLines());
        }
    }

    @Test
    void rejectsUnsuitableOutlineProviders() throws FontFormatException {
        assertThrows(IllegalStateException.class, () -> face(trueType()).withOutlines(FontFaceTest::point));
        FontFace cff = face(cff("CFF "));
        assertThrows(NullPointerException.class, () -> cff.withOutlines(null));
        FontFace wrong = cff.withOutlines(_ -> point(1));
        assertEquals(1, wrong.outline(1).metricsGlyphId());
        assertThrows(IllegalStateException.class, () -> wrong.outline(2)); // would have the wrong metrics
    }

    /** Creates an outline that consists of a single point, whose X coordinate is the glyph ID. */
    private static GlyphOutline point(int glyphId) {
        return new GlyphOutline(
                new int[] { 0 }, new boolean[] { true }, new double[] { glyphId }, new double[1], false, glyphId);
    }

    @Test
    void collectionFacesAreIndependent() throws FontFormatException {
        Map<String, byte[]> other = trueType();
        other.put("cmap", cmap('X', 'X', 3));
        other.put("head", HeadTableTest.validTable().putShort(18, (short) 1000).array());
        FontFile file = new FontFile(new FontReader(collection(trueType(), Map.of(), cff("CFF "), other)));
        assertEquals(4, file.faceCount());
        assertEquals(1, file.face(0).glyphId('A'));
        assertThrows(FontFormatException.class, () -> file.face(1));
        assertEquals(OutlineFormat.CFF, file.face(2).outlineFormat());
        assertEquals(1000, file.face(3).unitsPerEm());
        assertEquals(0, file.face(3).glyphId('A'));
        assertEquals(3, file.face(3).glyphId('X'));
        assertEquals(1, file.face(3).outline(3).pointCount());
        assertThrows(IndexOutOfBoundsException.class, () -> file.face(4));
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void requiresTheOutlineTableToFitInTheFile(String tag) throws FontFormatException {
        byte[] data = collection(cff(tag)); // The outline table is last.
        FontFile file = new FontFile(new FontReader(Arrays.copyOf(data, data.length - 1)));
        assertThrows(FontFormatException.class, () -> file.face(0));
    }

    static FontFace face(Map<String, byte[]> tables) throws FontFormatException {
        return file(tables).face(0);
    }

    static FontFile file(Map<String, byte[]> tables) throws FontFormatException {
        ByteBuffer file = ByteBuffer.allocate(size(tables));
        write(file, tables);
        return new FontFile(new FontReader(file.array()));
    }

    /**
     * Creates a font with 2048 units per em. Glyph 0 is empty, glyph 1 is a point, glyphs 2 and 3 are composites
     * of glyph 1, the last of which also uses its metrics, and glyph 4 is malformed.
     */
    static Map<String, byte[]> trueType() {
        Data[] glyphs = {
                new Data(),
                new Data().header(1).int16(0).int16(0).int8(1).int16(1).int16(2),
                new Data().header(-1).int16(XY).int16(1).int8(10, 20),
                new Data().header(-1).int16(XY | USE_MY_METRICS).int16(1).int8(10, 20),
                new Data().int16(1)
        };
        Data glyf = new Data();
        ByteBuffer loca = ByteBuffer.allocate(4 * (NUM_GLYPHS + 1)).putInt(0);
        for (Data glyph : glyphs) {
            glyf.bytes(glyph.toArray());
            loca.putInt(glyf.toArray().length);
        }
        Map<String, byte[]> tables = commonTables();
        tables.put("maxp", MaxpTableTest.table(0x00010000, NUM_GLYPHS, 32));
        tables.put("loca", loca.array());
        tables.put("glyf", glyf.toArray());
        return tables;
    }

    /**
     * Creates a font with the same metrics and characters whose outlines cannot be read. See also CffFaceTest
     * and Cff2FaceTest.
     */
    static Map<String, byte[]> cff(String tag) {
        Map<String, byte[]> tables = commonTables();
        tables.put("maxp", MaxpTableTest.table(0x00005000, NUM_GLYPHS, 6));
        tables.put(tag, new byte[4]);
        return tables;
    }

    private static Map<String, byte[]> commonTables() {
        Map<String, byte[]> tables = new LinkedHashMap<>();
        tables.put("head", HeadTableTest.validTable().array());
        tables.put("hhea", HheaTableTest.validTable(3).array());
        tables.put("hmtx", new Data()
                .int16(500).int16(0).int16(600).int16(-10).int16(700).int16(20).int16(30).int16(40).toArray());
        tables.put("cmap", cmap('A', 'B', 1));
        tables.put("name", new Data()
                .int16(0).int16(1).int16(18) // version, count, storage offset
                .int16(3).int16(1).int16(0x0409).int16(4).int16(8).int16(0) // Windows, US English, full name
                .bytes("Test".getBytes(StandardCharsets.UTF_16BE)).toArray());
        return tables;
    }

    private static byte[] cmap(int first, int last, int glyphId) {
        return ByteBuffer.allocate(40)
                .putShort((short) 0).putShort((short) 1).putShort((short) 3).putShort((short) 10).putInt(12)
                .putShort((short) 12).putShort((short) 0).putInt(28).putInt(0).putInt(1)
                .putInt(first).putInt(last).putInt(glyphId).array();
    }

    @SafeVarargs
    static byte[] collection(Map<String, byte[]>... faces) {
        int offset = 12 + 4 * faces.length;
        int size = offset;
        for (Map<String, byte[]> face : faces) {
            size += size(face);
        }
        ByteBuffer file = ByteBuffer.allocate(size).putInt(0x74746366).putInt(0x00010000).putInt(faces.length);
        for (Map<String, byte[]> face : faces) {
            file.putInt(offset);
            offset += size(face);
        }
        for (Map<String, byte[]> face : faces) {
            write(file, face);
        }
        return file.array();
    }

    private static int size(Map<String, byte[]> tables) {
        return 12 + 16 * tables.size() + tables.values().stream().mapToInt(table -> table.length).sum();
    }

    /** Writes a font at the current position. Table offsets are relative to the start of the buffer. */
    private static void write(ByteBuffer file, Map<String, byte[]> tables) {
        int offset = file.position() + 12 + 16 * tables.size();
        file.putInt(tables.containsKey("glyf") || tables.containsKey("loca") ? 0x00010000 : 0x4F54544F);
        file.putShort((short) tables.size()).putShort((short) 0).putInt(0);
        for (var table : tables.entrySet()) {
            byte[] data = table.getValue();
            file.put(table.getKey().getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(offset).putInt(data.length);
            offset += data.length;
        }
        tables.values().forEach(file::put);
    }
}
