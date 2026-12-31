package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.FvarTableTest.Instance;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.VariationSequencesTest.Selector;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;

/**
 * Files of generated fonts for tests in other packages, which can only use the public API. Their glyphs are those of
 * {@link TextLineTest}. This only returns bytes, so that such tests cannot get anything else from here.
 */
public final class FontData {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int ACCENT = 4;
    private static final int WIDE = 6;
    private static final int EMOJI = 9;

    /** Names in US English */
    private static final byte[] NAMES =
            names(Map.of(2, "Regular", 4, "Test", 256, "Weight", 257, "Bold", 258, "Test-Bold"));

    private FontData() {}

    /**
     * Creates a font with 16 units per em, an ascender of 12, a descender of -4 and a line gap of 2.
     *
     * <pre>
     * b        box from 1,0 to 5,8, advance 6
     * f        box from 0,0 to 9,8, advance 4
     * j        box from -2,-3 to 2,6, advance 3
     * space    advance 4
     * U+0301   3 wide and 2 high, advance 0. Attached to "b", it is from 1,9 to 4,11, and the next one is on top of it.
     * U+1F600  red box from 0,0 to 9,8, and the shape of "j" in the color of the text above it, advance 12. The glyph
     *          without layers is a box from 0,0 to 10,10.
     * x        malformed
     * others   box from 0,0 to 4,8, advance 5
     * </pre>
     *
     * Two "b" are 2 units closer together. The standard ligature of "f" and "j" has the glyph of "b".
     */
    public static byte[] text() {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, BOX, BOX, -2)));
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(new int[] { BOX, WIDE, HOOK }))));
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("mark", feature(0)), tagged("mkmk", feature(1))),
                offsets(lookup(4, 0, simple(ACCENT, -2, 9, BOX, 3, 9)),
                        lookup(6, 0, simple(ACCENT, -2, 9, ACCENT, -2, 11)))));
        tables.put("GDEF", words(1, 0, 12, 0, 0, 0, 1, ACCENT, 1, GdefTable.MARK));
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { EMOJI, 0, 2 } },
                new int[][] { { WIDE, 0 }, { HOOK, FOREGROUND } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFFFF0000));
        return FontFaceTest.collection(tables);
    }

    /**
     * Creates a font that only has some characters. Marks have the glyph of U+0301 and all others that of "b", without
     * any features.
     *
     * @param unitsPerEm at least 16. With 32, everything is half as large.
     */
    public static byte[] characters(String characters, int unitsPerEm) {
        return FontFaceTest.collection(characterTables(characters, unitsPerEm));
    }

    /**
     * Creates a variable font with {@code CFF2} outlines and 1000 units per em for the characters "a", "b" and "c", with
     * the features of {@link VariableTextTest}.
     */
    public static byte[] cff2() {
        return FontFaceTest.collection(VariableTextTest.tables("abc"));
    }

    /**
     * Creates a variable font with {@code CFF2} outlines and 1000 units per em. Its axis {@code wght} is from 100 to
     * 900 with a default of 400, and only values above it have an effect.
     *
     * <pre>
     * 1st letter  box from 0,0 to 100,200, or to 200,200 at 900, advance 600 or 700
     * 2nd letter  box from 0,0 to 300,200, advance 600 or 540
     * 3rd letter  malformed at 900, advance 600
     * U+0301      box of 20 by 20, advance 0. Attached to the first letter, it starts at 90,180 or 120,180.
     * </pre>
     *
     * The first two letters are 50 or 40 units closer together, and have a standard ligature. The named instances are
     * "Bold" with the PostScript name "Test-Bold", one without a name at 2000, and "Regular".
     */
    public static byte[] variable(String letters) {
        Map<String, byte[]> tables = VariableTextTest.tables(letters);
        tables.put("fvar", FvarTableTest.table(true, List.of(new Axis("wght", 100, 400, 900, 0, 256)),
                new Instance(257, 258, 900), new Instance(300, 300, 2000), new Instance(2, 0xFFFF, 400)));
        tables.put("name", NAMES);
        return FontFaceTest.collection(tables);
    }

    /** Creates a variable font with TrueType outlines and the axis {@code wght}, see {@link GvarFaceTest}. */
    public static byte[] variableTrueType() {
        return FontFaceTest.collection(GvarFaceTest.tables());
    }

    /**
     * Creates the font of {@link #variableTrueType} with one table that cannot be read.
     *
     * @param tag table that the font does not have to have already
     */
    public static byte[] withMalformed(String tag) {
        Map<String, byte[]> tables = GvarFaceTest.tables();
        tables.put(tag, new byte[1]);
        return FontFaceTest.collection(tables);
    }

    /**
     * Creates the font of {@link #characters} for "b" with four axes that have no effect. These are {@code wght} with
     * the name "Weight", a hidden {@code wdth}, and two with the tag {@code AXIS} from -1 to 1. The only named instance
     * has the default for the first two, 1 for the third and -1 for the last one.
     */
    public static byte[] severalAxes() {
        Map<String, byte[]> tables = characterTables("b", 16);
        tables.put("fvar", FvarTableTest.table(false, List.of(new Axis("wght", 100, 400, 900, 0, 256),
                new Axis("wdth", 62.5, 100, 100, 1, 300), new Axis("AXIS", -1, 0, 1, 0, 300),
                new Axis("AXIS", -1, 0, 1, 0, 300)), new Instance(257, 0, 400, 100, 1, -1)));
        tables.put("name", NAMES);
        return FontFaceTest.collection(tables);
    }

    /** Creates the font of {@link #characters} for one character that also supports it with a variation selector. */
    public static byte[] withSelector(int codePoint, int selector, int unitsPerEm) {
        Map<String, byte[]> tables = characterTables(Character.toString(codePoint), unitsPerEm);
        tables.put("cmap", VariationSequencesTest.cmap(tables.get("cmap"),
                VariationSequencesTest.subtable(new Selector(selector, new int[][] { { codePoint, 0 } }, null))));
        return FontFaceTest.collection(tables);
    }

    /** Creates a font without advance widths, so that it cannot be used for lines. */
    public static byte[] withoutMetrics(String characters) {
        Map<String, byte[]> tables = characterTables(characters, 16);
        tables.remove("hmtx");
        return FontFaceTest.collection(tables);
    }

    /** Creates a collection of the fonts from {@link #text()}, without its features, and {@link #characters}. */
    public static byte[] collection(String characters, int unitsPerEm) {
        return FontFaceTest.collection(TextLineTest.tables(), characterTables(characters, unitsPerEm));
    }

    private static byte[] names(Map<Integer, String> names) {
        Data header = new Data().int16(0).int16(names.size()).int16(6 + 12 * names.size());
        Data storage = new Data();
        new TreeMap<>(names).forEach((id, name) -> {
            byte[] text = name.getBytes(StandardCharsets.UTF_16BE);
            header.int16(3).int16(1).int16(0x0409).int16(id).int16(text.length).int16(storage.toArray().length);
            storage.bytes(text);
        });
        return header.bytes(storage.toArray()).toArray();
    }

    private static Map<String, byte[]> characterTables(String characters, int unitsPerEm) {
        int[][] mappings = characters.codePoints().sorted()
                .mapToObj(codePoint -> new int[] { codePoint, CharacterResolver.isMark(codePoint) ? ACCENT : BOX })
                .toArray(int[][]::new);
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(mappings));
        ByteBuffer.wrap(tables.get("head")).putShort(18, (short) unitsPerEm);
        return tables;
    }
}
