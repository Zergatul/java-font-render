package com.zergatul.font.api;

import com.zergatul.font.ttf.ColorImage;
import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.FontInstance;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.NamedInstance;
import com.zergatul.font.ttf.ObjectGraph;
import com.zergatul.font.ttf.PixelBounds;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import com.zergatul.font.ttf.VariationAxis;
import com.zergatul.font.ttf.VariationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Variable fonts, only with the public API. {@link FontData#variable} describes the glyphs. At 100 pixels per em, ten
 * units are a pixel.
 */
class VariableFontTest {

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final TextOptions SEPARATE = TextOptions.DEFAULT.withLigatures(false);
    private static final String ACCENT = "\u0301";
    private static final int BLACK = 0xFF000000;
    private static final int SIZE = 100;

    private final FontFace face = face(FontData.variable("abc"));

    // Examples from docs/public-api.md

    static ColorImage semiBold(Path path, String text) throws IOException {
        FontFace face = FontFile.open(path).face(0);
        for (VariationAxis axis : face.axes()) { // empty if the font is not variable
            System.out.println(axis.name().orElse(axis.tag()) + ": " + axis.minValue() + " to " + axis.maxValue());
        }
        FontInstance instance = face.instance(VariationSettings.DEFAULT.with("wght", 600));
        return new ScaledFont(instance, 32).layout(text).toImage(0xFF202020);
    }

    static FontInstance named(FontFace face, String name) throws FontFormatException {
        List<NamedInstance> instances = face.namedInstances();
        for (int i = 0; i < instances.size(); i++) {
            if (instances.get(i).name().equals(Optional.of(name))) {
                return face.namedInstance(i);
            }
        }
        return face.instance(VariationSettings.DEFAULT);
    }

    @Test
    void drawsTheExamples(@TempDir Path directory) throws IOException {
        Path variable = Files.write(directory.resolve("variable.ttf"), FontData.variable("abc"));
        assertEquals(21, semiBold(variable, "a").width()); // 32 * 0.64 = 20.48
        assertEquals(20, new ScaledFont(face, 32).layout("a").toImage(BLACK).width()); // 19.2
        Path fixed = Files.write(directory.resolve("fixed.ttf"), FontData.text());
        assertEquals(12, semiBold(fixed, "b").width());

        assertEquals(70, layOut(named(face, "Bold"), "a").advanceWidth(), 1e-9);
        for (String name : List.of("Regular", "Black")) {
            assertSame(new ScaledFont(face, SIZE).instance(), named(face, name));
        }
    }

    // Axes and named instances

    @Test
    void describesAxes() {
        List<VariationAxis> axes = face(FontData.severalAxes()).axes();
        assertEquals(List.of("wght", "wdth", "AXIS", "AXIS"), axes.stream().map(VariationAxis::tag).toList());
        VariationAxis weight = axes.getFirst();
        assertEquals(List.of(100.0, 400.0, 900.0),
                List.of(weight.minValue(), weight.defaultValue(), weight.maxValue()));
        assertEquals(Optional.of("Weight"), weight.name());
        assertEquals(Optional.empty(), axes.get(1).name());
        assertEquals(List.of(false, true, false, false), axes.stream().map(VariationAxis::hidden).toList());
        assertThrows(UnsupportedOperationException.class, axes::clear);
    }

    @Test
    void describesNamedInstances() {
        List<NamedInstance> named = face.namedInstances();
        assertEquals(List.of(Optional.of("Bold"), Optional.empty(), Optional.of("Regular")),
                named.stream().map(NamedInstance::name).toList());
        assertEquals(List.of(Optional.of("Test-Bold"), Optional.empty(), Optional.empty()),
                named.stream().map(NamedInstance::postScriptName).toList());
        assertEquals(List.of(List.of(900.0), List.of(2000.0), List.of(400.0)),
                named.stream().map(NamedInstance::values).toList()); // also out of range
        assertThrows(UnsupportedOperationException.class, named::clear);
        assertThrows(UnsupportedOperationException.class, () -> named.getFirst().values().clear());
    }

    @Test
    void selectsNamedInstances() throws FontFormatException {
        FontInstance bold = face.namedInstance(0);
        assertSame(face, bold.face());
        assertSameLine(layOut(face.instance(BOLD), "aa"), layOut(bold, "aa"));
        assertSameLine(layOut(bold, "aa"), layOut(face.namedInstance(1), "aa")); // limited to the range
        assertSame(new ScaledFont(face, SIZE).instance(), face.namedInstance(2));
        for (int index : new int[] { -1, 3 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> face.namedInstance(index));
        }
    }

    /** Settings have only one value for each tag, but named instances one for each axis. */
    @Test
    void axesCanHaveTheSameTag() throws FontFormatException {
        FontFace several = face(FontData.severalAxes());
        GlyphKey named = keys(layOut(several.namedInstance(0), "b")).getFirst();
        assertEquals(List.of(400.0, 100.0, 1.0, -1.0), several.namedInstances().getFirst().values());
        for (double value : new double[] { -1, 0, 1 }) {
            assertNotEquals(named, keys(layOut(
                    several.instance(VariationSettings.DEFAULT.with("AXIS", value)), "b")).getFirst());
        }
    }

    // Settings

    @Test
    void settingsAreValues() {
        VariationSettings settings = VariationSettings.DEFAULT.with("wght", 600).with("wdth", 87.5);
        assertEquals(Map.of("wght", 600.0, "wdth", 87.5), settings.values());
        assertEquals(new VariationSettings(Map.of("wdth", 87.5, "wght", 600.0)), settings);
        assertEquals(650, settings.with("wght", 650).values().get("wght"));
        assertEquals(600, settings.values().get("wght"));
        assertEquals(Map.of(), VariationSettings.DEFAULT.values());
        assertThrows(UnsupportedOperationException.class, () -> settings.values().clear());
        Map<String, Double> values = new HashMap<>(Map.of("wght", 0.1));
        VariationSettings copy = new VariationSettings(values);
        values.clear();
        assertEquals(6554 / 65536.0, copy.values().get("wght")); // rounded as the specification requires

        for (String tag : List.of("", "wgh", "weight", "wgh\n", "wgh\u00e4")) {
            assertThrows(IllegalArgumentException.class, () -> VariationSettings.DEFAULT.with(tag, 1));
        }
        for (double value : new double[] { Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThrows(IllegalArgumentException.class, () -> VariationSettings.DEFAULT.with("wght", value));
        }
        assertThrows(NullPointerException.class, () -> VariationSettings.DEFAULT.with(null, 1));
        assertThrows(NullPointerException.class, () -> new VariationSettings(null));
    }

    @Test
    void ignoresUnknownAxesAndLimitsValues() throws FontFormatException {
        FontInstance standard = new ScaledFont(face, SIZE).instance();
        assertSame(standard, face.instance(VariationSettings.DEFAULT));
        assertSame(standard, face.instance(VariationSettings.DEFAULT.with("wght", 400)));
        assertSame(standard, face.instance(VariationSettings.DEFAULT.with("WGHT", 900).with("wdth", 50)));
        assertSameLine(layOut(face.instance(BOLD), "aa"),
                layOut(face.instance(BOLD.with("wght", 1e9).with("wdth", 50)), "aa"));
        assertThrows(NullPointerException.class, () -> face.instance(null));
    }

    @Test
    void otherFontsIgnoreAllSettings() throws FontFormatException {
        FontFace fixed = face(FontData.text());
        assertEquals(List.of(), fixed.axes());
        assertEquals(List.of(), fixed.namedInstances());
        ScaledFont font = new ScaledFont(fixed, 16);
        assertSame(fixed, font.instance().face());
        assertSame(font.instance(), fixed.instance(BOLD));
        assertEquals(font, new ScaledFont(fixed.instance(BOLD), 16));
        assertThrows(IndexOutOfBoundsException.class, () -> fixed.namedInstance(0));
        assertThrows(NullPointerException.class, () -> fixed.instance(null));
    }

    // Lines

    @Test
    void metricsFollowTheInstance() throws FontFormatException {
        FontInstance bold = face.instance(BOLD);
        TextLine line = layOut(bold, "ab");
        assertSame(bold, line.font().instance());
        assertSame(face, line.font().face());
        assertEquals(70 - 4 + 54, line.advanceWidth(), 1e-9);
        assertEquals(60 - 5 + 60, new ScaledFont(face, SIZE).layout("ab", SEPARATE).advanceWidth(), 1e-9);
        assertEquals(80, new ScaledFont(bold, SIZE).layout("ab").advanceWidth(), 1e-9); // a ligature
        assertEquals(65, layOut(face.instance(BOLD.with("wght", 650)), "a").advanceWidth(), 1e-9);

        assertBounds(0, -20, 66 + 30, 0, line);
        assertBounds(0, -20, 55 + 30, 0, new ScaledFont(face, SIZE).layout("ab", SEPARATE));
        assertBounds(0, -20, 20, 0, layOut(bold, "a" + ACCENT)); // the box is wider than its mark
        assertBounds(0, -20, 11, 0, new ScaledFont(face, SIZE).layout("a" + ACCENT));

        ScaledFont font = new ScaledFont(bold, SIZE);
        ScaledFont standard = new ScaledFont(face, SIZE);
        assertEquals(List.of(standard.ascender(), standard.descender(), standard.lineHeight()),
                List.of(font.ascender(), font.descender(), font.lineHeight()));
    }

    @Test
    void imagesAndMasksShowTheInstance() throws FontFormatException {
        for (FontFace face : List.of(face, face(FontData.variableTrueType()))) {
            TextLine standard = new ScaledFont(face, SIZE).layout("a b", SEPARATE);
            TextLine bold = layOut(face.instance(BOLD), "a b");
            for (TextLine line : List.of(standard, bold)) {
                ColorImage image = line.toImage(BLACK);
                int[] pixels = new int[image.pixels().length]; // The glyphs do not overlap.
                line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> {
                    CoverageMask mask = layer.request().rasterize();
                    for (int i = 0; i < mask.coverage().length; i++) {
                        int x = layer.x() + mask.left() + i % mask.width() - image.left();
                        int y = layer.y() + mask.top() + i / mask.width() - image.top();
                        pixels[y * image.width() + x] += Byte.toUnsignedInt(mask.coverage()[i]) << 24;
                    }
                }));
                assertArrayEquals(image.pixels(), pixels);
            }
            assertTrue(area(bold) > area(standard) + 100);
        }
        assertEquals(20 * 20, area(layOut(face.instance(BOLD), "a")));
    }

    private static long area(TextLine line) throws FontFormatException {
        int[] pixels = line.toImage(BLACK).pixels();
        return Math.round(Arrays.stream(pixels).mapToDouble(pixel -> (pixel >>> 24) / 255.0).sum());
    }

    @Test
    void sizesOfAnInstance() throws FontFormatException {
        FontInstance bold = face.instance(BOLD);
        assertEquals(new ScaledFont(bold, 12), new ScaledFont(bold, 12));
        assertNotEquals(new ScaledFont(bold, 12), new ScaledFont(face, 12));
        assertNotEquals(new ScaledFont(bold, 12), new ScaledFont(face.instance(BOLD), 12)); // another object
        assertEquals(7, new ScaledFont(bold, 10).layout("a").advanceWidth(), 1e-9);
        for (double size : new double[] { 0, -1, Double.NaN }) {
            assertThrows(IllegalArgumentException.class, () -> new ScaledFont(bold, size));
        }
        assertThrows(NullPointerException.class, () -> new ScaledFont((FontInstance) null, 12));
    }

    // Keys and caches

    @Test
    void keysDependOnTheSettings() throws FontFormatException {
        List<GlyphKey> bold = keys(layOut(face.instance(BOLD), "ab"));
        assertEquals(bold, keys(layOut(face.instance(BOLD), "ab"))); // a separate object
        List<GlyphKey> standard = keys(new ScaledFont(face, SIZE).layout("ab", SEPARATE));
        List<GlyphKey> medium = keys(layOut(face.instance(BOLD.with("wght", 650)), "ab"));
        for (int i = 0; i < 2; i++) {
            assertNotEquals(bold.get(i), standard.get(i));
            assertNotEquals(bold.get(i), medium.get(i));
            assertTrue(bold.get(i).isFrom(face) && standard.get(i).isFrom(face));
            assertFalse(bold.get(i).isFrom(face(FontData.variable("abc"))));
        }
    }

    /** All instances of a face use the same cache at once. */
    @Test
    void cachesSeparateInstances() throws FontFormatException {
        FontFace trueType = face(FontData.variableTrueType());
        for (LayoutCache cache : List.of(new LayoutCache(), new LayoutCache(0, 0), new LayoutCache(1, 1500))) {
            for (int round = 0; round < 3; round++) {
                for (double weight : new double[] { 400, 900, 650, 900, 100 }) {
                    for (FontFace face : List.of(face, trueType)) {
                        FontInstance instance = face.instance(BOLD.with("wght", weight)); // a new one each time
                        for (String text : List.of("ab", "ba" + ACCENT + "a")) {
                            ScaledFont font = new ScaledFont(instance, 40);
                            assertSameLine(font.layout(text), font.layout(text, TextOptions.DEFAULT, cache));
                        }
                    }
                }
            }
        }
    }

    @Test
    void cachesForgetAllInstancesOfAFace() throws FontFormatException {
        LayoutCache cache = new LayoutCache();
        FontInstance bold = face.instance(BOLD);
        TextLine line = new ScaledFont(bold, SIZE).layout("ab", TextOptions.DEFAULT, cache);
        new ScaledFont(face, SIZE).layout("ab", TextOptions.DEFAULT, cache);
        Set<Object> kept = ObjectGraph.reachable(cache);
        assertTrue(kept.contains(face));
        assertFalse(kept.contains(bold));
        cache.remove(face);
        assertFalse(ObjectGraph.reachable(cache).contains(face));
        assertSameLine(new ScaledFont(bold, SIZE).layout("ab"), line);
    }

    @Test
    void requestsDoNotReferToInstances() throws FontFormatException {
        for (FontFace face : List.of(face, face(FontData.variableTrueType()))) {
            FontInstance bold = face.instance(BOLD);
            LayoutCache cache = new LayoutCache();
            for (int round = 0; round < 2; round++) {
                TextLine line = new ScaledFont(bold, SIZE).layout("a" + ACCENT + "b", TextOptions.DEFAULT, cache);
                List<Object> kept = new ArrayList<>();
                line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> {
                    GlyphRequest request = layer.request();
                    kept.addAll(List.of(request, request.key(), request.rasterize()));
                }));
                assertFalse(kept.isEmpty());
                Set<String> ofFonts =
                        Set.of("FontFace", "FontInstance", "FontReader", "GvarTable", "GvarMetrics", "Cff2Table");
                for (Object object : ObjectGraph.reachable(kept)) {
                    assertFalse(object.getClass().isHidden());
                    assertFalse(ofFonts.contains(object.getClass().getSimpleName()), object.toString());
                }
                assertTrue(ObjectGraph.reachable(line).contains(bold));
            }
        }
    }

    // Malformed fonts

    /** They only cannot be used at other settings. */
    @ParameterizedTest
    @ValueSource(strings = { "fvar", "avar", "gvar" })
    void malformedTablesKeepTheDefaultSettings(String tag) throws FontFormatException {
        FontFace broken = face(FontData.withMalformed(tag));
        FontInstance standard = new ScaledFont(broken, SIZE).instance();
        assertEquals(new ScaledFont(face(FontData.variableTrueType()), SIZE).layout("ab").advanceWidth(),
                new ScaledFont(broken, SIZE).layout("ab").advanceWidth());
        assertEquals(tag.equals("fvar") ? 0 : 1, broken.axes().size());
        assertSame(standard, broken.instance(VariationSettings.DEFAULT));
        assertThrows(FontFormatException.class, () -> broken.instance(BOLD));
        VariationSettings unknown = VariationSettings.DEFAULT.with("wdth", 50);
        if (tag.equals("fvar")) { // Whether the font has this axis is not known.
            assertThrows(FontFormatException.class, () -> broken.instance(unknown));
        } else {
            assertSame(standard, broken.instance(unknown));
            assertSame(standard, broken.instance(BOLD.with("wght", 400)));
        }
    }

    @Test
    void metricsWithoutVariationsStayAsTheyAre() throws FontFormatException {
        FontFace partial = face(FontData.withMalformed("HVAR")); // The advance widths come from the outlines instead.
        assertEquals(layOut(face(FontData.variableTrueType()).instance(BOLD), "ab").advanceWidth(),
                layOut(partial.instance(BOLD), "ab").advanceWidth());
        FontFace fixed = face(FontData.severalAxes());
        TextLine line = layOut(fixed.instance(BOLD), "b");
        assertEquals(new ScaledFont(fixed, SIZE).layout("b").advanceWidth(), line.advanceWidth());
        assertArrayEquals(new ScaledFont(fixed, SIZE).layout("b").toImage(BLACK).pixels(),
                line.toImage(BLACK).pixels());
    }

    @Test
    void glyphsCanBeMalformedAtSomeSettings() throws FontFormatException {
        ScaledFont bold = new ScaledFont(face.instance(BOLD), SIZE);
        assertEquals(60, new ScaledFont(face, SIZE).layout("c").advanceWidth(), 1e-9);
        assertThrows(FontFormatException.class, () -> bold.layout("ac"));
        assertEquals(70, bold.layout("a").advanceWidth(), 1e-9);
    }

    // Helpers

    private static TextLine layOut(FontInstance instance, String text) throws FontFormatException {
        return new ScaledFont(instance, SIZE).layout(text, SEPARATE);
    }

    private static List<GlyphKey> keys(TextLine line) throws FontFormatException {
        List<GlyphKey> keys = new ArrayList<>();
        line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> keys.add(layer.key())));
        return keys;
    }

    private static void assertSameLine(TextLine expected, TextLine actual) throws FontFormatException {
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertEquals(keys(expected), keys(actual));
        assertEquals(expected.place(0.4, 0).bounds(), actual.place(0.4, 0).bounds());
        assertArrayEquals(expected.toImage(BLACK).pixels(), actual.toImage(BLACK).pixels());
    }

    private static void assertBounds(double left, double top, double right, double bottom, TextLine line)
            throws FontFormatException {
        PixelBounds bounds = line.place(0, 0).colorInkBounds().orElseThrow();
        assertArrayEquals(new double[] { left, top, right, bottom },
                new double[] { bounds.left(), bounds.top(), bounds.right(), bounds.bottom() }, 1e-9);
    }

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
