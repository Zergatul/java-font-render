package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.FvarTableTest.Instance;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.VariationSequencesTest.Selector;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.zergatul.font.ttf.ColorLayer.FOREGROUND;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.GsubSubstitutionTest.singles;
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

    /**
     * Creates a TrueType font with instructions and all optional features. It has 1000 units per em, an ascender of 800,
     * a descender of -200 and no line gap. All glyphs are boxes on the baseline or lines, and most have different
     * advance widths.
     *
     * <pre>
     * a      600, box from 110,0 to 510,690, whose sides are moved to whole pixels by its instructions
     * b      600, box from 50,0 to 350,500
     * |      600, vertical line at 625 up to 500
     * !      600, vertical line at 600 up to 500, with drop-out control
     * =      600, horizontal line at 800 from 100 to 500, with drop-out control
     * space  600
     * x      600, with instructions that fail
     * emoji  600, the shape of "a" in the first color of the palette, "b" in the color of the text and a box from 20,0
     *        to 160,300 in the second color. The palettes are red and green, blue and translucent white, and green and
     *        blue.
     * 0, 1   500 and 300. Two "1" are 40 closer together.
     *        510 and 310 with {@code pnum}, 520 and 320 with {@code lnum}, 480 and 280 with {@code onum},
     *        both 550 with {@code tnum}, or 530 if combined with {@code onum}
     * f, i   400 and 200, or 700 with {@code liga}. This is 710 for {@code cyrl} and missing for Turkish.
     * r      350, or 360 because the font requires it for Latin text
     * m, M   650 and 800, or 620 with {@code smcp} and {@code c2sc}
     * </pre>
     *
     * @param emoji character for the color glyph
     */
    public static byte[] styled(char emoji) {
        String thin = "PUSHW 511 SCANCTRL PUSHB 0 SCANTYPE";
        HintFontBuilder builder = new HintFontBuilder()
                .box(0, 500, 700)
                .polygon(new int[] { 110, 0, 510, 0, 510, 690, 110, 690 }, HintAssembler.bytes(
                        "SVTCA[0] PUSHB 0 MDAP[1] PUSHB 2 MDAP[1] IUP[0] "
                                + "SVTCA[1] PUSHB 0 MDAP[1] PUSHB 1 MDAP[1] IUP[1]"))
                .box(50, 300, 500)
                .polygon(new int[] { 625, 0, 625, 0, 625, 500, 625, 500 })
                .polygon(new int[] { 600, 0, 600, 0, 600, 500, 600, 500 }, HintAssembler.bytes(thin))
                .polygon(new int[] { 100, 800, 500, 800, 500, 800, 100, 800 }, HintAssembler.bytes(thin))
                .glyph(new byte[0])
                .polygon(new int[] { 100, 0, 500, 0, 500, 700, 100, 700 }, HintAssembler.bytes("POP"))
                .box(0, 500, 500);
        int[] sides = { 0, 110, 50, 625, 600, 100, 0, 100, 0 };
        int[] widths = { 500, 300, 510, 310, 520, 320, 480, 280, 550, 550, 530, 530, // digits from 9
                400, 200, 700, 710, 350, 360, 650, 800, 620 }; // letters from 21
        Data hmtx = new Data();
        for (int side : sides) {
            hmtx.int16(600).int16(side);
        }
        for (int width : widths) {
            builder.box(20, width - 40, 300);
            hmtx.int16(width).int16(20);
        }
        int[][] characters = { { ' ', 6 }, { '!', 4 }, { '0', 9 }, { '1', 10 }, { '=', 5 }, { 'M', 28 }, { 'a', 1 },
                { 'b', 2 }, { 'f', 21 }, { 'i', 22 }, { 'm', 27 }, { 'r', 25 }, { 'x', 7 }, { '|', 3 }, { emoji, 8 } };
        Arrays.sort(characters, Comparator.comparingInt(mapping -> mapping[0]));
        builder.tables.put("hmtx", hmtx.toArray());
        builder.tables.put("cmap", TextLineTest.cmap(characters));
        builder.tables.put("GSUB", table(
                list(script("cyrl", langSys(NONE, 1)),
                        script("latn", langSys(7, 0, 2, 3, 4, 5, 6, 8), tagged("TRK ", langSys(7, 2, 3, 4, 5, 6, 8)))),
                list(tagged("liga", feature(6)), tagged("liga", feature(7)), tagged("lnum", feature(1)),
                        tagged("onum", feature(2)), tagged("pnum", feature(0)), tagged("smcp", feature(4)),
                        tagged("tnum", feature(3)), tagged("ccmp", feature(8)), tagged("c2sc", feature(5))),
                offsets(lookup(1, 0, singles(9, 11, 10, 12)), lookup(1, 0, singles(9, 13, 10, 14)),
                        lookup(1, 0, singles(9, 15, 10, 16)),
                        lookup(1, 0, singles(9, 17, 10, 18, 13, 17, 14, 18, 15, 19, 16, 20)),
                        lookup(1, 0, singles(27, 29)), lookup(1, 0, singles(28, 29)),
                        lookup(4, 0, ligatures(new int[] { 23, 21, 22 })),
                        lookup(4, 0, ligatures(new int[] { 24, 21, 22 })), lookup(1, 0, singles(25, 26)))));
        builder.tables.put("GPOS", GposKerningTest.gpos(lookup(2, 0, GposKerningTest.pairs(10, 10, -40))));
        builder.tables.put("COLR", ColrTableTest.table(
                0, new int[][] { { 8, 0, 3 } }, new int[][] { { 1, 0 }, { 2, FOREGROUND }, { 22, 1 } }));
        builder.tables.put("CPAL", CpalTableTest.table(0, 2, new int[] { 0, 2, 1 },
                0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0x80FFFFFF));
        return builder.build();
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
