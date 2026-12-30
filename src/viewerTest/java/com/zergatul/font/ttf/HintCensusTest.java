package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintCensus.ProgramKind;
import com.zergatul.font.ttf.HintCensus.Programs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HintCensusTest {

    @TempDir
    private Path directory;

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @Test
    void countsEveryKindOfProgram() {
        HintCensus census = new HintCensus();
        census.add("font", font().build());
        Programs fpgm = census.programs(ProgramKind.FPGM);
        assertEquals(1, fpgm.count());
        assertEquals(5, fpgm.bytes());
        assertEquals(3, fpgm.instructions());
        assertEquals(2, fpgm.pushedValues());
        assertEquals(1, fpgm.opcodeCount(0x2C));
        assertEquals(0, fpgm.opcodeCount(0x60)); // only as a pushed value
        assertEquals(0, census.programs(ProgramKind.PREP).count()); // It is empty.

        Programs glyphs = census.programs(ProgramKind.GLYPH);
        assertEquals(2, glyphs.count());
        assertEquals(4, glyphs.instructions());
        assertEquals(3, glyphs.opcodeCount(0x30));
        assertEquals(1, glyphs.opcodeCount(0x28));
        assertEquals(1, census.facesUsing(0x30));
        assertEquals(0, census.facesUsing(0x60));
        assertEquals(List.of(), census.problems());
        String report = census.report();
        assertTrue(report.contains("glyphs  4 TrueType: 1 simple and 1 composite ones"), report);
        assertTrue(report.lines().anyMatch(line -> line.matches("30 +IUP\\[0] +0 +0 +3 +3 +1")), report);
        assertTrue(report.lines().anyMatch(line -> line.matches("undefined opcodes +0 +0 +1 +1")), report);
    }

    @Test
    void facesOfACollectionCountSeparately() {
        HintCensus census = new HintCensus();
        census.add("collection", font().buildCollection(3));
        assertEquals(3, census.readableFaces());
        assertEquals(3, census.programs(ProgramKind.FPGM).count());
        assertEquals(2, census.programs(ProgramKind.FPGM).repeated());
        assertEquals(4, census.programs(ProgramKind.GLYPH).repeated());
        assertEquals(9, census.programs(ProgramKind.GLYPH).opcodeCount(0x30));
        assertEquals(3, census.facesUsing(0x30));
        census.add("copy", font().build()); // Another file never shares anything.
        assertEquals(2, census.programs(ProgramKind.FPGM).repeated());
    }

    @Test
    void problemsDoNotAffectTheRest() {
        HintCensus census = new HintCensus();
        census.add("garbage", new byte[10]);
        census.add("broken", font().table("maxp", 0, 1, 0, 0).build());
        census.add("cff", new TestFont().cff("CFF ").bytes());
        census.add("truncated", new HintFontBuilder().table("prep", 0x4F, 0x40, 5, 1)
                .glyph(new byte[] { 0, 1 }).box(0, 100, 100, 0x30).build());
        assertEquals(3, census.readableFaces());
        assertEquals(1, census.programs(ProgramKind.FPGM).count()); // of the broken font
        assertEquals(1, census.programs(ProgramKind.PREP).truncated());
        assertEquals(1, census.programs(ProgramKind.PREP).pushedValues());
        assertEquals(1, census.programs(ProgramKind.GLYPH).count());
        List<String> problems = census.problems();
        assertEquals(5, problems.size(), problems.toString());
        assertTrue(problems.get(0).startsWith("garbage: "));
        assertTrue(problems.get(1).startsWith("broken: table 'maxp'")); // the limits
        assertTrue(problems.get(2).startsWith("broken: table 'maxp'")); // the glyphs
        assertEquals("truncated: prep ends within the data of the push at byte 1", problems.get(3));
        assertTrue(problems.get(4).startsWith("truncated: 1 of 2 glyphs are malformed, the first one is glyph 0"));
        assertTrue(census.report().contains("faces   4: 2 TrueType, 2 of them with instructions, 1 CFF, 1 unreadable"));
    }

    @Test
    void listOfProblemsIsLimited() {
        HintCensus census = new HintCensus();
        for (int i = 0; i < 1000; i++) {
            census.add("file " + i, new byte[0]);
        }
        assertEquals(200, census.problems().size());
        assertEquals(1000, census.problemCount());
        assertTrue(census.report().contains("1000 problems, the first 200 are:"));
    }

    @Test
    void searchesDirectories() throws IOException {
        Path nested = Files.createDirectories(directory.resolve("a/b"));
        Files.write(nested.resolve("font.TTF"), font().build());
        Files.write(directory.resolve("collection.ttc"), font().buildCollection(2));
        Files.write(directory.resolve("ignored.bin"), font().build());
        assertEquals(0, run(directory.toString(), nested.resolve("font.TTF").toString()));
        assertTrue(output().contains("files   2\nfaces   3: 3 TrueType"), output());

        output.reset();
        assertEquals(0, run(directory.resolve("ignored.bin").toString())); // A file can have any name.
        assertTrue(output().contains("faces   1: 1 TrueType"), output());
    }

    @Test
    void reportsUnreadableFiles() throws IOException {
        assertEquals(1, run(directory.resolve("missing.ttf").toString()));
        assertEquals(1, run(Files.write(directory.resolve("garbage"), new byte[100]).toString()));
        assertTrue(output().contains("missing.ttf: cannot be read: "), output());

        output.reset();
        Files.write(directory.resolve("font.ttf"), font().build());
        assertEquals(0, run(directory.resolve("missing.ttf").toString(), directory.toString()));
        assertTrue(output().contains("faces   1:"), output());
    }

    @Test
    void findsInstalledFonts() throws IOException {
        Files.write(Files.createDirectory(directory.resolve("Fonts")).resolve("font.ttf"), font().build());
        assertEquals(0, run("--installed"));
        assertTrue(output().contains("faces   1:"), output());
    }

    @Test
    void rejectsWrongArguments() {
        assertEquals(2, run());
        assertEquals(2, run("--unknown"));
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("Unknown option --unknown"));
        assertEquals("", output());
    }

    private int run(String... args) {
        return HintCensusTool.run(List.of(args), Map.of("SystemRoot", directory.toString())::get,
                new PrintStream(output, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8));
    }

    private String output() {
        return output.toString(StandardCharsets.UTF_8);
    }

    /** Four glyphs, of which one box and one composite glyph have instructions. */
    private static HintFontBuilder font() {
        return new HintFontBuilder().table("fpgm", 0xB1, 0x60, 0x60, 0x2C, 0x2D).table("prep")
                .box(0, 100, 100).box(0, 100, 100, 0x30, 0x28)
                .composite(0, 1, 0x30, 0x30).composite(0, 1, (int[]) null);
    }
}
