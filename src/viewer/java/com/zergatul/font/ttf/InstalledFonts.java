package com.zergatul.font.ttf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Finds font files in the Windows font directories. Files are only listed, not opened.
 */
final class InstalledFonts {

    private static final List<String> PREFERRED = List.of(
            "segoeui.ttf", "arial.ttf", "calibri.ttf", "tahoma.ttf", "verdana.ttf", "times.ttf");

    private InstalledFonts() {}

    /**
     * Returns the directories for all users and for the current one, whether they exist or not.
     *
     * @param environment looks up environment variables, returning null for undefined ones
     */
    static List<Path> directories(UnaryOperator<String> environment) {
        List<Path> directories = new ArrayList<>();
        String windows = environment.apply("SystemRoot");
        if (windows != null) {
            directories.add(Path.of(windows, "Fonts"));
        }
        String localAppData = environment.apply("LOCALAPPDATA");
        if (localAppData != null) {
            directories.add(Path.of(localAppData, "Microsoft", "Windows", "Fonts"));
        }
        return directories;
    }

    /** Lists font files sorted by name. Directories that cannot be read are skipped. */
    static List<Path> list(List<Path> directories) {
        List<Path> fonts = new ArrayList<>();
        for (Path directory : directories) {
            try (Stream<Path> files = Files.list(directory)) {
                fonts.addAll(files.filter(InstalledFonts::isFont).toList());
            } catch (IOException | UncheckedIOException _) {
                // The directory of the current user often does not exist.
            }
        }
        fonts.sort(Comparator.comparing(InstalledFonts::lowerCaseName).thenComparing(Comparator.naturalOrder()));
        return fonts;
    }

    /** Chooses the font to open at startup. */
    static Optional<Path> preferred(List<Path> fonts) {
        for (String name : PREFERRED) {
            for (Path font : fonts) {
                if (lowerCaseName(font).equals(name)) {
                    return Optional.of(font);
                }
            }
        }
        return fonts.stream().findFirst();
    }

    /** Selects fonts whose file names contain the text, ignoring case. */
    static List<Path> filter(List<Path> fonts, String text) {
        String lowerCase = text.strip().toLowerCase(Locale.ROOT);
        return fonts.stream().filter(font -> lowerCaseName(font).contains(lowerCase)).toList();
    }

    /** Tells whether the path is a file with one of the usual extensions. */
    static boolean isFont(Path path) {
        String name = lowerCaseName(path);
        return (name.endsWith(".ttf") || name.endsWith(".ttc") || name.endsWith(".otf") || name.endsWith(".otc"))
                && Files.isRegularFile(path);
    }

    private static String lowerCaseName(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT);
    }
}
