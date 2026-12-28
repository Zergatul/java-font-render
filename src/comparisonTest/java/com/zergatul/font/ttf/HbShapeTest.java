package com.zergatul.font.ttf;

import com.google.gson.JsonParseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Checks how results and failures of the external tool are handled. Everything here works without the tool. */
class HbShapeTest {

    @TempDir
    private Path directory;

    @Test
    void coversEveryOrderedPairExactlyOnce() {
        List<String> pairs = new ArrayList<>();
        for (String text : HarfBuzzComparisonTest.pairsOfCharacters("ABC")) {
            for (int i = 1; i < text.length(); i++) {
                pairs.add(text.substring(i - 1, i + 1));
            }
        }
        assertEquals(List.of("AA", "AB", "AC", "BA", "BB", "BC", "CA", "CB", "CC"), pairs.stream().sorted().toList());
    }

    // Processes

    /** Stands in for the external tool. */
    static final class Program {

        public static void main(String[] args) throws IOException, InterruptedException {
            switch (args[0]) {
                case "echo" -> {
                    try (InputStream input = System.in) {
                        System.out.write(input.readAllBytes());
                    }
                    System.out.flush();
                }
                case "fail" -> {
                    System.err.println("cannot read " + args[1]);
                    System.exit(3);
                }
                case "hang" -> {
                    System.err.println("process " + ProcessHandle.current().pid());
                    Thread.sleep(Duration.ofMinutes(5));
                }
                default -> throw new IllegalArgumentException(args[0]);
            }
        }
    }

    @Test
    void exchangesLargeUtf8Texts() throws IOException {
        String text = "Ångström 😀 \u0301\n".repeat(50_000); // more than any pipe can hold
        assertEquals(text, run(Duration.ofSeconds(60), "echo"));
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count(), "temporary files should be deleted");
        }
    }

    @Test
    void reportsFailures() {
        String message = assertThrows(AssertionError.class,
                () -> run(Duration.ofSeconds(60), "fail", "my font.ttf")).getMessage();
        assertTrue(message.startsWith("Exit code 3 from "), message);
        assertTrue(message.contains("\"my font.ttf\""), message);
        assertTrue(message.contains("cannot read my font.ttf"), message);
    }

    @Test
    void stopsProcessesThatHang() {
        String message = assertThrows(AssertionError.class, () -> run(Duration.ofSeconds(3), "hang")).getMessage();
        assertTrue(message.startsWith("No result after 3000 ms from "), message);
        long pid = Long.parseLong(message.substring(message.lastIndexOf(' ') + 1));
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), message);
    }

    @Test
    void reportsMissingPrograms() {
        List<String> command = List.of(directory.resolve("missing").toString());
        String message = assertThrows(AssertionError.class,
                () -> ExternalProcess.run(command, "", directory, Duration.ofSeconds(60))).getMessage();
        assertTrue(message.startsWith("Cannot start "), message);
    }

    private String run(Duration timeout, String... arguments) {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Program.class.getName()));
        command.addAll(List.of(arguments));
        return ExternalProcess.run(command, "Ångström 😀 \u0301\n".repeat(50_000), directory, timeout);
    }

    // Output

    @Test
    void readsOneLineForEachText() {
        String output = """
                [{"g":36,"cl":0,"dx":-5,"dy":6,"ax":1214,"ay":0},{"g":0,"cl":1,"dx":0,"dy":0,"ax":-7,"ay":1}]

                []
                """;
        assertEquals(List.of(
                List.of(new HbShape.Glyph(36, 0, 1214, 0, -5, 6), new HbShape.Glyph(0, 1, -7, 1, 0, 0)),
                List.of(), List.of()), HbShape.parse(output, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "[]\n[]\n", "[{\"g\":36,\"cl\":0,\"dx\":0,\"dy\":0,\"ax\":1214}]",
            "[{\"g\":36,\"cl\":0,\"dx\":0,\"dy\":0,\"ax\":1214,\"ay\":null}]", "[{\"g\":", "Failed loading font face" })
    void rejectsUnexpectedOutput(String output) {
        assertThrows(JsonParseException.class, () -> HbShape.parse(output, 1));
    }

    @Test
    void rejectsFractions() {
        assertThrows(NumberFormatException.class, () -> HbShape.parse(
                "[{\"g\":36,\"cl\":0,\"dx\":0.5,\"dy\":0,\"ax\":1214,\"ay\":0}]", 1));
    }

    // Differences

    @Test
    void clustersCountSelectorsAndSupplementaryCharacters() throws FontFormatException {
        FontFile font = new FontFile(new FontReader(new RandomFont(1).legacyFont()));
        String text = "A\uFE0F😀B";
        TextLine line = TextLine.layOut(new ScaledFont(font.face(0), 16), text);
        // A selector is a code point without a glyph. The smiley is one code point with two UTF-16 units.
        int[] clusters = { 0, 2, 3 };
        List<HbShape.Glyph> reference = new ArrayList<>();
        for (TextLine.LineGlyph glyph : line.glyphs()) {
            reference.add(new HbShape.Glyph(
                    glyph.glyphId(), clusters[reference.size()], (int) glyph.advance(), 0, 0, 0));
        }
        assertEquals(3, reference.size());
        assertEquals("", new KerningDiff(font.directory(0)).compare(text, line, List.of(), reference));
    }

    /** Changes one value at a time in an otherwise perfect reference. */
    @ParameterizedTest
    @CsvSource({ "0, 1, 0, 0, 0, 0, 0", "1, 0, 1, 0, 0, 0, 0", "2, 0, 0, 1, 0, 0, 0", "0, 0, 0, 0, 1, 0, 0",
            "1, 0, 0, 0, 0, -1, 0", "2, 0, 0, 0, 0, 0, 1" })
    void detectsEveryDifference(int index, int id, int cluster, int xAdvance, int yAdvance, int xOffset, int yOffset)
            throws FontFormatException {
        for (boolean legacy : new boolean[] { false, true }) {
            byte[] data = legacy ? new RandomFont(1).legacyFont() : new RandomFont(1).gposCollection(1);
            FontFile font = new FontFile(new FontReader(data));
            List<PairAdjustment> trace = new ArrayList<>();
            TextLine line = TextLine.layOut(
                    new ScaledFont(font.face(0), 16), "ABC", Kerning.AUTO, "latn", "dflt", trace::add);
            assertEquals(legacy ? Kerning.LEGACY : Kerning.GPOS, line.kerning());
            KerningDiff diff = new KerningDiff(font.directory(0));
            GdefTable gdef = legacy ? null : GdefTable.read(font.directory(0).open(GdefTable.TAG));

            List<HbShape.Glyph> reference = new ArrayList<>();
            for (TextLine.LineGlyph glyph : line.glyphs()) {
                boolean isMark = gdef != null && gdef.classOf(glyph.glyphId()) == GdefTable.MARK;
                reference.add(new HbShape.Glyph(glyph.glyphId(), reference.size(),
                        isMark ? 0 : (int) glyph.advance(), 0, glyph.xPlacement(), glyph.yPlacement()));
            }
            assertEquals("", diff.compare("ABC", line, trace, reference));
            assertNotEquals("", diff.compare("ABC", line, trace, reference.subList(0, 2)));

            HbShape.Glyph glyph = reference.get(index);
            reference.set(index, new HbShape.Glyph(glyph.id() + id, glyph.cluster() + cluster,
                    glyph.xAdvance() + xAdvance, glyph.yAdvance() + yAdvance,
                    glyph.xOffset() + xOffset, glyph.yOffset() + yOffset));
            assertNotEquals("", diff.compare("ABC", line, trace, reference));
        }
    }
}
