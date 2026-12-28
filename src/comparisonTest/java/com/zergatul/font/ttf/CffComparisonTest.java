package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CffBuilder.Font;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Compares the raw data in CFF tables with the parser of fontTools, see {@link FontTools}. */
class CffComparisonTest {

    /** Output of the script. Charstrings and subroutines are represented by their SHA-256. */
    private record Table(List<String> globalSubrs, List<String> charStrings, boolean cid, List<FontDict> fontDicts,
                         List<Integer> selection) {}

    private record FontDict(
            double[] matrix, double defaultWidthX, double nominalWidthX, List<String> localSubrs) {}

    @TempDir
    Path directory;

    @Test
    void generatedTables() throws IOException {
        FontTools.checkout();
        Random random = new Random(1);
        List<Path> files = new ArrayList<>();
        List<Integer> glyphCounts = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            CffBuilder builder = randomTable(random);
            files.add(Files.write(directory.resolve(i + ".cff"), builder.build()));
            glyphCounts.add(builder.glyphCount());
        }
        List<Table[]> expected = describe(files);
        for (int i = 0; i < files.size(); i++) {
            CffTable actual = CffTable.read(FontReader.open(files.get(i)), new MaxpTable(glyphCounts.get(i)));
            assertTable(expected.get(i)[0], actual, "table " + i);
        }
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = FontTools.fonts();
        List<Table[]> expected = describe(files);
        int compared = 0;
        for (int i = 0; i < files.size(); i++) {
            FontFile file = new FontFile(FontReader.open(files.get(i)));
            assertEquals(expected.get(i).length, file.faceCount());
            for (int face = 0; face < file.faceCount(); face++) {
                Table table = expected.get(i)[face];
                if (table != null) {
                    assertTable(table, CffTable.read(file.directory(face)), files.get(i) + ", face " + face);
                    compared++;
                }
            }
        }
        Assumptions.assumeTrue(compared > 0, "There are no fonts with a CFF table");
        System.out.println("Compared " + compared + " CFF faces with fontTools");
    }

    private List<Table[]> describe(List<Path> files) throws IOException {
        return FontTools.describe("tables", Table[].class, files, directory);
    }

    private static void assertTable(Table expected, CffTable actual, String name) throws FontFormatException {
        assertEquals(expected.cid, actual.isCidKeyed(), name);
        assertEquals(expected.charStrings.size(), actual.numGlyphs(), name);
        assertEquals(expected.globalSubrs, hashes(actual.globalSubrs()), name);
        CffFontDict[] checked = new CffFontDict[expected.fontDicts.size()];
        for (int glyphId = 0; glyphId < actual.numGlyphs(); glyphId++) {
            String message = name + ", glyph " + glyphId;
            assertEquals(expected.charStrings.get(glyphId), hash(actual.charString(glyphId)), message);
            // Verify each dictionary once, then check the assignment without scanning earlier glyphs.
            int index = expected.selection.get(glyphId);
            CffFontDict dict = actual.fontDict(glyphId);
            if (checked[index] != null) {
                assertSame(checked[index], dict, message);
                continue;
            }
            checked[index] = dict;
            FontDict expectedDict = expected.fontDicts.get(index);
            CffMatrix matrix = dict.fontMatrix();
            double[] values = { matrix.a(), matrix.b(), matrix.c(), matrix.d(), matrix.tx(), matrix.ty() };
            for (int i = 0; i < 6; i++) {
                assertEquals(expectedDict.matrix[i], values[i], Math.abs(values[i]) * 1e-14, message);
            }
            assertEquals(expectedDict.defaultWidthX, dict.defaultWidthX(), message);
            assertEquals(expectedDict.nominalWidthX, dict.nominalWidthX(), message);
            assertEquals(expectedDict.localSubrs, hashes(dict.localSubrs()), message);
        }
    }

    private static List<String> hashes(CffSubrs subrs) throws FontFormatException {
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < subrs.count(); i++) {
            hashes.add(hash(subrs.get(i - subrs.bias())));
        }
        return hashes;
    }

    private static String hash(FontReader reader) throws FontFormatException {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(reader.readBytes(reader.length())));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static CffBuilder randomTable(Random random) {
        int glyphCount = 1 + random.nextInt(40);
        CffBuilder builder = new CffBuilder(randomObjects(random, glyphCount))
                .headerSize(4 + random.nextInt(3))
                .offsetSize(3 + random.nextInt(2))
                .globalSubrs(randomObjects(random, randomSubrCount(random)));
        if (random.nextBoolean()) {
            builder.top(CffBuilder.FONT_MATRIX, randomMatrix(random));
        }
        if (random.nextBoolean()) {
            return builder.font(randomFont(random));
        }
        Font[] fonts = new Font[1 + random.nextInt(5)];
        for (int i = 0; i < fonts.length; i++) {
            fonts[i] = randomFont(random);
            if (random.nextBoolean()) {
                fonts[i].dict(CffBuilder.FONT_MATRIX, randomMatrix(random));
            }
        }
        return builder.cid(randomSelection(random, glyphCount, fonts.length), fonts);
    }

    private static Font randomFont(Random random) {
        Font font = new Font().subrs(randomObjects(random, randomSubrCount(random)));
        if (random.nextBoolean()) {
            font.value(CffBuilder.DEFAULT_WIDTH_X, randomNumber(random));
        }
        if (random.nextBoolean()) {
            font.value(CffBuilder.NOMINAL_WIDTH_X, randomNumber(random));
        }
        return font;
    }

    /** Most tables have few subroutines, but some have enough for another bias. */
    private static int randomSubrCount(Random random) {
        return random.nextInt(20) == 0 ? 1238 + random.nextInt(4) : random.nextInt(5);
    }

    private static byte[][] randomObjects(Random random, int count) {
        byte[][] objects = new byte[count][];
        Arrays.setAll(objects, _ -> {
            byte[] object = new byte[random.nextInt(12)];
            random.nextBytes(object);
            return object;
        });
        return objects;
    }

    private static Number randomNumber(Random random) {
        return switch (random.nextInt(4)) {
            case 0 -> random.nextInt(-110, 111);
            case 1 -> random.nextInt(-1200, 1201);
            case 2 -> random.nextInt(-100_000, 100_001);
            default -> random.nextDouble(-2000, 2000);
        };
    }

    private static Number[] randomMatrix(Random random) {
        Number[] matrix = new Number[6];
        Arrays.setAll(matrix, i -> i < 4 ? random.nextDouble(-0.01, 0.01) : random.nextInt(-5, 6));
        return matrix;
    }

    private static byte[] randomSelection(Random random, int glyphCount, int fontCount) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        if (random.nextBoolean()) {
            data.write(0);
            for (int i = 0; i < glyphCount; i++) {
                data.write(random.nextInt(fontCount));
            }
            return data.toByteArray();
        }
        List<Integer> starts = new ArrayList<>(List.of(0));
        for (int i = 1; i < glyphCount; i++) {
            if (random.nextInt(4) == 0) {
                starts.add(i);
            }
        }
        data.write(3);
        data.writeBytes(int16(starts.size()));
        for (int start : starts) {
            data.writeBytes(int16(start));
            data.write(random.nextInt(fontCount));
        }
        data.writeBytes(int16(glyphCount));
        return data.toByteArray();
    }

    private static byte[] int16(int value) {
        return new byte[] { (byte) (value >> 8), (byte) value };
    }
}
