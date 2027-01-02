package com.zergatul.font.api;

import com.zergatul.font.ttf.ColorImage;
import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.FigureSpacing;
import com.zergatul.font.ttf.FigureStyle;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.Hinting;
import com.zergatul.font.ttf.KerningMode;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.ObjectGraph;
import com.zergatul.font.ttf.PixelBounds;
import com.zergatul.font.ttf.PlacedTextLine;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.SegmentedText;
import com.zergatul.font.ttf.SmallCaps;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import com.zergatul.font.ttf.VariationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Hinting, digits, small capitals, scripts and palettes, only with the public API. {@link FontData#styled} describes
 * the glyphs. At 1000 pixels per em, all of its units are pixels, and 50 units are a pixel at 20.
 */
class RenderingOptionsTest {

    private static final TextOptions DEFAULT = TextOptions.DEFAULT;
    private static final String ACCENT = "\u0301";
    private static final String GRIN = "\uD83D\uDE00";
    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFF0000FF;
    private static final int TEXT = 0x80102030;

    private final FontFace face = face(FontData.styled('e'));
    private final ScaledFont font = new ScaledFont(face, 20);

    // Examples from docs/public-api.md

    static List<ColorImage> palettes(FontFace emoji, String text) throws FontFormatException {
        List<ColorImage> images = new ArrayList<>();
        for (int i = 0; i < emoji.paletteCount(); i++) { // 0 if the font has no usable color glyphs
            TextOptions options = TextOptions.DEFAULT.withPalette(emoji, i);
            images.add(new ScaledFont(emoji, 32).layout(text, options).toImage(0xFF202020));
        }
        return images;
    }

    @Test
    void drawsTheExamples() throws FontFormatException {
        TextOptions counter = TextOptions.DEFAULT
                .withHinting(Hinting.ANTIALIASED) // sharper at small sizes
                .withFigureSpacing(FigureSpacing.TABULAR) // changing digits keep their width
                .withFigureStyle(FigureStyle.LINING)
                .withKerning(KerningMode.EXCEPT_DIGITS);
        TextOptions heading = TextOptions.DEFAULT
                .withSmallCaps(SmallCaps.LOWERCASE)
                .withScript("latn", "TRK "); // OpenType tags, always four characters
        LayoutCache layouts = new LayoutCache();
        for (String text : List.of("00", "01", "11")) {
            assertEquals(2 * 7, new ScaledFont(face, 13).layout(text, counter, layouts).advanceWidth()); // 7.15
        }
        assertEquals(620 + 800 + 600, width("mMfi", heading));

        List<ColorImage> images = palettes(face, "e");
        assertEquals(3, images.size());
        assertEquals(3, images.stream().map(image -> Arrays.hashCode(image.pixels())).distinct().count());
        assertEquals(List.of(), palettes(face(FontData.cff2()), "a"));
    }

    // Features

    @Test
    void defaultsAreTheSameAsExplicitChoices() throws FontFormatException {
        TextOptions explicit = DEFAULT.withHinting(Hinting.NONE).withFigureSpacing(FigureSpacing.DEFAULT)
                .withFigureStyle(FigureStyle.DEFAULT).withSmallCaps(SmallCaps.NONE).withScript("latn")
                .withPalette(face, 0);
        String text = "ab|!= 0111 fi rmM e";
        for (double size : new double[] { 13.7, 20 }) {
            ScaledFont font = new ScaledFont(face, size);
            assertSameLine(font.layout(text), font.layout(text, explicit));
        }
        assertEquals(500 + 300 + 260 + 700 + 360 + 650 + 800, width("011firmM", DEFAULT));
    }

    @ParameterizedTest
    @CsvSource({
            "DEFAULT, DEFAULT, 800", "PROPORTIONAL, DEFAULT, 820", "TABULAR, DEFAULT, 1100", "DEFAULT, LINING, 840",
            "TABULAR, LINING, 1100",
            "DEFAULT, OLD_STYLE, 760", "TABULAR, OLD_STYLE, 1060"
    })
    void selectsDigits(FigureSpacing spacing, FigureStyle style, int width) throws FontFormatException {
        assertEquals(width, width("01", DEFAULT.withFigureSpacing(spacing).withFigureStyle(style)));
        assertEquals(width, width("01", DEFAULT.withFigureStyle(style).withFigureSpacing(spacing)));
        assertEquals(700 + 360, width("fir", DEFAULT.withFigureSpacing(spacing).withFigureStyle(style)));
    }

    /** Only two "1" have a pair, which is 40 closer together. */
    @Test
    void selectsTheKerningOfDigits() throws FontFormatException {
        TextOptions exceptDigits = DEFAULT.withKerning(KerningMode.EXCEPT_DIGITS);
        assertEquals(560, width("11", DEFAULT));
        assertEquals(560, width("11", exceptDigits.withKerning(KerningMode.AUTO)));
        assertEquals(560, width("11", exceptDigits.withKerning(true)));
        assertEquals(600, width("11", exceptDigits));
        assertEquals(600, width("11", DEFAULT.withKerning(KerningMode.NONE)));
        assertEquals(600, width("11", exceptDigits.withKerning(false)));
        // Neither choice changes the other one.
        for (FigureSpacing spacing : FigureSpacing.values()) {
            double width = width("11", DEFAULT.withFigureSpacing(spacing).withKerning(false));
            assertEquals(width, width("11", exceptDigits.withFigureSpacing(spacing)));
            assertEquals(width, width("11", DEFAULT.withFigureSpacing(spacing)
                    .withKerning(KerningMode.EXCEPT_DIGITS)));
        }
        assertEquals(560, width("11", exceptDigits.withFigureSpacing(FigureSpacing.TABULAR)
                .withFigureSpacing(FigureSpacing.DEFAULT).withKerning(KerningMode.AUTO)));
    }

    @ParameterizedTest
    @CsvSource({ "NONE, 1450", "LOWERCASE, 1420", "UPPERCASE, 1270", "ALL, 1240" })
    void selectsSmallCapitals(SmallCaps smallCaps, int width) throws FontFormatException {
        assertEquals(width, width("mM", DEFAULT.withSmallCaps(SmallCaps.ALL).withSmallCaps(smallCaps)));
        assertEquals(700 + 360, width("fir", DEFAULT.withSmallCaps(smallCaps)));
    }

    @Test
    void selectsScriptAndLanguage() throws FontFormatException {
        assertEquals(700 + 360 + 560, width("fir11", DEFAULT.withScript("latn", "DEU "))); // not in the font
        TextOptions turkish = DEFAULT.withScript("latn", "TRK ");
        assertEquals(600 + 360, width("fir", turkish));
        assertEquals(600 + 360 + 1100, width("fir01", turkish.withFigureSpacing(FigureSpacing.TABULAR)));
        assertEquals(710 + 350 + 800, width("fir01", DEFAULT.withScript("cyrl")
                .withFigureSpacing(FigureSpacing.TABULAR))); // has neither the digits nor the required feature
        assertEquals(700 + 360, width("fir", turkish.withScript("latn"))); // the default language again
        assertEquals(600 + 350, width("fir", DEFAULT.withScript("grek"))); // there is no DFLT
    }

    /** Every method replaces only its own choice, so all orders give the same line. */
    @Test
    void orderDoesNotMatter() throws FontFormatException {
        FontFace other = face(FontData.characters("h", 32));
        List<UnaryOperator<TextOptions>> changes = List.of(
                options -> options.withLetterSpacing(1.5),
                options -> options.withFigureSpacing(FigureSpacing.TABULAR),
                options -> options.withFigureStyle(FigureStyle.OLD_STYLE),
                options -> options.withSmallCaps(SmallCaps.LOWERCASE),
                options -> options.withHinting(Hinting.MONOCHROME),
                options -> options.withSamples(3),
                options -> options.withPalette(face, 1),
                options -> options.withFallback(List.of(other)),
                // Others hide the effect of these.
                options -> options.withScript("latn", "TRK "),
                options -> options.withLigatures(false),
                options -> options.withSubpixelSteps(2),
                options -> options.withKerning(false));
        String text = "ab!e fi r 0111 mM h";
        TextLine expected = font.layout(text, apply(changes));
        for (int first = 0; first < changes.size(); first++) {
            List<UnaryOperator<TextOptions>> rotated = new ArrayList<>(changes.subList(first, changes.size()));
            rotated.addAll(changes.subList(0, first));
            assertSameLine(expected, font.layout(text, apply(rotated)));
            assertSameLine(expected, font.layout(text, apply(rotated.reversed())));
        }
        // All others matter.
        for (UnaryOperator<TextOptions> change : changes.subList(0, changes.size() - 4)) {
            List<UnaryOperator<TextOptions>> rest = new ArrayList<>(changes);
            rest.remove(change);
            assertNotEquals(describe(expected), describe(font.layout(text, apply(rest))));
        }
    }

    private static TextOptions apply(List<UnaryOperator<TextOptions>> changes) {
        TextOptions options = DEFAULT;
        for (UnaryOperator<TextOptions> change : changes) {
            options = change.apply(options);
        }
        return options;
    }

    /** Turning off the last optional feature must not turn off those of the font. */
    @Test
    void requiredFeaturesAlwaysApply() throws FontFormatException {
        TextOptions none = DEFAULT.withLigatures(false);
        for (TextOptions options : List.of(none, none.withLigatures(false),
                none.withFigureSpacing(FigureSpacing.TABULAR).withFigureSpacing(FigureSpacing.DEFAULT),
                DEFAULT.withFigureStyle(FigureStyle.LINING).withLigatures(false).withFigureStyle(FigureStyle.DEFAULT),
                none.withSmallCaps(SmallCaps.ALL).withSmallCaps(SmallCaps.NONE),
                none.withLetterSpacing(2).withSmallCaps(SmallCaps.UPPERCASE).withSmallCaps(SmallCaps.NONE)
                        .withLetterSpacing(0))) {
            assertEquals(600 + 360 + 560, width("fir11", options));
            assertEquals(600 + 360 + 600, width("fir11", options.withKerning(false)));
            assertEquals(700 + 360 + 560, width("fir11", options.withLigatures(true)));
        }
    }

    @Test
    void letterSpacingOnlySuppressesOptionalLigatures() throws FontFormatException {
        for (TextOptions options : List.of(
                DEFAULT.withFigureSpacing(FigureSpacing.TABULAR).withSmallCaps(SmallCaps.ALL).withLetterSpacing(10),
                DEFAULT.withLetterSpacing(10).withSmallCaps(SmallCaps.ALL).withFigureSpacing(FigureSpacing.TABULAR))) {
            assertEquals(600 + 360 + 1100 + 620 + 5 * 10, width("fir01m", options));
            assertEquals(600 + 360 + 1100 + 620 + 5 * 10, width("fir01m", options.withLigatures(true)));
            assertEquals(700 + 360 + 1100 + 620, width("fir01m", options.withLetterSpacing(0)));
        }
        assertEquals(600 + 360 + 560 + 4 * 10, width("fir11", DEFAULT.withLetterSpacing(10))); // still with kerning
    }

    @Test
    void fallbackFontsUseTheSameFeatures() throws FontFormatException {
        ScaledFont other = new ScaledFont(face(FontData.characters("h", 32)), 1000);
        TextOptions options = DEFAULT.withFallback(List.of(face)).withFigureSpacing(FigureSpacing.TABULAR)
                .withSmallCaps(SmallCaps.ALL).withScript("latn", "TRK ");
        double width = other.layout("h", options).advanceWidth();
        assertEquals(width + 1100 + 620 + 600, other.layout("h01mfi", options).advanceWidth());
    }

    private double width(String text, TextOptions options) throws FontFormatException {
        return new ScaledFont(face, 1000).layout(text, options).advanceWidth();
    }

    // Hinting

    @ParameterizedTest
    @EnumSource(value = Hinting.class, names = "NONE", mode = EnumSource.Mode.EXCLUDE)
    void hintedFontsUseWholePixels(Hinting hinting) throws FontFormatException {
        ScaledFont small = new ScaledFont(face, 12);
        assertEquals(7.2 * 3, small.layout("aba").advanceWidth(), 1e-9);
        TextLine line = small.layout("aba", DEFAULT.withHinting(hinting));
        assertEquals(7 * 3, line.advanceWidth());
        assertEquals(small.lineHeight(), line.font().lineHeight()); // of the font
        List<Integer> columns = new ArrayList<>();
        line.drawDeferred(0.4, 7.4, glyph -> {
            columns.add(glyph.layers().getFirst().x());
            assertEquals(7, glyph.layers().getFirst().y());
        });
        assertEquals(List.of(0, 7, 14), columns);
        assertEquals(1, requests(line, 0.4, 0).stream().map(GlyphRequest::key).distinct().count() - 1);
        for (int steps : new int[] { 1, 64 }) {
            assertSameLine(line, small.layout("aba", DEFAULT.withSubpixelSteps(steps).withHinting(hinting)));
        }
        // The average distance stays.
        assertEquals(7 * 3 + 2 * 0.3, small.layout("aba", DEFAULT.withHinting(hinting).withLetterSpacing(0.3))
                .advanceWidth(), 1e-9);
    }

    @Test
    void hintingMovesOutlinesToTheGrid() throws FontFormatException {
        // The sides are at 2.2, 10.2 and 13.8 in the font.
        assertEquals(new PixelBounds(2.2, -13.8, 10.2, 0), round(ink("a", DEFAULT)));
        for (Hinting hinting : List.of(Hinting.ANTIALIASED, Hinting.MONOCHROME)) {
            assertEquals(new PixelBounds(2, -14, 10, 0), ink("a", DEFAULT.withHinting(hinting)));
            CoverageMask mask = requests(font.layout("a", DEFAULT.withHinting(hinting)), 0.3, 0).getFirst().rasterize();
            assertEquals(List.of(2, -14, 8, 14), List.of(mask.left(), mask.top(), mask.width(), mask.height()));
            for (byte coverage : mask.coverage()) {
                assertEquals(-1, coverage);
            }
        }
        // "b" has no instructions, and ends at 15 / 2 pixels here.
        ScaledFont small = new ScaledFont(face, 15);
        assertTrue(hasShades(small.layout("b", DEFAULT.withHinting(Hinting.ANTIALIASED))));
        assertFalse(hasShades(small.layout("b", DEFAULT.withHinting(Hinting.MONOCHROME))));
    }

    private PixelBounds ink(String text, TextOptions options) throws FontFormatException {
        return font.layout(text, options).place(0, 0).colorInkBounds().orElseThrow();
    }

    private static PixelBounds round(PixelBounds bounds) {
        return new PixelBounds(Math.round(bounds.left() * 1e6) / 1e6, Math.round(bounds.top() * 1e6) / 1e6,
                Math.round(bounds.right() * 1e6) / 1e6, Math.round(bounds.bottom() * 1e6) / 1e6);
    }

    private static boolean hasShades(TextLine line) throws FontFormatException {
        for (GlyphRequest request : requests(line, 0, 0)) {
            for (byte coverage : request.rasterize().coverage()) {
                if (coverage != 0 && coverage != -1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Such lines look the same as without the option, including their keys and positions. */
    @Test
    void unsupportedFontsAndSizesAreNotHinted() throws FontFormatException {
        FontFace variable = face(FontData.variableTrueType());
        ScaledFont bold = new ScaledFont(variable.instance(VariationSettings.DEFAULT.with("wght", 900)), 20);
        ScaledFont cff = new ScaledFont(face(FontData.cff2()), 20);
        LayoutCache cache = new LayoutCache();
        for (Hinting hinting : List.of(Hinting.ANTIALIASED, Hinting.MONOCHROME)) {
            TextOptions options = DEFAULT.withHinting(hinting);
            for (ScaledFont font : List.of(new ScaledFont(face, 20.5), new ScaledFont(face, 0.5), bold, cff)) {
                String text = font.face() == face ? "ab!e=" : "ab";
                assertSameLine(font.layout(text), font.layout(text, options));
                assertSameLine(font.layout(text), font.layout(text, options, cache));
            }
            ScaledFont regular = new ScaledFont(variable, 21);
            assertNotEquals(regular.layout("ab").advanceWidth(), regular.layout("ab", options).advanceWidth());
            assertEquals(0, regular.layout("ab", options).advanceWidth() % 1);
            assertShowsAllPixels(bold.layout("ab", options));
        }
    }

    @Test
    void failuresOnlyAffectTheirGlyphs() throws FontFormatException {
        TextOptions options = DEFAULT.withHinting(Hinting.MONOCHROME);
        TextLine line = new ScaledFont(face, 15).layout("bxb", options); // "x" ends at 1.5 and 7.5
        assertEquals(27, line.advanceWidth());
        List<GlyphKey> keys = requests(line, 0, 0).stream().map(GlyphRequest::key).toList();
        assertEquals(keys.getFirst(), keys.getLast());
        assertTrue(hasShades(line)); // only from "x"
        assertFalse(hasShades(new ScaledFont(face, 15).layout("bxb", options.withSamples(1))));
        assertShowsAllPixels(line);
    }

    @Test
    void hintedAndOtherFontsShareALine() throws FontFormatException {
        FontFace cff = face(FontData.cff2());
        ScaledFont primary = new ScaledFont(face(FontData.characters("b", 16)), 21);
        TextOptions options = DEFAULT.withFallback(List.of(cff, face)).withHinting(Hinting.ANTIALIASED);
        TextLine line = primary.layout("ba!", options); // "a" is not hinted
        double unhinted = new ScaledFont(cff, 21).layout("a").advanceWidth();
        assertNotEquals(0, unhinted % 1);
        assertEquals(8 + unhinted + 13, line.advanceWidth(), 1e-9); // 7.875 and 12.6
        line.drawDeferred(0, 0.5, glyph -> assertEquals(1, glyph.layers().getFirst().y())); // rounded together
        for (Hinting hinting : Hinting.values()) {
            assertShowsAllPixels(primary.layout("ba! =|a", options.withHinting(hinting)));
        }
    }

    @Test
    void keysTellHintingApart() throws FontFormatException {
        TextOptions whole = DEFAULT.withSubpixelSteps(1);
        List<GlyphKey> keys = new ArrayList<>();
        for (Hinting hinting : Hinting.values()) {
            keys.add(key("a", whole.withHinting(hinting)));
        }
        assertEquals(3, new HashSet<>(keys).size());
        // The samples only matter for antialiasing.
        assertEquals(keys.get(2), key("a", whole.withHinting(Hinting.MONOCHROME).withSamples(3)));
        assertEquals(keys.get(2), key("a", whole.withSamples(3).withHinting(Hinting.MONOCHROME)));
        assertNotEquals(keys.get(1), key("a", whole.withHinting(Hinting.ANTIALIASED).withSamples(3)));
        // Color layers are never hinted, so they share their masks.
        assertEquals(key("e", whole), key("e", whole.withHinting(Hinting.MONOCHROME)));
        assertEquals(keys.getFirst(), key("e", whole));
    }

    private GlyphKey key(String text, TextOptions options) throws FontFormatException {
        return requests(font.layout(text, options), 0, 0).getFirst().key();
    }

    // Bounds and pixels

    /** Drop-out control fills pixels outside of these lines, which have no area. */
    @Test
    void boundsIncludeMonochromePixelsOutsideOfOutlines() throws FontFormatException {
        TextOptions options = DEFAULT.withHinting(Hinting.MONOCHROME);
        for (Hinting hinting : List.of(Hinting.NONE, Hinting.ANTIALIASED)) {
            assertTrue(font.layout("|!=", DEFAULT.withHinting(hinting)).place(0, 0).colorInkBounds().isEmpty());
        }
        assertEquals(new PixelBounds(12, -10, 13, 0), ink("|", options)); // through the centers, at 12.5
        assertEquals(new PixelBounds(12, -10, 13, 0), ink("!", options)); // at 12
        assertEquals(new PixelBounds(2, -17, 10, -16), ink("=", options)); // on top of the ascender

        // The line is 12 pixels wide, from 16 above to 4 below the baseline.
        for (String text : List.of("|", "!")) {
            assertEquals(new PixelBounds(0, -16, 13, 4), font.layout(text, options).place(0, 0).bounds());
            ColorImage image = font.layout(text, options).toImage(RED);
            assertEquals(List.of(0, -16, 13, 20), List.of(image.left(), image.top(), image.width(), image.height()));
            for (int y = -16; y < 4; y++) {
                assertEquals(y >= -10 && y < 0 ? RED : 0, image.pixels()[(y + 16) * 13 + 12]);
            }
        }
        ColorImage top = font.layout("=", options).toImage(RED);
        assertEquals(-17, top.top());
        for (int x = 0; x < 12; x++) {
            assertEquals(x >= 2 && x < 10 ? RED : 0, top.pixels()[x]);
        }
        assertEquals(Optional.empty(), font.layout("  ", options).place(0, 0).colorInkBounds());
    }

    /** Compares bitmaps with a padded image and with deferred masks at different places, sizes and choices. */
    @ParameterizedTest
    @EnumSource(Hinting.class)
    void imagesShowAllPixels(Hinting hinting) throws FontFormatException {
        FontFace text = face(FontData.text()); // with marks, overhangs and an emoji
        for (int size : new int[] { 1, 2, 3, 7, 10, 13, 20, 33 }) {
            for (TextOptions options : List.of(DEFAULT, DEFAULT.withLetterSpacing(-0.7).withSamples(2),
                    DEFAULT.withSubpixelSteps(1).withPalette(face, 1).withFigureSpacing(FigureSpacing.TABULAR))) {
                TextOptions all = options.withHinting(hinting);
                for (String string : List.of("|", "=", "!", "!a=b|x0e", "e", " ", "")) {
                    assertShowsAllPixels(new ScaledFont(face, size).layout(string, all));
                }
                assertShowsAllPixels(new ScaledFont(text, size).layout("jb" + ACCENT + ACCENT + GRIN + "fj.b", all));
                assertShowsAllPixels(new ScaledFont(text, size).layout("jb" + GRIN + "a!=e",
                        all.withFallback(List.of(face))));
            }
        }
    }

    private static void assertShowsAllPixels(TextLine line) throws FontFormatException {
        assertAllPixels(line, 0, 0, line.toImage(TEXT));
        for (double[] start : new double[][] { { 0.3, 0.6 }, { -7.75, 4.5 }, { 100.5, -20.49 } }) {
            PlacedTextLine placed = line.place(start[0], start[1]);
            ColorImage image = ColorImage.covering(placed.bounds());
            placed.drawTo(image, TEXT);
            assertAllPixels(line, start[0], start[1], image);
        }
    }

    /** Compares an image with others that are larger, one of which is drawn from deferred masks. */
    private static void assertAllPixels(TextLine line, double x, double y, ColorImage image)
            throws FontFormatException {
        PixelBounds area = new PixelBounds(image.left() - 50, image.top() - 50,
                image.left() + image.width() + 50, image.top() + image.height() + 50);
        ColorImage padded = ColorImage.covering(area);
        line.place(x, y).drawTo(padded, TEXT);
        ColorImage deferred = ColorImage.covering(area);
        line.drawDeferred(x, y, glyph -> glyph.layers().forEach(layer -> {
            GlyphRequest request = layer.request();
            assertEquals(layer.key(), request.key());
            draw(request.rasterize(), layer.x(), layer.y(), layer.color(TEXT), deferred);
        }));
        assertArrayEquals(padded.pixels(), deferred.pixels());

        ColorImage expected = ColorImage.covering(area);
        for (int row = 0; row < image.height(); row++) {
            System.arraycopy(image.pixels(), row * image.width(),
                    expected.pixels(), (row + 50) * expected.width() + 50, image.width());
        }
        assertArrayEquals(expected.pixels(), padded.pixels(), "Pixels outside of the image");
    }

    /** Blends like an application, but with the rounding of the library. */
    private static void draw(CoverageMask mask, int x, int y, int color, ColorImage target) {
        for (int i = 0; i < mask.coverage().length; i++) {
            int coverage = Byte.toUnsignedInt(mask.coverage()[i]);
            if (coverage > 0) {
                int column = x + mask.left() + i % mask.width() - target.left();
                int row = y + mask.top() + i / mask.width() - target.top();
                int index = row * target.width() + column;
                target.pixels()[index] = over(target.pixels()[index], color, coverage);
            }
        }
    }

    private static int over(int below, int color, int coverage) {
        long share = (long) (color >>> 24) * coverage * 255;
        long shareBelow = (below >>> 24) * (255L * 255 - share / 255);
        long total = share + shareBelow;
        long alpha = (total + 255 * 255 / 2) / (255 * 255);
        if (alpha == 0) {
            return 0;
        }
        int result = (int) alpha;
        for (int shift = 16; shift >= 0; shift -= 8) {
            long sum = (color >> shift & 0xFF) * share + (below >> shift & 0xFF) * shareBelow;
            result = result << 8 | (int) ((sum + total / 2) / total);
        }
        return result;
    }

    // Palettes

    @Test
    void selectsPalettesOfSingleFaces() throws FontFormatException {
        assertEquals(3, face.paletteCount());
        assertEquals(1, face(FontData.text()).paletteCount());
        assertEquals(0, face(FontData.characters("h", 32)).paletteCount());
        assertEquals(0, face(FontData.cff2()).paletteCount());

        assertEquals(List.of(RED, TEXT, GREEN), colors("e", DEFAULT));
        assertEquals(List.of(BLUE, TEXT, 0x80FFFFFF), colors("e", DEFAULT.withPalette(face, 1)));
        assertEquals(List.of(GREEN, TEXT, BLUE), colors("e", DEFAULT.withPalette(face, 1).withPalette(face, 2)));
        assertEquals(List.of(RED, TEXT, GREEN), colors("e", DEFAULT.withPalette(face, 1).withPalette(face, 0)));
        assertEquals(List.of(TEXT, TEXT), colors("ab", DEFAULT.withPalette(face, 1)));

        FontFace same = face(FontData.styled('e')); // the same data, but another face
        assertEquals(List.of(RED, TEXT, GREEN), colors("e", DEFAULT.withPalette(same, 1)));
        FontFace fallback = face(FontData.styled('h'));
        TextOptions options = DEFAULT.withPalette(fallback, 2).withFallback(List.of(fallback));
        assertEquals(List.of(RED, TEXT, GREEN, GREEN, TEXT, BLUE), colors("eh", options));
        assertEquals(List.of(BLUE, TEXT, 0x80FFFFFF, GREEN, TEXT, BLUE), colors("eh", options.withPalette(face, 1)));
        assertShowsAllPixels(font.layout("eh", options.withPalette(face, 1).withHinting(Hinting.MONOCHROME)));
    }

    private List<Integer> colors(String text, TextOptions options) throws FontFormatException {
        List<Integer> colors = new ArrayList<>();
        font.layout(text, options).drawDeferred(0, 0, glyph ->
                glyph.layers().forEach(layer -> colors.add(layer.color(TEXT))));
        return colors;
    }

    @Test
    void palettesOnlyAffectColors() throws FontFormatException {
        TextLine line = font.layout("eab");
        TextLine other = font.layout("eab", DEFAULT.withPalette(face, 1));
        assertEquals(requests(line, 0.3, 0).stream().map(GlyphRequest::key).toList(),
                requests(other, 0.3, 0).stream().map(GlyphRequest::key).toList());
        assertEquals(line.place(0.3, 0).bounds(), other.place(0.3, 0).bounds());
        assertTrue(Arrays.stream(line.toImage(TEXT).pixels()).anyMatch(color -> color == RED));
        assertTrue(Arrays.stream(other.toImage(TEXT).pixels()).anyMatch(color -> color == BLUE));
        assertTrue(Arrays.stream(other.toImage(TEXT).pixels()).noneMatch(color -> color == RED));
    }

    // Caches and memory

    @Test
    void cachesDoNotAffectTheResult() throws FontFormatException {
        FontFace cff = face(FontData.cff2());
        FontFace text = face(FontData.text());
        List<TextOptions> choices = new ArrayList<>();
        for (Hinting hinting : Hinting.values()) {
            TextOptions options = DEFAULT.withHinting(hinting).withFallback(List.of(text, cff));
            choices.addAll(List.of(options, options.withFigureSpacing(FigureSpacing.TABULAR),
                    options.withFigureStyle(FigureStyle.OLD_STYLE).withLetterSpacing(0.4),
                    options.withSmallCaps(SmallCaps.ALL).withLigatures(false), options.withScript("cyrl"),
                    options.withScript("latn", "TRK ").withPalette(face, 1)));
        }
        List<ScaledFont> fonts = List.of(font, new ScaledFont(face, 13), new ScaledFont(face, 13.5),
                new ScaledFont(text, 20), new ScaledFont(cff, 20));
        for (LayoutCache cache : List.of(new LayoutCache(), new LayoutCache(0, 0), new LayoutCache(0, 0, 0, 0),
                new LayoutCache(1, 1000, 1, 1000), new LayoutCache(100, 1 << 20, 0, 1 << 20),
                new LayoutCache(100, 1 << 20, 100, 0))) {
            for (int round = 0; round < 3; round++) {
                for (ScaledFont font : fonts) {
                    for (TextOptions options : choices) {
                        String first = font.face() == face ? "ax!fi" : "a!fi"; // "x" is malformed in the fallback
                        SegmentedText string = new SegmentedText(List.of(first, "r011mM", "ej" + GRIN + "c"));
                        assertSameLine(font.layout(string, options), font.layout(string, options, cache));
                    }
                }
                if (round == 0) {
                    cache.remove(face);
                } else {
                    cache.clear();
                }
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new LayoutCache(0, 0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new LayoutCache(0, 0, 0, -1));
    }

    @Test
    void cachesReleaseFacesAndLinesOutliveThem() throws FontFormatException {
        FontFace other = face(FontData.styled('h'));
        LayoutCache cache = new LayoutCache();
        TextOptions options = DEFAULT.withFallback(List.of(other)).withHinting(Hinting.MONOCHROME);
        TextLine line = font.layout("ah!", options, cache);
        List<?> expected = describe(line);
        assertTrue(ObjectGraph.reachable(cache).containsAll(Set.of(face, other)));
        assertFalse(ObjectGraph.reachable(line).contains(cache));
        cache.remove(other);
        Set<String> left = typesOf(cache);
        assertFalse(ObjectGraph.reachable(cache).contains(other));
        assertTrue(ObjectGraph.reachable(cache).contains(face));
        assertTrue(left.contains("HintedGlyph"));
        cache.remove(face);
        left = typesOf(cache);
        for (String type : List.of("FontFace", "HintedFace", "HintedSize", "HintedGlyph", "FontReader", "Key")) {
            assertFalse(left.contains(type), type);
        }
        assertEquals(expected, describe(line));
        assertShowsAllPixels(line);
    }

    @Test
    void nothingKeepsUnusedFontsAndChoices() throws FontFormatException {
        FontFace unused = face(FontData.styled('h'));
        FontFace fallback = face(FontData.text());
        TextOptions options = DEFAULT.withPalette(unused, 1).withPalette(face, 2).withHinting(Hinting.MONOCHROME)
                .withFallback(List.of(unused, fallback));
        TextLine line = font.layout("a!ej", options, new LayoutCache());
        Set<Object> ofLine = ObjectGraph.reachable(line);
        assertTrue(ofLine.contains(face) && ofLine.contains(fallback));
        assertFalse(ofLine.contains(unused) || ofLine.contains(options));
        assertFalse(ObjectGraph.reachable(DEFAULT.withPalette(unused, 1)).contains(unused));

        List<Object> kept = new ArrayList<>();
        for (GlyphRequest request : requests(line, 0, 0)) {
            kept.addAll(List.of(request, request.key(), request.rasterize()));
        }
        Set<String> types = typesOf(kept);
        assertTrue(types.containsAll(Set.of("GlyphRequest", "GlyphKey", "CoverageMask", "HintedGlyph")));
        for (String type : List.of("FontFace", "FontInstance", "FontReader", "TextLine", "TextOptions", "LineRendering",
                "FacePalettes", "LayoutCache", "HintCache", "HintedSize", "HintedFace")) {
            assertFalse(types.contains(type), type);
        }
    }

    private static Set<String> typesOf(Object root) {
        Set<String> types = new HashSet<>();
        for (Object object : ObjectGraph.reachable(root)) {
            assertFalse(object.getClass().isHidden()); // A lambda can refer to anything.
            types.add(object.getClass().getSimpleName());
        }
        return types;
    }

    // Threads

    @Test
    void threadsCanShareFontsOptionsAndLines() throws Exception {
        int threads = 6;
        String text = "a!=b|xe fi r 011";
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < 10; round++) {
                FontFace face = face(FontData.styled('e'));
                ScaledFont font = new ScaledFont(face, 20);
                TextOptions options = DEFAULT.withHinting(Hinting.MONOCHROME).withPalette(face, 1)
                        .withFigureSpacing(FigureSpacing.TABULAR);
                TextLine shared = font.layout(text, options); // not drawn yet
                int[] expected = font.layout(text, options).toImage(TEXT).pixels();
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<?>> results = new ArrayList<>();
                for (int thread = 0; thread < threads; thread++) {
                    results.add(executor.submit(() -> {
                        LayoutCache cache = new LayoutCache();
                        start.await();
                        for (int i = 0; i < 5; i++) {
                            assertArrayEquals(expected, shared.toImage(TEXT).pixels());
                            TextLine own = font.layout(text, options, cache);
                            assertEquals(describe(shared), describe(own));
                            assertArrayEquals(expected, own.toImage(TEXT).pixels());
                        }
                        return null;
                    }));
                }
                for (Future<?> result : results) {
                    result.get();
                }
            }
        }
    }

    // Errors

    @ParameterizedTest
    @ValueSource(strings = { "", "lat", "latin", "l\u00E4tn", "la\nn" })
    void rejectsInvalidTags(String tag) {
        assertThrows(IllegalArgumentException.class, () -> DEFAULT.withScript(tag));
        assertThrows(IllegalArgumentException.class, () -> DEFAULT.withScript("latn", tag));
    }

    @Test
    void rejectsUnusableChoices() {
        for (int palette : new int[] { -1, 3, Integer.MAX_VALUE }) {
            assertThrows(IllegalArgumentException.class, () -> DEFAULT.withPalette(face, palette));
        }
        FontFace plain = face(FontData.characters("h", 32));
        assertThrows(IllegalArgumentException.class, () -> DEFAULT.withPalette(plain, 1));
        assertDoesNotThrow(() -> DEFAULT.withPalette(plain, 0)); // the default of every font
        assertThrows(NullPointerException.class, () -> DEFAULT.withPalette(null, 0));
        assertThrows(NullPointerException.class, () -> DEFAULT.withHinting(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withKerning(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withFigureSpacing(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withFigureStyle(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withSmallCaps(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withScript(null));
        assertThrows(NullPointerException.class, () -> DEFAULT.withScript("latn", null));
    }

    // Helpers

    private static List<GlyphRequest> requests(TextLine line, double x, double y) throws FontFormatException {
        List<GlyphRequest> requests = new ArrayList<>();
        line.drawDeferred(x, y, glyph -> glyph.layers().forEach(layer -> requests.add(layer.request())));
        return requests;
    }

    private static void assertSameLine(TextLine expected, TextLine actual) throws FontFormatException {
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertEquals(describe(expected), describe(actual));
        assertEquals(expected.place(0.4, 0).bounds(), actual.place(0.4, 0).bounds());
    }

    /** Lists everything that a draw passes on. Equal keys stand for equal masks. */
    private static List<List<Object>> describe(TextLine line) throws FontFormatException {
        List<List<Object>> layers = new ArrayList<>();
        line.drawDeferred(0.4, 0, glyph -> glyph.layers().forEach(layer -> layers.add(List.of(
                glyph.segmentIndex(), glyph.textIndex(), layer.x(), layer.y(), layer.key(), layer.color(TEXT)))));
        return layers;
    }

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
