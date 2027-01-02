package com.zergatul.font.api;

import com.zergatul.font.ttf.ColorImage;
import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.DeferredGlyph;
import com.zergatul.font.ttf.DeferredLayer;
import com.zergatul.font.ttf.FallbackProvider;
import com.zergatul.font.ttf.FallbackStrategy;
import com.zergatul.font.ttf.FigureSpacing;
import com.zergatul.font.ttf.FigureStyle;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.FontInfo;
import com.zergatul.font.ttf.FontInstance;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.Hinting;
import com.zergatul.font.ttf.KerningMode;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.NamedInstance;
import com.zergatul.font.ttf.PixelBounds;
import com.zergatul.font.ttf.PlacedTextLine;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.SegmentedText;
import com.zergatul.font.ttf.SmallCaps;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import com.zergatul.font.ttf.VariationAxis;
import com.zergatul.font.ttf.VariationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Uses the library like an application, from another package. {@link FontData#text()} describes the glyphs. At 16
 * pixels per em, all of its units are pixels.
 */
class BitmapTextTest {

    private static final String ACCENT = "\u0301";
    private static final String GRIN = "\uD83D\uDE00";
    private static final int BLACK = 0xFF000000;
    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFF0000FF;

    private final FontFace face = face(FontData.text());
    private final ScaledFont font = new ScaledFont(face, 16);

    // Examples from docs/public-api.md

    @Test
    void writesALineToAFile(@TempDir Path directory) throws IOException {
        Path input = Files.write(directory.resolve("font.ttf"), FontData.text());
        Path output = directory.resolve("text.png");

        FontFace face = FontFile.open(input).face(0);
        ScaledFont font = new ScaledFont(face, 32);
        ColorImage image = font.layout("jbb fjb").toImage(0xFF202020);
        ImageIO.write(toBufferedImage(image), "png", output.toFile());

        BufferedImage read = ImageIO.read(output.toFile());
        assertEquals(image.width(), read.getWidth());
        assertEquals(image.height(), read.getHeight());
        assertArrayEquals(image.pixels(),
                read.getRGB(0, 0, read.getWidth(), read.getHeight(), null, 0, read.getWidth()));
        assertImage(image, -4, -24, 58, 32); // The advance is 2 * (3 + 4 + 6 + 4 + 4 + 6), including a ligature.
    }

    static BufferedImage toBufferedImage(ColorImage image) {
        // Empty text has no width, which BufferedImage does not accept.
        BufferedImage result = new BufferedImage(
                Math.max(image.width(), 1), Math.max(image.height(), 1), BufferedImage.TYPE_INT_ARGB);
        if (image.width() > 0 && image.height() > 0) {
            result.setRGB(0, 0, image.width(), image.height(), image.pixels(), 0, image.width());
        }
        return result;
    }

    static ColorImage paragraph(ScaledFont font, String text, int color) throws FontFormatException {
        List<PlacedTextLine> lines = new ArrayList<>();
        PixelBounds area = null;
        double baseline = 0;
        for (String part : text.replace("\t", "    ").split("\\R", -1)) { // lines cannot have control characters
            PlacedTextLine line = font.layout(part).place(0, baseline);
            lines.add(line);
            area = area == null ? line.bounds() : area.union(line.bounds());
            baseline += font.lineHeight(); // keep the fraction, so that rounding errors do not add up
        }
        ColorImage image = ColorImage.covering(area);
        for (PlacedTextLine line : lines) {
            line.drawTo(image, color);
        }
        return image;
    }

    @Test
    void stacksLinesOfAParagraph() throws FontFormatException {
        ColorImage image = paragraph(font, "b\r\n\nj\tb\n", BLUE);
        // Blank lines keep their height, also at the end. The last baseline is at 3 * 18.
        assertImage(image, -2, -12, 27, 12 + 54 + 4);
        ColorImage expected = ColorImage.covering(new PixelBounds(-2, -12, 25, 58));
        paint(expected, 1, -8, 5, 0, BLUE);
        paint(expected, -2, 30, 2, 39, BLUE);
        paint(expected, 20, 28, 24, 36, BLUE);
        assertArrayEquals(expected.pixels(), image.pixels());

        assertImage(paragraph(font, "", BLUE), 0, -12, 0, 16);
    }

    // Images and measurements

    @Test
    void imagesStartAtTheOrigin() throws FontFormatException {
        ColorImage image = font.layout("b").toImage(BLUE);
        assertImage(image, 0, -12, 6, 16);
        ColorImage expected = ColorImage.covering(new PixelBounds(0, -12, 6, 4));
        paint(expected, 1, -8, 5, 0, BLUE);
        assertArrayEquals(expected.pixels(), image.pixels());
        assertSame(image.pixels(), image.pixels());
    }

    @Test
    void overhangsAreNotCutOff() throws FontFormatException {
        ColorImage image = font.layout("jf").toImage(BLACK);
        assertImage(image, -2, -12, 14, 16); // The advance width is only 7.
        assertEquals(new PixelBounds(-2, -8, 12, 3), painted(image));

        PlacedTextLine placed = font.layout("jf").place(10.25, 20);
        assertEquals(new PixelBounds(10.25, 8, 17.25, 24), placed.logicalBounds());
        assertEquals(Optional.of(new PixelBounds(8.25, 12, 22.25, 23)), placed.colorInkBounds());
        assertEquals(new PixelBounds(8.25, 8, 22.25, 24), placed.bounds());
        ColorImage canvas = ColorImage.covering(new PixelBounds(0, 0, 40, 40));
        placed.drawTo(canvas, BLACK);
        assertEquals(new PixelBounds(8, 12, 23, 23), painted(canvas));

        // Above the line, whose height comes from a primary font that is half as large
        ScaledFont small = new ScaledFont(face(FontData.characters("h", 32)), 16);
        image = small.layout("f", TextOptions.DEFAULT.withFallback(List.of(face))).toImage(BLACK);
        assertImage(image, 0, -8, 9, 10);
    }

    @Test
    void blankTextStillHasTheHeightOfALine() throws FontFormatException {
        TextLine empty = font.layout("");
        assertEquals(0, empty.advanceWidth());
        assertImage(empty.toImage(BLACK), 0, -12, 0, 16);
        assertEquals(0, empty.toImage(BLACK).pixels().length);
        assertImage(font.layout(new SegmentedText(List.of()), TextOptions.DEFAULT).toImage(BLACK), 0, -12, 0, 16);

        TextLine spaces = font.layout("  ");
        assertEquals(8, spaces.advanceWidth());
        ColorImage image = spaces.toImage(BLACK);
        assertImage(image, 0, -12, 8, 16);
        assertArrayEquals(new int[8 * 16], image.pixels());
        for (TextLine line : List.of(empty, spaces)) {
            PlacedTextLine placed = line.place(3, 5);
            assertEquals(Optional.empty(), placed.colorInkBounds());
            assertEquals(placed.logicalBounds(), placed.bounds());
        }
    }

    @Test
    void measuresFontsInPixels() {
        ScaledFont half = new ScaledFont(face, 8);
        assertEquals(List.of(6.0, -2.0, 9.0, 8.0),
                List.of(half.ascender(), half.descender(), half.lineHeight(), half.pixelsPerEm()));
        assertSame(face, half.face());
        assertEquals(new ScaledFont(face, 8), half);
        assertNotEquals(font, half);
    }

    @Test
    void drawsOverWhatIsAlreadyThere() throws FontFormatException {
        ColorImage image = ColorImage.covering(new PixelBounds(2, -4, 4, 2)); // smaller than the text
        image.fill(BLUE);
        font.layout("b").place(0, 0).drawTo(image, 0x80FF0000);
        int mixed = 0xFF80007F;
        assertArrayEquals(new int[] {
                mixed, mixed, mixed, mixed, mixed, mixed, mixed, mixed, BLUE, BLUE, BLUE, BLUE }, image.pixels());
    }

    // Defaults and options

    @Test
    void usesKerningAndLigaturesByDefault() throws FontFormatException {
        assertEquals(10, font.layout("bb").advanceWidth());
        assertEquals(12, font.layout("bb", TextOptions.DEFAULT.withKerning(false)).advanceWidth());
        assertEquals(10, font.layout("bb", TextOptions.DEFAULT.withKerning(false).withKerning(true)).advanceWidth());

        assertEquals(6, font.layout("fj").advanceWidth());
        TextOptions separate = TextOptions.DEFAULT.withLigatures(false);
        assertEquals(7, font.layout("fj", separate).advanceWidth());
        assertEquals(6, font.layout("fj", separate.withLigatures(true)).advanceWidth());
    }

    @Test
    void letterSpacingSeparatesLigatures() throws FontFormatException {
        TextOptions options = TextOptions.DEFAULT.withLetterSpacing(0.5);
        assertEquals(7.5, font.layout("fj", options).advanceWidth());
        assertEquals(10.5, font.layout("bb", options).advanceWidth()); // in addition to the kerning
        assertEquals(9.5, font.layout("bb", options.withLetterSpacing(-0.5)).advanceWidth());
        assertEquals(6, font.layout("fj", options.withLetterSpacing(0)).advanceWidth());
        assertEquals(6, font.layout("fj").advanceWidth()); // The default options have not changed.
    }

    @Test
    void attachesAndStacksMarks() throws FontFormatException {
        TextLine line = font.layout("b" + ACCENT + ACCENT);
        assertEquals(6, line.advanceWidth());
        ColorImage image = line.toImage(BLACK);
        assertImage(image, 0, -13, 6, 17); // The second accent is above the ascender.
        ColorImage expected = ColorImage.covering(new PixelBounds(0, -13, 6, 4));
        paint(expected, 1, -8, 5, 0, BLACK);
        paint(expected, 1, -13, 4, -9, BLACK);
        assertArrayEquals(expected.pixels(), image.pixels());
    }

    @Test
    void drawsColorLayers() throws FontFormatException {
        ColorImage image = font.layout(GRIN).toImage(BLUE);
        assertImage(image, -2, -12, 14, 16);
        ColorImage expected = ColorImage.covering(new PixelBounds(-2, -12, 12, 4));
        paint(expected, 0, -8, 9, 0, RED);
        paint(expected, -2, -6, 2, 3, BLUE);
        assertArrayEquals(expected.pixels(), image.pixels());

        ColorImage text = font.layout(GRIN + "\uFE0E").toImage(BLUE);
        assertEquals(new PixelBounds(0, -10, 10, 0), painted(text));
        assertEquals(BLUE, colorAt(text, 5, -5));
    }

    @Test
    void positionsGlyphsInQuartersOfAPixel() throws FontFormatException {
        PixelBounds area = new PixelBounds(0, -8, 6, 0);
        ColorImage image = ColorImage.covering(area);
        font.layout("b").place(0.3, 0.4).drawTo(image, BLACK); // drawn at 0.25, 0
        assertArrayEquals(new int[] { 0, 0xBF000000, BLACK, BLACK, BLACK, 0x40000000 },
                Arrays.copyOf(image.pixels(), 6));
        assertEquals(new PixelBounds(1, -8, 6, 0), painted(image));

        ColorImage whole = ColorImage.covering(area);
        font.layout("b", TextOptions.DEFAULT.withSubpixelSteps(1)).place(0.3, 0.4).drawTo(whole, BLACK);
        assertArrayEquals(new int[] { 0, BLACK, BLACK, BLACK, BLACK, 0 }, Arrays.copyOf(whole.pixels(), 6));

        ColorImage fine = ColorImage.covering(area);
        font.layout("b", TextOptions.DEFAULT.withSubpixelSteps(8)).place(0.4, 0.4).drawTo(fine, BLACK);
        assertEquals(0x60000000, fine.pixels()[5]); // at 3 / 8
    }

    @Test
    void takesEightSamplesPerAxis() throws FontFormatException {
        ScaledFont smaller = new ScaledFont(face, 15); // The left edge of the box is at 15 / 16.
        assertEquals(0x20000000, colorAt(smaller.layout("b").toImage(BLACK), 0, -1));
        assertEquals(0, colorAt(smaller.layout("b", TextOptions.DEFAULT.withSamples(4)).toImage(BLACK), 0, -1));
        ColorImage aliased = smaller.layout("b", TextOptions.DEFAULT.withSamples(1)).toImage(BLACK);
        assertTrue(Arrays.stream(aliased.pixels()).allMatch(pixel -> pixel == 0 || pixel == BLACK));
    }

    // Fallback

    @Test
    void triesFallbackFontsInOrder() throws FontFormatException {
        FontFace small = face(FontData.characters("h", 32));
        FontFace tiny = face(FontData.characters("hzb", 64));
        List<FontFace> faces = new ArrayList<>(List.of(small, tiny));
        TextOptions options = TextOptions.DEFAULT.withFallback(faces);
        faces.clear(); // The options have a copy.
        assertEquals(3, font.layout("h", options).advanceWidth());
        assertEquals(1.5, font.layout("z", options).advanceWidth());
        assertEquals(6, font.layout("b", options).advanceWidth()); // The primary font comes first.
        assertEquals(1.5, font.layout("h", options.withFallback(List.of(tiny, small))).advanceWidth());

        ColorImage image = font.layout("bh", options).toImage(BLACK);
        assertImage(image, 0, -12, 9, 16); // The line metrics are those of the primary font.
        assertEquals(BLACK, colorAt(image, 7, -4));
        assertEquals(0, colorAt(image, 7, -5));
    }

    @Test
    void missingCharactersHaveTheGlyphOfThePrimaryFont() throws FontFormatException {
        TextOptions options = TextOptions.DEFAULT.withFallback(List.of(face(FontData.characters("h", 32))));
        for (TextLine line : List.of(font.layout("?"), font.layout("?", options), font.layout("h"),
                font.layout("h", options.withFallback(List.of())))) {
            assertEquals(5, line.advanceWidth());
            assertEquals(new PixelBounds(0, -8, 4, 0), painted(line.toImage(BLACK)));
        }
    }

    @Test
    void marksUseTheSameFallbackFontAsTheirLetter() throws FontFormatException {
        ScaledFont primary = new ScaledFont(face(FontData.characters("b", 16)), 16);
        FontFace marks = face(FontData.characters(ACCENT, 32));
        FontFace both = face(FontData.characters("b" + ACCENT, 64));
        TextOptions options = TextOptions.DEFAULT.withFallback(List.of(marks, both));
        assertEquals(6, primary.layout("b", options).advanceWidth());
        assertEquals(1.5, primary.layout("b" + ACCENT, options).advanceWidth());
        assertEquals(6, primary.layout("b" + ACCENT, options.withFallback(List.of(marks))).advanceWidth());
    }

    @Test
    void skipsUnusableFallbackFonts() throws FontFormatException {
        FontFace unusable = face(FontData.withoutMetrics("h"));
        FontFace small = face(FontData.characters("h", 32));
        assertEquals(3, font.layout("h", TextOptions.DEFAULT.withFallback(List.of(unusable, small))).advanceWidth());
        assertThrows(FontFormatException.class, () -> new ScaledFont(unusable, 16).layout("h"));
    }

    // Segments

    @Test
    void segmentsHaveTheirOwnColors() throws FontFormatException {
        SegmentedText text = new SegmentedText(List.of("b", "", "b" + GRIN));
        assertEquals("bb" + GRIN, text.text());
        assertEquals(List.of("b", "", "b" + GRIN), text.segments());
        assertEquals(1, text.start(2));

        TextLine line = font.layout(text, TextOptions.DEFAULT);
        assertEquals(font.layout(text.text()).advanceWidth(), line.advanceWidth()); // also with the same kerning
        PlacedTextLine placed = line.place(0, 0);
        ColorImage image = ColorImage.covering(placed.bounds());
        int[] colors = { GREEN, BLACK, BLUE };
        placed.drawTo(image, segment -> colors[segment]);
        ColorImage expected = ColorImage.covering(new PixelBounds(0, -12, 22, 4));
        paint(expected, 1, -8, 5, 0, GREEN);
        paint(expected, 5, -8, 9, 0, BLUE);
        paint(expected, 10, -8, 19, 0, RED); // the color of the font
        paint(expected, 8, -6, 12, 3, BLUE);
        assertImage(image, 0, -12, 22, 16);
        assertArrayEquals(expected.pixels(), image.pixels());

        // One color for all segments is the same as the image of the line.
        ColorImage single = ColorImage.covering(placed.bounds());
        placed.drawTo(single, BLUE);
        assertArrayEquals(line.toImage(BLUE).pixels(), single.pixels());
    }

    @Test
    void ligaturesDoNotCrossSegments() throws FontFormatException {
        assertEquals(6, font.layout(SegmentedText.of("fj"), TextOptions.DEFAULT).advanceWidth());
        assertEquals(7, font.layout(new SegmentedText(List.of("f", "j")), TextOptions.DEFAULT).advanceWidth());
    }

    // Files

    @Test
    void readsCollections() throws FontFormatException {
        FontFile file = FontFile.parse(FontData.collection("h", 32));
        assertEquals(2, file.faceCount());
        assertEquals(6, new ScaledFont(file.face(0), 16).layout("b").advanceWidth());
        assertEquals(3, new ScaledFont(file.face(1), 16).layout("h").advanceWidth());
        assertEquals(Optional.of("Test"), file.face(1).fullName());
        assertThrows(IndexOutOfBoundsException.class, () -> file.face(2));
        assertThrows(IndexOutOfBoundsException.class, () -> file.face(-1));
    }

    @Test
    void parsedDataCanChange() throws FontFormatException {
        byte[] data = FontData.text();
        FontFile file = FontFile.parse(data);
        Arrays.fill(data, (byte) 0);
        assertEquals(6, new ScaledFont(file.face(0), 16).layout("b").advanceWidth());
    }

    // Errors

    @Test
    void reportsUnusableFiles(@TempDir Path directory) throws IOException {
        assertThrows(NoSuchFileException.class, () -> FontFile.open(directory.resolve("missing.ttf")));
        assertThrows(FontFormatException.class, () -> FontFile.parse(new byte[0]));
        FontFile text = FontFile.open(Files.writeString(directory.resolve("text.ttf"), "This is not a font."));
        assertThrows(FontFormatException.class, () -> text.face(0));
        assertThrows(FontFormatException.class, () -> font.layout("bx")); // malformed glyph
    }

    @ParameterizedTest
    @ValueSource(strings = { "a\nb", "a\tb", "\r", "\u0085", "\u2028", "\u2029" })
    void rejectsTextWithSeveralLines(String text) {
        assertThrows(IllegalArgumentException.class, () -> font.layout(text));
    }

    @Test
    void rejectsUnusableArguments() throws FontFormatException {
        TextOptions options = TextOptions.DEFAULT;
        for (int number : new int[] { -1, 0, 65 }) {
            assertThrows(IllegalArgumentException.class, () -> options.withSubpixelSteps(number));
            assertThrows(IllegalArgumentException.class, () -> options.withSamples(number));
        }
        assertThrows(IllegalArgumentException.class, () -> options.withLetterSpacing(Double.NaN));
        assertThrows(NullPointerException.class, () -> options.withFallback(null));
        assertThrows(NullPointerException.class, () -> options.withFallback(Arrays.asList(face, null)));
        for (double size : new double[] { 0, -1, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThrows(IllegalArgumentException.class, () -> new ScaledFont(face, size));
        }

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new SegmentedText(List.of("bb", ACCENT)));
        assertTrue(e.getMessage().contains("index 2"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> new PixelBounds(0, 0, Double.NaN, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColorImage.covering(new PixelBounds(0, 0, 1 << 14, 1 << 13)));

        TextLine line = font.layout("");
        assertThrows(IllegalArgumentException.class, () -> line.place(0, 1e10));
        assertThrows(NullPointerException.class, () -> line.place(0, 0).drawTo(null, BLACK));
        assertThrows(NullPointerException.class,
                () -> line.place(0, 0).drawTo(line.toImage(BLACK), (IntUnaryOperator) null));
        assertThrows(NullPointerException.class, () -> font.layout((String) null));
        assertThrows(NullPointerException.class, () -> font.layout("", null));
    }

    @Test
    void rejectsReversedEdgesBeforeRoundingToPixels() {
        assertThrows(IllegalArgumentException.class, () -> new PixelBounds(0.75, 0, 0.25, 1));
        assertThrows(IllegalArgumentException.class, () -> new PixelBounds(0, -0.25, 1, -0.75));
        PixelBounds point = new PixelBounds(-1, 2, -1, 2);
        assertEquals(point, point.union(point));
        assertEquals(0, ColorImage.covering(point).pixels().length);
    }

    /** A public method is of no use if its types are not public. The compiler does not check this. */
    @Test
    void publicMethodsOnlyUsePublicTypes() {
        for (Class<?> type : List.of(ColorImage.class, CoverageMask.class, DeferredGlyph.class, DeferredLayer.class,
                FallbackProvider.class, FallbackStrategy.class, FigureSpacing.class, FigureStyle.class, FontFace.class,
                FontFile.class, FontFormatException.class, FontInfo.class, FontInstance.class, GlyphKey.class, GlyphRequest.class,
                Hinting.class, KerningMode.class, LayoutCache.class, NamedInstance.class, PixelBounds.class,
                PlacedTextLine.class, ScaledFont.class, SegmentedText.class, SmallCaps.class, TextLine.class,
                TextOptions.class, VariationAxis.class, VariationSettings.class)) {
            assertTrue(Modifier.isPublic(type.getModifiers()), type.getName());
            for (Method method : type.getMethods()) {
                assertTrue(Modifier.isPublic(method.getReturnType().getModifiers()), method.toString());
                assertPublic(method.getParameterTypes(), method);
            }
            for (Constructor<?> constructor : type.getConstructors()) {
                assertPublic(constructor.getParameterTypes(), constructor);
            }
        }
    }

    /** Nothing internal is public by accident, such as normalized coordinates or IDs of the font. */
    @Test
    void fontTypesOnlyHaveTheIntendedMethods() {
        assertMethods(FontFile.class, 0, "face", "faceCount", "inspect", "open", "parse");
        assertMethods(FontInfo.class, 1, "alternativeFullNames", "equals", "faceIndex", "family", "fullName",
                "hashCode", "monospace", "style", "toString");
        assertMethods(FontFace.class, 0, "axes", "fullName", "instance", "namedInstance", "namedInstances",
                "paletteCount");
        assertMethods(FontInstance.class, 0, "face");
        assertMethods(NamedInstance.class, 0, "equals", "hashCode", "name", "postScriptName", "toString", "values");
        assertMethods(VariationAxis.class, 0, "defaultValue", "equals", "hashCode", "hidden", "maxValue", "minValue",
                "name", "tag", "toString");
        assertMethods(VariationSettings.class, 1, "equals", "hashCode", "toString", "values", "with");
        assertMethods(FallbackProvider.class, 0, "candidates", "instance");
        for (Class<?> type : List.of(FallbackStrategy.class, FigureSpacing.class, FigureStyle.class, Hinting.class,
                KerningMode.class, SmallCaps.class)) {
            assertMethods(type, 0, "valueOf", "values");
        }
        assertMethods(LayoutCache.class, 3, "clear", "remove");
        assertMethods(ScaledFont.class, 2, "ascender", "descender", "equals", "face", "forPixelHeight", "hashCode",
                "instance", "layout", "layout", "layout", "layout", "layout", "lineHeight", "pixelsPerEm", "toString");
        assertMethods(TextOptions.class, 0, "withFallback", "withFallbackProvider", "withFallbackStrategy",
                "withFigureSpacing", "withFigureStyle", "withHinting", "withKerning", "withKerning",
                "withLetterSpacing", "withLigatures", "withPalette", "withSamples", "withScript", "withScript",
                "withSmallCaps", "withSubpixelSteps");
    }

    private static void assertMethods(Class<?> type, int constructors, String... names) {
        assertEquals(List.of(names), Arrays.stream(type.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()) && !method.isSynthetic())
                .map(Method::getName).sorted().toList());
        assertEquals(constructors, type.getConstructors().length, type.getName());
    }

    private static void assertPublic(Class<?>[] types, Object member) {
        assertTrue(Arrays.stream(types).allMatch(type -> Modifier.isPublic(type.getModifiers())), member.toString());
    }

    // Helpers

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    private static void assertImage(ColorImage image, int left, int top, int width, int height) {
        assertEquals(List.of(left, top, width, height),
                List.of(image.left(), image.top(), image.width(), image.height()));
        assertEquals(width * height, image.pixels().length);
    }

    private static int colorAt(ColorImage image, int x, int y) {
        return image.pixels()[(y - image.top()) * image.width() + x - image.left()];
    }

    /** Replaces the pixels of a box, which is given in the coordinates of the canvas. */
    private static void paint(ColorImage image, int left, int top, int right, int bottom, int color) {
        for (int y = top; y < bottom; y++) {
            int row = (y - image.top()) * image.width() - image.left();
            Arrays.fill(image.pixels(), row + left, row + right, color);
        }
    }

    /** Returns the smallest box around all pixels that are not transparent. */
    private static PixelBounds painted(ColorImage image) {
        PixelBounds area = null;
        for (int y = image.top(); y < image.top() + image.height(); y++) {
            for (int x = image.left(); x < image.left() + image.width(); x++) {
                if (colorAt(image, x, y) != 0) {
                    PixelBounds pixel = new PixelBounds(x, y, x + 1, y + 1);
                    area = area == null ? pixel : area.union(pixel);
                }
            }
        }
        return area;
    }
}
