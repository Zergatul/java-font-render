package com.zergatul.font.api;

import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.FontInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Listing fonts without loading them, only with the public API. */
class FindFontTest {

    // Example from docs/public-api.md

    static Optional<FontFace> find(List<Path> files, String name) throws IOException {
        for (Path path : files) {
            List<FontInfo> faces;
            try {
                faces = FontFile.inspect(path);
            } catch (FontFormatException e) {
                continue; // not a font, or damaged
            }
            for (FontInfo info : faces) {
                if (info.fullName().equals(Optional.of(name)) || info.alternativeFullNames().contains(name)) {
                    return Optional.of(FontFile.open(path).face(info.faceIndex()));
                }
            }
        }
        return Optional.empty();
    }

    @Test
    void findsFontByName(@TempDir Path temp) throws IOException {
        List<Path> files = List.of(
                Files.writeString(temp.resolve("text.ttf"), "This is not a font"),
                Files.write(temp.resolve("unnamed.ttc"), FontData.collection("b", 16)),
                Files.write(temp.resolve("named.ttf"), FontData.variable("abc")));
        assertEquals(List.of(new FontInfo(
                0, Optional.of("Test"), List.of(), Optional.empty(), Optional.of("Regular"), false)),
                FontFile.inspect(files.get(2)));
        assertEquals(2, FontFile.inspect(files.get(1)).size());
        assertEquals(Optional.of("Test"), find(files, "Test").orElseThrow().fullName());
        assertEquals(Optional.empty(), find(files, "Other"));
    }
}
