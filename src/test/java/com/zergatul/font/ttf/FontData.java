package com.zergatul.font.ttf;

import java.nio.ByteBuffer;
import java.util.Map;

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
