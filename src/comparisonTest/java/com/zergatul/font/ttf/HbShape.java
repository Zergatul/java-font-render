package com.zergatul.font.ttf;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Assumptions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Shapes text with the {@code hb-shape} tool of HarfBuzz. Everything except for the kerning, the marks and the
 * selected features is turned off as far as possible, because the library does not have it. HarfBuzz applies each
 * feature to both {@code GSUB} and {@code GPOS}.
 *
 * @param executable see {@code comparisonTest} in the build script
 */
record HbShape(Path executable) {

    /**
     * One glyph in font units. The y-axis points up.
     *
     * @param cluster index of the code point in the text, or of the first glyph's one for a ligature
     * @param xOffset distance from the pen position to the origin
     */
    record Glyph(int id, int cluster, int xAdvance, int yAdvance, int xOffset, int yOffset) {}

    /** Generous, since virus scanners can delay the first start of a program. */
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    /**
     * Other substitutions and positions that are on by default. Without {@code rvrn}, variable fonts can replace glyphs
     * even at their default settings, such as the dollar sign in Bahnschrift.
     */
    private static final List<String> OTHER_FEATURES = List.of(
            "rvrn", "ltra", "ltrm", "ccmp", "locl", "rclt", "calt", "clig", "dist");

    /** Everything that {@link Substitutions#features()} can have. HarfBuzz enables only {@code liga} by default. */
    private static final List<String> OPTIONAL_FEATURES = List.of(
            "liga", "dlig", "pnum", "tnum", "lnum", "onum", "smcp", "c2sc");

    /** Finds the tool, or skips the current test if there is none for this platform. */
    static HbShape find() {
        String path = System.getProperty("hbShape");
        Assumptions.assumeTrue(path != null, () -> System.getProperty(
                "hbShape.unavailable", "The system property hbShape is not set")
                + ". Use -PhbShape=<path of hb-shape> to compare with another one.");
        HbShape tool = new HbShape(Path.of(path));
        if (!Files.isRegularFile(tool.executable)) {
            throw new AssertionError("There is no hb-shape at " + tool.executable);
        }
        return tool;
    }

    String version(Path directory) {
        return ExternalProcess.run(List.of(executable.toString(), "--version"), "", directory, TIMEOUT)
                .lines().findFirst().orElseThrow(() -> new AssertionError("hb-shape does not report its version"));
    }

    /** Shapes several texts without attaching any marks. */
    List<List<Glyph>> shape(
            Path font, int faceIndex, String language, boolean kerning, Substitutions substitutions,
            List<String> texts, Path directory) {
        return shape(font, faceIndex, language, kerning, substitutions, MarkPositioning.NONE, texts, directory);
    }

    /**
     * Shapes several texts in one process and returns the glyphs of each.
     *
     * @param language  BCP 47 tag
     * @param texts     without line breaks
     * @param directory existing directory for temporary files
     */
    List<List<Glyph>> shape(
            Path font, int faceIndex, String language, boolean kerning, Substitutions substitutions,
            MarkPositioning marks, List<String> texts, Path directory) {
        return shape(command(font, faceIndex, language, kerning, substitutions, marks), texts, directory);
    }

    /** Shapes several texts with any {@linkplain #command command}. */
    static List<List<Glyph>> shape(List<String> command, List<String> texts, Path directory) {
        for (String text : texts) {
            if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("Every text has to be a single line");
            }
        }
        String input = String.join("\n", texts) + "\n";
        String output = ExternalProcess.run(command, input, directory, TIMEOUT);
        try {
            return parse(output, texts.size());
        } catch (JsonParseException | IllegalStateException | NumberFormatException e) {
            throw new AssertionError("Unexpected output from " + ExternalProcess.describe(command) + ": "
                    + e.getMessage(), e);
        }
    }

    /**
     * Returns the command that reads texts from the standard input. A single text can be appended instead.
     *
     * @param substitutions cannot turn off the required feature of a font
     */
    List<String> command(
            Path font, int faceIndex, String language, boolean kerning, Substitutions substitutions,
            MarkPositioning marks) {
        return command(font, faceIndex, language, kerning, substitutions, marks, List.of());
    }

    /** @param variations tag and value of each axis, separated by an equals sign, or an empty list for the default */
    List<String> command(
            Path font, int faceIndex, String language, boolean kerning, Substitutions substitutions,
            MarkPositioning marks, List<String> variations) {
        List<String> selected = substitutions.features();
        StringBuilder features = new StringBuilder("kern=").append(kerning ? 1 : 0)
                .append(",mark=").append(marks == MarkPositioning.NONE ? 0 : 1)
                .append(",mkmk=").append(marks == MarkPositioning.GPOS_STACKED ? 1 : 0)
                .append(",rlig=").append(selected.isEmpty() ? 0 : 1);
        OPTIONAL_FEATURES.forEach(feature -> features.append(',').append(feature).append('=')
                .append(selected.contains(feature) ? 1 : 0));
        OTHER_FEATURES.forEach(feature -> features.append(',').append(feature).append("=0"));
        List<String> command = new ArrayList<>(List.of(
                executable.toString(), "--shapers=ot", "--font-funcs=ot", "--face-index=" + faceIndex,
                "--direction=ltr", "--script=Latn", "--language=" + language, "--features=" + features,
                "--cluster-level=2", // does not merge the clusters of glyphs that a ligature skips
                "--no-glyph-names", "--output-format=json"));
        if (!variations.isEmpty()) {
            command.add("--variations=" + String.join(",", variations));
        }
        command.add(font.toString());
        return command;
    }

    /**
     * Reads one JSON array per line. An empty text has an empty line instead.
     *
     * @throws JsonParseException if anything is missing or unexpected
     */
    static List<List<Glyph>> parse(String output, int lineCount) {
        List<String> lines = output.lines().toList();
        if (lines.size() != lineCount) {
            throw new JsonParseException("expected " + lineCount + " lines, but there are " + lines.size());
        }
        List<List<Glyph>> result = new ArrayList<>();
        for (String line : lines) {
            List<Glyph> glyphs = new ArrayList<>();
            if (!line.isEmpty()) {
                for (JsonElement element : JsonParser.parseString(line).getAsJsonArray()) {
                    JsonObject glyph = element.getAsJsonObject();
                    glyphs.add(new Glyph(number(glyph, "g"), number(glyph, "cl"), number(glyph, "ax"),
                            number(glyph, "ay"), number(glyph, "dx"), number(glyph, "dy")));
                }
            }
            result.add(glyphs);
        }
        return result;
    }

    private static int number(JsonObject glyph, String name) {
        JsonElement value = glyph.get(name);
        if (value == null || !value.isJsonPrimitive()) {
            throw new JsonParseException("no number \"" + name + "\" in " + glyph);
        }
        return Integer.parseInt(value.getAsString()); // also rejects fractions
    }
}
