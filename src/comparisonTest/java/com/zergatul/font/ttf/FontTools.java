package com.zergatul.font.ttf;

import com.google.gson.Gson;
import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reads fonts with fontTools. This takes Python and the Gradle property {@code fontTools}, which is the directory of a
 * fontTools checkout.
 */
final class FontTools {

    private FontTools() {}

    /** Returns the checkout, or skips the test if there is none. */
    static Path checkout() {
        String path = System.getProperty("fontTools");
        Assumptions.assumeTrue(path != null, "The Gradle property fontTools is not set");
        Path checkout = Path.of(path);
        assertTrue(Files.isRegularFile(checkout.resolve("Lib/fontTools/__init__.py")),
                "Expected a fontTools checkout at " + checkout);
        return checkout;
    }

    /**
     * Returns all installed OpenType fonts and collections, or those in a custom directory, and the ones that belong to
     * the tests of fontTools. Not all of them have a {@code CFF} or {@code CFF2} table.
     */
    static List<Path> fonts() throws IOException {
        checkout();
        return availableFonts();
    }

    /** Returns the same as {@link #fonts}, but without those of fontTools if there is no checkout. */
    static List<Path> availableFonts() throws IOException {
        return availableFonts("otf|otc|ttc"); // the files that can have CFF outlines
    }

    /** Returns the same as {@link #fonts} together with the files that only have TrueType outlines. */
    static List<Path> allFonts() throws IOException {
        checkout();
        return allAvailableFonts();
    }

    /** Returns the same as {@link #allFonts}, but without those of fontTools if there is no checkout. */
    static List<Path> allAvailableFonts() throws IOException {
        return availableFonts("ttf|otf|otc|ttc");
    }

    private static List<Path> availableFonts(String extensions) throws IOException {
        Path windows = Path.of(Optional.ofNullable(System.getenv("SystemRoot")).orElse("C:\\Windows"), "Fonts");
        String custom = System.getProperty("comparisonFonts");
        List<Path> files = new ArrayList<>(fonts(custom == null ? windows : Path.of(custom), 1, extensions));
        if (System.getProperty("fontTools") != null) {
            files.addAll(fonts(checkout().resolve("Tests"), Integer.MAX_VALUE, extensions));
        }
        return files;
    }

    private static List<Path> fonts(Path directory, int depth, String extensions) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(directory, depth)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> file.toString().toLowerCase(Locale.ROOT).matches(".*\\.(" + extensions + ")"))
                    .sorted().toList();
        }
    }

    /** Returns the XML dumps of fonts that belong to the tests of fontTools. */
    static List<Path> dumps() throws IOException {
        try (Stream<Path> files = Files.walk(checkout().resolve("Tests"))) {
            return files.filter(Files::isRegularFile).filter(file -> file.toString().endsWith(".ttx"))
                    .sorted().toList();
        }
    }

    /**
     * Describes some files with a script.
     *
     * @param script    {@code cff.py}, {@code cff2.py} or {@code variations.py}
     * @param content   what to describe, see the script
     * @param type      type of the description of a file, which is an array with an element for each face
     * @param directory existing directory for temporary files
     * @param options   further arguments of the script
     */
    static <T> List<T> describe(String script, String content, Class<T> type, List<Path> files, Path directory,
                                String... options) throws IOException {
        Gson gson = new Gson();
        List<String> arguments = new ArrayList<>(List.of(content));
        arguments.addAll(List.of(options));
        List<T> descriptions = run(script, files, directory, arguments.toArray(String[]::new)).lines()
                .map(line -> gson.fromJson(line, type)).toList();
        assertEquals(files.size(), descriptions.size());
        return descriptions;
    }

    /**
     * Compiles tables of XML dumps and returns the new files, each of which only has these tables.
     *
     * @param script {@code cff2.py} for {@code CFF2}, or {@code variations.py} for {@code fvar}, {@code avar} and names
     */
    static List<Path> compile(String script, List<Path> dumps, Path directory) throws IOException {
        Gson gson = new Gson();
        return run(script, dumps, directory, "compile", directory.toString()).lines()
                .map(line -> Path.of(gson.fromJson(line, String.class))).toList();
    }

    private static String run(String script, List<Path> files, Path directory, String... arguments)
            throws IOException {
        Path copy = directory.resolve(script);
        try (InputStream source = FontTools.class.getResourceAsStream(script)) {
            Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        // Isolated from other packages, and without writing compiled files into the checkout.
        List<String> command = new ArrayList<>(
                List.of("python", "-I", "-B", copy.toString(), checkout().resolve("Lib").toString()));
        command.addAll(List.of(arguments));
        return ExternalProcess.run(command, String.join("\n", files.stream().map(Path::toString).toList()), directory,
                Duration.ofMinutes(10));
    }
}
