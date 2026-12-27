package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InstalledFontsTest {

    @Test
    void findsDirectoriesFromTheEnvironment() {
        Map<String, String> environment = Map.of("SystemRoot", "windows", "LOCALAPPDATA", "local");
        assertEquals(
                List.of(Path.of("windows", "Fonts"), Path.of("local", "Microsoft", "Windows", "Fonts")),
                InstalledFonts.directories(environment::get));
        assertEquals(List.of(), InstalledFonts.directories(_ -> null));
    }

    @Test
    void listsFontFilesOfAllDirectories(@TempDir Path root) throws IOException {
        Path system = Files.createDirectory(root.resolve("system"));
        Path user = Files.createDirectory(root.resolve("user"));
        Path beta = Files.createFile(system.resolve("beta.ttf"));
        Path gamma = Files.createFile(system.resolve("Gamma.TTF"));
        Path alpha = Files.createFile(user.resolve("Alpha.ttf"));
        Path collection = Files.createFile(system.resolve("collection.TtC"));
        Path openType = Files.createFile(user.resolve("OpenType.OTF"));
        Path mixed = Files.createFile(system.resolve("mixed.otc"));
        Files.createFile(system.resolve("unsupported.woff"));
        Files.createDirectory(system.resolve("directory.ttf"));

        List<Path> fonts = InstalledFonts.list(List.of(system, root.resolve("missing"), user));
        assertEquals(List.of(alpha, beta, collection, gamma, mixed, openType), fonts);
        assertEquals(List.of(gamma), InstalledFonts.filter(fonts, " gam"));
        assertEquals(fonts, InstalledFonts.filter(fonts, ""));
    }

    @Test
    void prefersCommonFonts() {
        Path other = Path.of("aaa.ttf");
        Path arial = Path.of("Arial.ttf");
        assertEquals(Optional.of(arial), InstalledFonts.preferred(List.of(other, arial)));
        assertEquals(Optional.of(other), InstalledFonts.preferred(List.of(other)));
        assertEquals(Optional.empty(), InstalledFonts.preferred(List.of()));
    }
}
