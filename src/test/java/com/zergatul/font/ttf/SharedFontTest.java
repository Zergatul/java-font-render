package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reasons why several threads can share fonts and lines. Unlike a test with threads, this does not depend on their
 * timing.
 */
class SharedFontTest {

    private static final TextOptions OPTIONS = TextOptions.DEFAULT;

    /**
     * Fields that can change, and why this is not a problem. The position of a reader is checked below, and the result
     * of a color glyph is volatile.
     */
    private static final Set<String> CHANGING = Set.of("FontReader.position", "ColorGlyph.isChecked");

    @Test
    void nothingInFontsAndLinesChanges() throws FontFormatException {
        VariationSettings medium = VariationSettings.DEFAULT.with("wght", 650);
        for (byte[] data : List.of(FontData.text(), FontData.variable("abc"), FontData.variableTrueType())) {
            assertNothingChanges(FontFile.parse(data), VariationSettings.DEFAULT);
            assertNothingChanges(FontFile.parse(data), medium);
        }
        assertTrue(Modifier.isVolatile(assertDoesNotThrow(
                () -> ColorGlyph.class.getDeclaredField("isChecked")).getModifiers()));
    }

    private static void assertNothingChanges(FontFile file, VariationSettings settings) throws FontFormatException {
        ScaledFont font = new ScaledFont(file.face(0).instance(settings), 17);
        TextOptions options = OPTIONS.withFallback(List.of(FontFile.parse(FontData.characters("h", 32)).face(0)));
        TextLine line = font.layout("bbfj abca\u0301h\uD83D\uDE00", options);
        Set<Object> shared = ObjectGraph.reachable(file, font, options, line);
        Map<FontReader, Integer> positions = positions(shared);
        assertFalse(positions.isEmpty());

        use(file, line, options);
        line.toImage(0); // also fills the map of the line
        assertEquals(positions, positions(shared));
        for (Object object : ObjectGraph.reachable(file, font, options, line)) {
            for (Field field : ObjectGraph.fields(object.getClass())) {
                String name = field.getDeclaringClass().getSimpleName() + "." + field.getName();
                assertTrue(Modifier.isFinal(field.getModifiers()) || CHANGING.contains(name), field.toString());
            }
            if (object instanceof Map<?, ?> map && !(map instanceof ConcurrentHashMap<?, ?>)) {
                assertThrows(UnsupportedOperationException.class, map::clear);
            }
            if (object instanceof List<?> list && !list.isEmpty()) {
                assertThrows(UnsupportedOperationException.class, list::clear);
            }
        }
    }

    /** Reads everything that lines need from the fonts. */
    private static void use(FontFile file, TextLine line, TextOptions options) throws FontFormatException {
        file.face(file.faceCount() - 1);
        LayoutCache cache = new LayoutCache();
        for (String text : List.of("bbfj ", "abca\u0301b\u0301\u0301", "h?\uD83D\uDE00\uD83D\uDE00\uFE0E")) {
            line.font().layout(text, options);
            line.font().layout(text, options, cache).toImage(0);
        }
        for (int pass = 0; pass < 2; pass++) {
            line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> layer.request().rasterize()));
        }
    }

    private static Map<FontReader, Integer> positions(Set<Object> objects) {
        Map<FontReader, Integer> positions = new HashMap<>();
        for (Object object : objects) {
            if (object instanceof FontReader reader) {
                positions.put(reader, reader.position());
            }
        }
        return positions;
    }

    /** Lines must not keep anything of the cache, which another thread could be using. */
    @Test
    void linesShareOnlyOutlinesWithTheCache() throws FontFormatException {
        LayoutCache cache = new LayoutCache();
        ScaledFont font = new ScaledFont(FontFile.parse(FontData.text()).face(0), 17);
        TextLine line = font.layout("bbfj\uD83D\uDE00", OPTIONS, cache);
        line.toImage(0);
        Set<Object> ofLine = ObjectGraph.reachable(line);
        ofLine.removeAll(ObjectGraph.reachable(font, OPTIONS, line.glyphs().stream()
                .map(TextLine.LineGlyph::outline).toList()));
        Set<Object> common = ObjectGraph.reachable(cache);
        common.retainAll(ofLine);
        assertTrue(common.isEmpty(), common.toString());
    }
}
