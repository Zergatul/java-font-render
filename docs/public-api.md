# Public API

**The API for bitmaps and deferred rendering is available**, with everything up to stage 79 of the [plan](#stages). This includes fonts, listing them without loading, variable font instances, options, explicit and lazy fallback, hinting, typographic features, palettes, layout of single lines, segments, images, glyph masks for an atlas and layout caches. The [README](../README.md) describes the internals behind the API.

The same layout should drive a one-line bitmap and a GPU renderer. Both need the advance for alignment, the ink for backgrounds, and the baseline for placement. Only the second needs to see individual masks.

- [From a font file to a bitmap](#from-a-font-file-to-a-bitmap)
- [Finding fonts](#finding-fonts)
- [Variable fonts](#variable-fonts)
- [Fallback fonts on demand](#fallback-fonts-on-demand)
- [Hinting, features and colors](#hinting-features-and-colors)
- [Styled text with a glyph atlas](#styled-text-with-a-glyph-atlas)
- [Types and methods](#types-and-methods)
- [Backing it with the current code](#backing-it-with-the-current-code)
- [Gaps](#gaps)
- [Defaults](#defaults)
- [Stages](#stages)
- [Decisions](#decisions)

## From a font file to a bitmap

This program writes one line of text to a transparent PNG file.

```java
import com.zergatul.font.ttf.ColorImage;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.ScaledFont;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

public final class RenderText {

    public static void main(String[] args) throws IOException {
        FontFace face = FontFile.open(Path.of(args[0])).face(0);
        ScaledFont font = new ScaledFont(face, 32); // pixels per em

        ColorImage image = font.layout("jumping fjord").toImage(0xFF202020); // opaque, as 0xAARRGGBB

        ImageIO.write(toBufferedImage(image), "png", Path.of(args[1]).toFile());
        System.out.println("The text starts at x = " + -image.left() + ", its baseline is at y = " + -image.top());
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
}
```

`toImage` draws the line with its origin at (0, 0), which is the start of the text on the baseline. The y-axis points down. `left()` and `top()` are the coordinates of the first pixel of the image.

- **Overhangs are never cut off.** The image covers the area of the line in a layout together with everything its glyphs draw, extended to whole pixels. If the "j" reaches to the left of the origin, `left()` is negative.
- **To place the image,** draw it at `(penX + image.left(), baselineY + image.top())` with a whole-pixel pen. Text then lines up on the baseline, whatever its glyphs look like.
- **Empty text** gives an image without width, but with the height of a line. Spaces give a transparent image as wide as their advance widths.
- **Pixels** have the layout of `BufferedImage.TYPE_INT_ARGB`, sRGB with straight alpha.
- **Color glyphs** use the colors of the font. The argument is the color of everything else.

### Fallback for titles

Supply the faces in the order to try. For the original HP prefix, the application can load Segoe Print Bold, Segoe UI Symbol and Segoe UI Emoji once and reuse them across titles.

```java
static ColorImage title(FontFace primary, FontFace symbols, FontFace emoji) throws FontFormatException {
    ScaledFont font = new ScaledFont(primary, 26);
    TextOptions options = TextOptions.DEFAULT.withFallback(List.of(emoji, symbols));
    return font.layout("♡16 🙂", options).toImage(0xFFFF4040);
}
```

The order matters. Some versions of Segoe UI Symbol also contain a monochrome `🙂`. Putting Segoe UI Emoji first gives its color glyph priority. With the Windows fonts tested here, `♡` still comes from Segoe UI Symbol and `♥` comes from Segoe Print Bold.

The options take a snapshot of the ordered list. The primary face sets the line metrics. A missing character uses the first usable candidate that covers it. The existing [fallback rules](../README.md#fallback-fonts) also handle combining marks and variation selectors. With no match the primary face supplies glyph 0. There is no implicit scan of system fonts. To load fonts only when a title needs them, use a [provider](#fallback-fonts-on-demand).

### Several lines

The library does not wrap or split text. An application can stack lines and draw them into one image. Blank lines keep their height.

```java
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
```

The baseline of the first line is still at y = 0, so the image is placed in the same way.

## Finding fonts

`FontFile.inspect` describes the faces of a file without loading it. The application chooses the files, for example everything with a known extension in the font directories of the system. This example finds a font by a name that was stored in the settings, also if an earlier version stored it in another language.

```java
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
```

- **Names.** `fullName()` is the same as that of the `FontFace`, such as "Tahoma Bold". `alternativeFullNames()` has all others, such as "Tahoma Negreta", without duplicates and in the order of the file. `family()` and `style()` are the typographic names if the font has them, such as "Segoe UI" and "Semibold". Otherwise, they are those of a family with at most four styles.
- **Monospace** is what the font declares in `post`. The widths are not checked.
- **Missing data.** A name is empty if the font does not have it or if it cannot be decoded. All are empty if the `name` table is missing or malformed. `monospace()` is false without a usable `post` table. None of this is an error.
- **Collections.** A face whose table directory is malformed is left out. Use `faceIndex()` instead of the position in the list to open a face.
- **Errors.** `inspect` throws a `FontFormatException` if the file is not a font, or if no face has a usable table directory. Only the directories, the names and the pitch are read, so a listed face can still turn out to be malformed or not supported when it is opened.
- **Speed.** Most files with one face need two short reads, or three if the names and the pitch are far apart. There is no cache, so keep the result instead of inspecting the same files again.

## Variable fonts

A `FontInstance` is a face with selected values for its axes. Create it once and use it at any size. This example lists what a font offers, and draws a text at a weight of 600.

```java
static ColorImage semiBold(Path path, String text) throws IOException {
    FontFace face = FontFile.open(path).face(0);
    for (VariationAxis axis : face.axes()) { // empty if the font is not variable
        System.out.println(axis.name().orElse(axis.tag()) + ": " + axis.minValue() + " to " + axis.maxValue());
    }
    FontInstance instance = face.instance(VariationSettings.DEFAULT.with("wght", 600));
    return new ScaledFont(instance, 32).layout(text).toImage(0xFF202020);
}
```

Fonts can also have named instances, such as "Bold Condensed". Select one by its index.

```java
static FontInstance named(FontFace face, String name) throws FontFormatException {
    List<NamedInstance> instances = face.namedInstances();
    for (int i = 0; i < instances.size(); i++) {
        if (instances.get(i).name().equals(Optional.of(name))) {
            return face.namedInstance(i);
        }
    }
    return face.instance(VariationSettings.DEFAULT);
}
```

- **Values** are limited to the range of their axis. Axes that the font does not have are ignored, and fonts that are not variable ignore everything. The same settings can therefore be used for all fonts. Tags are case-sensitive.
- **What varies.** Outlines, advance widths, kerning and the positions of marks can change. The library uses the same character mapping, ligature rules and line metrics for every instance, so changing the weight preserves the line height.
- **Missing data.** If the font cannot adjust its advance widths or positions, they stay as in the default settings.
- **Errors.** `instance` throws a `FontFormatException` if the axes, their mapping or the variations of the outlines are malformed or not supported. The default settings still work. `axes()` is empty if they are malformed. A malformed glyph only affects layouts that contain it, and this can depend on the settings.
- **Several axes with the same tag** all get the value for this tag. Named instances can have a different one for each of them.
- **Reuse.** Two `ScaledFont` objects compare equal when they use the same `FontInstance` object and size. Separate instances of the same face with the same effective axis values can still share cached outlines and glyph masks. Mask reuse also depends on the glyph, size, subpixel position and rasterizer settings.
- **Animations.** Each distinct set of effective axis values can add masks to the atlas. Limit the number of steps or evict old masks when animating a slider.

## Fallback fonts on demand

A `FallbackProvider` supplies candidates while a line is laid out. For a single character, the search stops at the first usable font that has it. Combining marks and variation selectors can require trying more candidates. The provider can also select the settings of variable fonts.

```java
/** Loads each font when it is needed for the first time. Several threads can share it. */
final class LazyFallback implements FallbackProvider {

    private final List<Path> files; // in the order of preference
    private final VariationSettings settings; // ignored by fonts that are not variable
    private final Map<Path, Optional<FontFace>> faces = new ConcurrentHashMap<>();
    private final Map<FontFace, FontInstance> instances = new ConcurrentHashMap<>();

    LazyFallback(List<Path> files, VariationSettings settings) {
        this.files = List.copyOf(files);
        this.settings = settings;
    }

    @Override
    public Iterable<FontFace> candidates(int codePoint) {
        return () -> files.stream().map(file -> faces.computeIfAbsent(file, LazyFallback::load))
                .flatMap(Optional::stream).iterator();
    }

    @Override
    public FontInstance instance(FontFace face) throws FontFormatException {
        FontInstance instance = instances.get(face);
        if (instance == null) {
            instances.putIfAbsent(face, face.instance(settings));
            instance = instances.get(face); // the same one for all threads
        }
        return instance;
    }

    private static Optional<FontFace> load(Path file) {
        try {
            return Optional.of(FontFile.open(file).face(0));
        } catch (IOException e) {
            return Optional.empty(); // report it here, the file is not tried again
        }
    }
}
```

```java
Path fonts = Path.of("C:/Windows/Fonts");
ScaledFont font = new ScaledFont(FontFile.open(fonts.resolve("segoeprb.ttf")).face(0), 26);
List<Path> files = List.of(fonts.resolve("seguiemj.ttf"), fonts.resolve("seguisym.ttf"));
TextOptions options = TextOptions.DEFAULT.withFallbackProvider(
        new LazyFallback(files, VariationSettings.DEFAULT.with("wght", 600)));
ColorImage image = font.layout("♡16 🙂", options).toImage(0xFFFF4040);
```

If all fonts are loaded and none needs settings, `withFallback(List.of(emoji, symbols))` does the same. If they are loaded but need settings, return the same list from `candidates` for every character and select the settings in `instance`. A provider that does not need settings can be a lambda.

- **When it is called.** Only `layout` calls the provider, on its own thread and before it returns. It is not called for text that the primary font covers. The library remembers no answers between layouts, not even in a `LayoutCache`. A later layout can therefore get other answers.
- **How often.** By default, `candidates` is called at most once for each different character in a layout, and its result is iterated once. `instance` is called once for each font that was chosen. The primary font keeps its own instance, even if it is also a candidate.
- **Every font is tried** if none has a character, for example an unassigned one, or if none supports a variation selector that the primary font does not support either. Keep the text line instead of laying it out in every frame.
- **Lifetime.** The application loads, keeps and drops the fonts. `TextOptions` refer to the provider. Lines and layout caches do not, and only keep the fonts that were chosen. Keys, requests and masks refer to neither. Return the same `FontFace` object for the same font every time, or masks and cached outlines are not found again.
- **Threads.** The library does not lock anything. If threads share options and lay out text at the same time, the provider has to allow concurrent calls. The example does. With a plain `HashMap` it would need options and a provider for each thread.
- **Blocking.** Loading a font takes time on the thread that lays out the text. To keep a render thread responsive, lay out new text on a worker.
- **Errors.** Leave out a font that cannot be loaded, or throw an unchecked exception, which `layout` passes on. `instance` can also throw a `FontFormatException`. Returning null causes a `NullPointerException`, and an instance of another face an `IllegalStateException`.
- **Strategy.** Letters use the same font as their combining marks if there is one for all of them. This is `FallbackStrategy.COMBINING_SEQUENCE`. `withFallbackStrategy(FallbackStrategy.CHARACTER)` resolves every character separately. Both strategies apply to lists as well as providers.

`FallbackProviderTest` runs the same class with temporary font files, and `VariableFontTest` the examples for variable fonts.

## Hinting, features and colors

Hinting and small capitals are off by default. The library uses the font's default digits and first palette. You can combine these settings in any order.

```java
TextOptions counter = TextOptions.DEFAULT
        .withHinting(Hinting.ANTIALIASED) // sharper at small sizes
        .withFigureSpacing(FigureSpacing.TABULAR) // changing digits keep their width
        .withFigureStyle(FigureStyle.LINING)
        .withKerning(KerningMode.EXCEPT_DIGITS);
TextOptions heading = TextOptions.DEFAULT
        .withSmallCaps(SmallCaps.LOWERCASE)
        .withScript("latn", "TRK "); // OpenType tags, always four characters

LayoutCache layouts = new LayoutCache(); // keep it, so that instructions do not run again for every layout
TextLine line = new ScaledFont(face, 13).layout("HP 86/100", counter, layouts);
```

A color font can offer several palettes. This draws a text with each of them.

```java
static List<ColorImage> palettes(FontFace emoji, String text) throws FontFormatException {
    List<ColorImage> images = new ArrayList<>();
    for (int i = 0; i < emoji.paletteCount(); i++) { // 0 if the font has no usable color glyphs
        TextOptions options = TextOptions.DEFAULT.withPalette(emoji, i);
        images.add(new ScaledFont(emoji, 32).layout(text, options).toImage(0xFF202020));
    }
    return images;
}
```

- **Hinting** uses the font's TrueType instructions and can change advance widths. Hinted runs use whole-pixel positions and kerning regardless of `withSubpixelSteps`. Letter spacing keeps its fraction on average. `ANTIALIASED` smooths the adjusted outlines. `MONOCHROME` gives each hinted pixel either full or zero coverage.
- **Fallback.** Hinting requires TrueType outlines at the default variation settings and a whole number of pixels per em from 1 to 8191. Unsupported runs, glyphs whose instructions fail and color layers use the regular rasterizer. To disable antialiasing for these too, combine `withHinting(Hinting.MONOCHROME)` with `withSamples(1)`. The API does not report which glyphs were hinted.
- **Bounds** include pixels that monochrome drop-out control can fill outside the outline, even for a stroke with zero area. Measuring requires no rasterization, so the box may include some empty pixels.
- **Caching.** `new LayoutCache()` reuses hinting results across lines. The two-argument constructor caches only plans and outlines. Use the four-argument constructor to set limits for all three caches.
- **Kerning** can change the width of a number even with tabular digits. In `AV 11.7`, `KerningMode.EXCEPT_DIGITS` keeps the kerning of `AV` and skips it for `11`, `1.` and `.7`. A pair cannot cross a digit either. The renderer recognizes Unicode decimal digits in the original text, including those that become part of a ligature. Single-glyph adjustments and positioning requested by other active features still apply. `withKerning(true)` selects `AUTO`, and `withKerning(false)` selects `NONE`.
- **Digits and small capitals** come from the font. If it does not have the feature, nothing changes, and small capitals are never made up. The widths of tabular digits are not checked.
- **Script and language** apply to the whole text and all fonts of the line. They select among the features that the library supports, but do not add complex shaping. A font without the script uses its features for any script, and one without the language the default ones of the script.
- **Letter spacing.** Nonzero spacing suppresses standard ligatures and preserves the other selected features. Required substitutions still apply, even with `withLigatures(false)`.
- **Palettes** belong to one face, because their indices mean nothing in another font. An index that does not exist causes an `IllegalArgumentException`, while every face accepts 0. Lines with other palettes share all of their masks, since only `DeferredLayer.color` differs.

`RenderingOptionsTest` covers these options and their combinations, also with a padded image to find clipped pixels.

## Styled text with a glyph atlas

This adapter illustrates how CheatUtils could use the API. It measures and draws text whose parts have their own colors, while workers rasterize new glyphs. The application keeps `StylizedText`, the choice of fonts, the worker pool, the atlas and all GPU resources. The library knows nothing about them. To keep the example independent of a graphics API, two small interfaces of the application stand for the GPU. `GlyphAtlasTest` runs the same code with a texture in memory, and compares the result with direct drawing.

```java
/** Texture with one 8-bit coverage value per texel. Only used on the render thread. */
interface GlyphTexture<S> extends AutoCloseable {
    S add(byte[] coverage, int width, int height); // must copy the array

    @Override
    void close();
}

/** Quads drawn in the order of the calls. The shader multiplies the alpha of the color by the texture. */
interface QuadBatch<S> {
    void quad(int x, int y, int width, int height, S sprite, int argb);
}
```

In CheatUtils 26.4, `AtlasTexture` with `ImageSource.fromGrayscale` has the role of the first, with `AtlasTexture.Item` as `S`. The buffer from `RenderBuffers.getTexColor2d` has that of the second. `StylizedText`, `StylizedTextChunk` and `TextBounds` below are its existing classes. The adapter illustrates their use. The real `FontRenderer` also needs to handle checked errors at its boundary and add the configured line spacing.

### Atlas

The atlas owns finished glyphs and pending work. Only the request travels to a worker. The render thread collects completed masks before it starts a new batch.

```java
import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.DeferredLayer;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;

import java.util.*;
import java.util.concurrent.*;

final class GlyphAtlas<S> implements AutoCloseable {

    private record Region<S>(S sprite, int left, int top, int width, int height) {}

    private final GlyphTexture<S> texture; // owned
    private final Executor workers; // shared, has to throw RejectedExecutionException if it is full
    private final Map<GlyphKey, Optional<Region<S>>> regions = new HashMap<>(); // empty if there is nothing to draw
    private final Map<GlyphKey, CompletableFuture<CoverageMask>> pending = new LinkedHashMap<>();
    private final Set<GlyphKey> failed = new HashSet<>();

    GlyphAtlas(GlyphTexture<S> texture, Executor workers) {
        this.texture = texture;
        this.workers = workers;
    }

    /** Call this once per frame before anything is drawn, because uploads can move or replace the texture. */
    void uploadFinished(int limit) {
        var iterator = pending.entrySet().iterator();
        while (limit > 0 && iterator.hasNext()) {
            var entry = iterator.next();
            var future = entry.getValue();
            if (!future.isDone()) {
                continue; // never wait
            }
            GlyphKey key = entry.getKey();
            iterator.remove();
            limit--;
            CoverageMask mask;
            try {
                mask = future.join();
            } catch (CompletionException e) {
                failed.add(key); // report e.getCause() and keep incomplete glyphs hidden
                continue;
            }
            regions.put(key, mask.isEmpty() ? Optional.empty() : Optional.of(upload(mask)));
        }
    }

    private Region<S> upload(CoverageMask mask) {
        S sprite = texture.add(mask.coverage(), mask.width(), mask.height());
        return new Region<>(sprite, mask.left(), mask.top(), mask.width(), mask.height());
    }

    /** Requests all missing layers of a glyph, and tells whether it is complete. */
    boolean prepare(List<DeferredLayer> layers) {
        boolean isComplete = true;
        for (DeferredLayer layer : layers) {
            isComplete &= isReady(layer); // no early exit, so that all of them are requested in the same frame
        }
        return isComplete;
    }

    private boolean isReady(DeferredLayer layer) {
        GlyphKey key = layer.key();
        if (regions.containsKey(key)) {
            return true;
        }
        if (!pending.containsKey(key) && !failed.contains(key)) {
            GlyphRequest request = layer.request(); // refers to neither the font nor this atlas
            try {
                pending.put(key, CompletableFuture.supplyAsync(request::rasterize, workers));
            } catch (RejectedExecutionException full) {
                // Nothing is pending, so the next frame tries again.
            }
        }
        return false;
    }

    /** Draws a layer that is ready. */
    void draw(DeferredLayer layer, int argb, QuadBatch<S> batch) {
        regions.get(layer.key()).ifPresent(region -> batch.quad(
                layer.x() + region.left(), layer.y() + region.top(), region.width(), region.height(),
                region.sprite(), argb));
    }

    /** Call this after the last batch with this texture was submitted. Late results of workers are ignored. */
    @Override
    public void close() {
        pending.clear();
        regions.clear();
        failed.clear();
        texture.close();
    }
}
```

### Layout, measurement and drawing

There is one renderer for each font and size, like `GlyphFontRenderer` today.

```java
import com.zergatul.font.ttf.*;
import com.zergatul.cheatutils.font.StylizedText;
import com.zergatul.cheatutils.font.TextBounds;

import java.util.*;
import java.util.regex.Pattern;

final class StylizedTextRenderer<S> implements AutoCloseable {

    /** A line with its measurements. It has no colors, so text in other colors shares it. */
    private record Label(TextLine line, TextBounds bounds, PixelBounds background) {}

    private static final int MAX_LABELS = 256;
    private static final Pattern NOT_IN_LINE = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]");

    private final ScaledFont font;
    private final TextOptions options;
    private final GlyphAtlas<S> atlas; // owned
    private final LayoutCache layouts = new LayoutCache(); // speeds up new labels, such as changing numbers
    private final Map<List<String>, Label> labels = new LinkedHashMap<>(16, 0.75f, true) { // by the last use
        @Override
        protected boolean removeEldestEntry(Map.Entry<List<String>, Label> eldest) {
            return size() > MAX_LABELS;
        }
    };

    StylizedTextRenderer(FontFace face, double pixelsPerEm, double letterSpacing,
                         List<FontFace> fallback, GlyphAtlas<S> atlas) {
        font = new ScaledFont(face, pixelsPerEm);
        options = TextOptions.DEFAULT
                .withFallback(fallback)
                .withLetterSpacing(letterSpacing) // in pixels, can be fractional or negative
                .withSubpixelSteps(1); // whole pixels, so one mask per glyph
        this.atlas = atlas;
    }

    void beginFrame() {
        atlas.uploadFinished(64);
    }

    float getLineHeight() {
        return (float) font.lineHeight();
    }

    /** Does not depend on the atlas, so the size never changes when glyphs arrive. */
    TextBounds getTextSize(StylizedText text) throws FontFormatException {
        return label(text).bounds();
    }

    /** One rectangle for the line, including horizontal overhangs. Coordinates are relative to the pen. */
    PixelBounds background(StylizedText text) throws FontFormatException {
        return label(text).background();
    }

    /** @param y baseline */
    void drawText(QuadBatch<S> batch, StylizedText text, float x, float y) throws FontFormatException {
        TextLine line = label(text).line();
        // With a whole-pixel start, the distances between glyphs stay the same wherever the text moves.
        line.drawDeferred(Math.round(x), Math.round(y), glyph -> {
            if (!atlas.prepare(glyph.layers())) {
                return; // leave a gap until all layers are there, the other glyphs are already in place
            }
            int segmentColor = 0xFF000000 | text.chunks.get(glyph.segmentIndex()).color();
            for (DeferredLayer layer : glyph.layers()) { // from bottom to top
                atlas.draw(layer, layer.color(segmentColor), batch); // or the color from the palette of the font
            }
        });
    }

    private Label label(StylizedText text) throws FontFormatException {
        List<String> parts = text.chunks.stream()
                .map(chunk -> NOT_IN_LINE.matcher(chunk.text()).replaceAll(" ")).toList();
        Label label = labels.get(parts);
        if (label == null) {
            TextLine line = font.layout(new SegmentedText(parts), options, layouts);
            label = measure(line); // measuring also finds malformed color layers
            labels.put(parts, label);
        }
        return label;
    }

    private static Label measure(TextLine line) throws FontFormatException {
        PlacedTextLine placed = line.place(0, 0);
        int width = (int) Math.ceil(Math.max(line.advanceWidth(), 0));
        Optional<PixelBounds> ink = placed.colorInkBounds(); // relative to the baseline
        int top = (int) Math.floor(Math.min(ink.map(PixelBounds::top).orElse(0.0), 0));
        int bottom = (int) Math.ceil(Math.max(ink.map(PixelBounds::bottom).orElse(0.0), 0));
        PixelBounds logical = placed.logicalBounds();
        return new Label(line, new TextBounds(width, top, bottom), ink.map(logical::union).orElse(logical));
    }

    @Override
    public void close() {
        labels.clear();
        layouts.clear(); // it refers to the font
        atlas.close();
    }
}
```

### Positioning backgrounds

Use the advance for text flow. Use `background(text)` to paint one rectangle for the whole label, including empty spaces and overhangs. Add the same rounded pen and baseline used by `drawText`, then floor the left and top edges and ceil the right and bottom edges. This works because this example uses whole-pixel positions. For fractional origins, compute `line.place(x, y).bounds()` at the actual position. If a shadow extends outside the rectangle, include its translated bounds too.

For example, Segoe Print Bold at 26 ppem gave `j16f` an advance of 55.85 px in a local check with 4 horizontal positions per pixel. Its bitmap started at −5 and was 64 pixels wide. A 56-pixel background starting at the pen misses ink on both sides. With several labels that overlap, the application still needs to merge their rectangles or composite their backgrounds once to avoid darkening the overlap.

### What this example relies on

- **Stable positions.** Layout never needs a mask. A glyph that is not ready leaves a gap, and nothing moves when it appears. Text can be measured before any glyph is rasterized.
- **One request per mask.** Equal keys mean equal pixels, whatever the text, color, segment or position. The `pending` map is therefore all it takes to avoid duplicates, also between lines and layers.
- **Complete glyphs.** All layers of a glyph arrive in one call. If one is missing or failed, the example draws none of them.
- **Two kinds of colors.** `layer.color(segmentColor)` returns its argument for ordinary letters and for layers in the color of the text. Other layers have a fixed color from the palette. To fade text, multiply the alpha of the result, which covers both.
- **Draw order.** Glyphs come in the order of the text and layers from bottom to top. They can overlap, so keep the order within a batch. For a drop shadow, draw the whole text into an earlier batch first, with the shadow color for every layer. CheatUtils already has `FONT_SHADOW` and `FONT` for this.
- **Uploads before quads.** `AtlasTexture` replaces its texture and moves its items when it grows. This is safe only while no quad of the frame refers to it, so uploads belong at the start of the frame and not into `drawText`.
- **Lifetime.** A `GlyphRequest` has only the outline and settings. A task that runs after `close()` is harmless and keeps neither the font nor the atlas in memory. Do not capture the atlas in the task, or a `Cleaner` as in `GlyphRenderer` cannot release it.
- **Memory limits.** The example caps cached labels at 256 and uploads at 64 per frame. It has no byte budget for the atlas or pending masks. A real application should cap both, use a bounded worker queue and evict or replace the atlas between frames. A texture resize can change the UVs of every sprite.
- **Strict segments.** Reject broken boundaries before populating the cache. For script input the application can move a split to the end of the grapheme, keeping the first character’s color, or skip the invalid label. The library reports the UTF-16 index. Preserve all valid boundaries even when adjacent colors happen to match.
- **Limits.** Skip text that is far off the screen. Coordinates more than 2<sup>30</sup> pixels from 0 cause an `IllegalArgumentException`.

To avoid gaps when a text first appears, call `drawDeferred` once in advance with a target that only calls `prepare`.

### Differences to expect in CheatUtils

- **Size.** To preserve an existing STB pixel height, use the distance from ascender to descender in the font's horizontal header (`hhea`), excluding the line gap.

  ```java
  ScaledFont font = ScaledFont.forPixelHeight(face, size);
  ```

  The factory uses the default instance and falls back to the usual layout metrics if the header is missing or the distance is nonpositive. The requested height sets the scale. `font.lineHeight()` can differ because layout may use typographic metrics from `OS/2` and includes the line gap.
- **Width.** `GlyphFontRenderer` adds the left side bearing to the advance width, but STB already includes it in the position of the bitmap. At equal scales, removing that extra term changes the width by the sum of those bearings before kerning, substitutions and rounding.
- **Characters.** It handles one `char` at a time without kerning. The new path handles supplementary code points, including many emoji, and applies supported ligatures and mark positioning.

## Types and methods

Everything stays in `com.zergatul.font.ttf`. Facades can then use the internals without making them public, and no code has to move. A separate package would need public bridges into this one, which is the leak that we want to avoid. Internal types stay package-private, so users only see those below.

The approach is a hybrid of selective promotion and small facades. Classes are promoted one method at a time, since their other members stay package-private. A public record exposes its components and canonical constructor. A public interface exposes its abstract methods. They are only promoted if nothing in them is internal, and otherwise become final classes or stay behind a facade.

All of these are available.

```java
// Fonts
public final class FontFile {
    public static List<FontInfo> inspect(Path path) throws IOException; // reads only a few KB, without loading the font
    public static FontFile open(Path path) throws IOException; // reads the whole file and closes it
    public static FontFile parse(byte[] data) throws FontFormatException; // takes a defensive copy
    public int faceCount(); // more than 1 for a collection
    public FontFace face(int index) throws FontFormatException;
}
public record FontInfo(int faceIndex, Optional<String> fullName, List<String> alternativeFullNames,
        Optional<String> family, Optional<String> style, boolean monospace) {}
public final class FontFace {
    public Optional<String> fullName();
    public List<VariationAxis> axes(); // empty if the font is not variable
    public List<NamedInstance> namedInstances();
    public int paletteCount(); // for color glyphs, 0 if there are none
    public FontInstance instance(VariationSettings settings) throws FontFormatException;
    public FontInstance namedInstance(int index) throws FontFormatException;
}
public final class FontInstance { // identity equality
    public FontFace face();
}
public record VariationSettings(Map<String, Double> values) {
    public static final VariationSettings DEFAULT;
    public VariationSettings with(String tag, double value);
}
public final class VariationAxis {
    public String tag(); // such as "wght"
    public double minValue();
    public double defaultValue();
    public double maxValue();
    public boolean hidden(); // in user interfaces
    public Optional<String> name();
}
public final class NamedInstance {
    public Optional<String> name();
    public Optional<String> postScriptName();
    public List<Double> values(); // in the order of the axes
}
public final class ScaledFont {
    public static ScaledFont forPixelHeight(FontFace face, double height); // ascender to descender, default instance
    public ScaledFont(FontFace face, double pixelsPerEm); // default settings of a variable font
    public ScaledFont(FontInstance instance, double pixelsPerEm);
    public FontInstance instance();
    public FontFace face();
    public double pixelsPerEm();
    public double ascender();   // pixels above the baseline, at least 0
    public double descender();  // at most 0
    public double lineHeight(); // distance between baselines
    public TextLine layout(String text) throws FontFormatException;
    public TextLine layout(String text, TextOptions options) throws FontFormatException;
    public TextLine layout(String text, TextOptions options, LayoutCache cache) throws FontFormatException;
    public TextLine layout(SegmentedText text, TextOptions options) throws FontFormatException;
    public TextLine layout(SegmentedText text, TextOptions options, LayoutCache cache) throws FontFormatException;
}
public class FontFormatException extends IOException {}

// Layout
public final class TextOptions { // immutable
    public static final TextOptions DEFAULT;
    public TextOptions withFallback(List<FontFace> faces); // replaces a list or provider, empty disables fallback
    public TextOptions withFallbackProvider(FallbackProvider provider); // replaces a list or provider
    public TextOptions withFallbackStrategy(FallbackStrategy strategy); // for both
    public TextOptions withKerning(boolean kerning); // AUTO or NONE
    public TextOptions withKerning(KerningMode mode);
    public TextOptions withLigatures(boolean ligatures); // optional ones only
    public TextOptions withLetterSpacing(double pixels);
    public TextOptions withFigureSpacing(FigureSpacing spacing);
    public TextOptions withFigureStyle(FigureStyle style);
    public TextOptions withSmallCaps(SmallCaps smallCaps);
    public TextOptions withScript(String script); // with its default language
    public TextOptions withScript(String script, String language); // OpenType tags
    public TextOptions withHinting(Hinting hinting);
    public TextOptions withPalette(FontFace face, int palette); // for this face only
    public TextOptions withSubpixelSteps(int stepsPerPixel); // horizontal, from 1 to 64
    public TextOptions withSamples(int samplesPerAxis); // antialiasing, from 1 to 64
}
public interface FallbackProvider {
    Iterable<FontFace> candidates(int codePoint); // in the order of preference
    default FontInstance instance(FontFace face) throws FontFormatException; // default settings unless overridden
}
public enum FallbackStrategy { CHARACTER, COMBINING_SEQUENCE }
public enum KerningMode { NONE, AUTO, EXCEPT_DIGITS } // the last one is AUTO without pairs that have a digit
public enum FigureSpacing { DEFAULT, PROPORTIONAL, TABULAR }
public enum FigureStyle { DEFAULT, LINING, OLD_STYLE }
public enum SmallCaps { NONE, LOWERCASE, UPPERCASE, ALL } // which letters are replaced
public enum Hinting { NONE, ANTIALIASED, MONOCHROME }
public final class SegmentedText {
    public SegmentedText(List<String> segments);
    public static SegmentedText of(String text);
    public List<String> segments();
    public String text();
    public int start(int segmentIndex);
}
public final class LayoutCache { // for one thread at a time
    public LayoutCache();
    public LayoutCache(int maxPlans, long maxOutlineBytes); // only plans and outlines
    public LayoutCache(int maxPlans, long maxOutlineBytes, int maxHintedSizes, long maxHintedBytes);
    public void remove(FontFace face);
    public void clear();
}
public final class TextLine { // immutable
    public ScaledFont font();
    public double advanceWidth();
    public PlacedTextLine place(double x, double baselineY);
    public ColorImage toImage(int argb) throws FontFormatException;
    public void drawDeferred(double x, double baselineY, Consumer<DeferredGlyph> target) throws FontFormatException;
}
public final class PlacedTextLine {
    public PixelBounds logicalBounds();
    public Optional<PixelBounds> colorInkBounds() throws FontFormatException; // includes ordinary glyphs
    public PixelBounds bounds() throws FontFormatException; // both together
    public void drawTo(ColorImage image, int argb) throws FontFormatException;
    public void drawTo(ColorImage image, IntUnaryOperator colorOfSegment) throws FontFormatException;
}
public record PixelBounds(double left, double top, double right, double bottom) {
    public PixelBounds union(PixelBounds other);
}

// Pixels
public final class ColorImage {
    public static ColorImage covering(PixelBounds area);
    public int left();
    public int top();
    public int width();
    public int height();
    public int[] pixels(); // not a copy
    public void fill(int argb);
}

// Deferred rendering
public final class DeferredGlyph {
    public int segmentIndex();
    public int textIndex(); // in SegmentedText.text()
    public List<DeferredLayer> layers(); // at least one, from bottom to top
}
public final class DeferredLayer {
    public int x(); // add CoverageMask.left()
    public int y(); // add CoverageMask.top()
    public GlyphKey key();
    public int color(int textColor);
    public GlyphRequest request(); // on the thread that draws, only if the mask is missing
}
public final class GlyphKey { // value equality, no reference to the font
    public boolean isFrom(FontFace face);
}
public final class GlyphRequest {
    public GlyphKey key();
    public CoverageMask rasterize(); // on any thread
}
public record CoverageMask(int left, int top, int width, int height, byte[] coverage) {
    public boolean isEmpty();
}
```

There are 28 public types. The shortest path only needs a face, a size, text and a foreground color. The extra methods support layout reuse, explicit fallback and asynchronous rendering.

- **Units** are pixels of the target, as `double` for measurements and `int` for masks. Font units never appear. Lay out text at its final size instead of scaling it, for example at the GUI scale of a game.
- **Threads.** Threads can share files, faces, instances, scaled fonts, lines, placed lines, keys and requests. Sharing options requires a thread-safe provider if one is configured. Treat mask coverage as read-only. Use each `LayoutCache` and `ColorImage` on one thread at a time. Consume `DeferredGlyph` and `DeferredLayer` within the draw callback and pass the result of `request()` to workers.
- **Memory.** Library objects require no explicit close. Options retain their fallback faces or their provider. A selected palette does not retain its face. Each instance retains its face, and each face keeps its default instance. Lines and layout caches can retain fonts. Lines release the provider, options and unused fallback fonts after layout. Keys, requests and masks are independent of font data. The image owns its writable pixels. Treat the shared array from `CoverageMask.coverage()` as read-only. For a RAM cache, key masks by `GlyphKey` and remember empty masks as completed. Use `key.isFrom(face)` to evict one face from a shared cache.
- **Errors.** `FontFormatException` means that the font is damaged or not supported. `IllegalArgumentException` means that the text or a value cannot be used.

### Internal types and features

The following types and features stay internal. They include all table parsers, `FontReader`, `FontFallback`, normalized coordinates, name IDs, outlines and path sinks, the TrueType interpreter, `LayoutPlan`, glyph IDs, lookups, tags of single features, kerning traces and custom rasterizers. The synchronous `GlyphCache` does too, because `prepare` can call `request().rasterize()` directly for the same effect.

## Backing it with the current code

The facades mostly fill in arguments of internal methods.

| Public | Internal |
| --- | --- |
| `FontFile.open(path)`, `parse(data)` | `new FontFile(FontReader.open(path))`, `new FontFile(new FontReader(data.clone()))` |
| `FontFile.inspect(path)` | `FontInspector.inspect(channel)`, which uses `TableDirectory` and `NameTable` on the parts that it reads |
| `ScaledFont.ascender()` and others | Delegate to `lineMetrics()` and keep the metrics source internal |
| `TextOptions` | `LayoutSettings`, `FontFallback` and `LineRendering`, which has the positioning, the rasterizer and the palettes |
| `font.layout(text, options)` | `TextLine.layOut(font, fallback, segments, settings, PairAdjustment.NO_TRACE, new LayoutPlanCache(0), Optional.empty())`, followed by `hinted(hints)` if this is selected, and by `with(rendering)`. The fallback is `FontFallback.NONE`, or `FontFallback.of(faces)` or `FontFallback.of(provider)` followed by `with(strategy)`. |
| `withKerning(mode)` | `Kerning.NONE` or `AUTO`, and `LayoutSettings.excludesDigits()` for `EXCEPT_DIGITS`, which uses the same plan as `AUTO` |
| `withFigureSpacing`, `withFigureStyle`, `withSmallCaps`, `withLigatures` | `Substitutions`, but never `NONE`, so that required features stay |
| `withHinting(MONOCHROME)` | `HintedMonochromeRasterizer` around the one for the samples |
| `withPalette(face, index)` | `FacePalettes`, a `PaletteSelection` that refers to `face.key()` |
| `FontFace.axes()`, `namedInstances()` | Those of `variations()`, or empty lists |
| `FontFace.instance(settings)` | The same method, which normalizes the settings |
| `FontFace.namedInstance(index)` | `instance(variations.normalizeInstance(index))` |
| `FallbackProvider` | Adapted to a `FontFallback`, whose `select` methods and strategy stay internal |
| `TextLine.place(x, y)` | `place(x, y, positioning)` with that of the line |
| `PlacedTextLine.colorInkBounds()` | The same method. Hinted glyphs count with `Rasterizer.hintedBounds`, which includes drop-out control for monochrome ones. `inkBounds()` stays internal for the viewer’s monochrome mode. |
| `font.layout(text, options, cache)` | The same with the `LayoutPlanCache` and the `OutlineCache` of the `LayoutCache`, and its `HintCache` for hinting |
| `GlyphKey.isFrom(face)` | `this.face() == face.key()` |
| `DeferredGlyph` | Segment and text index of the `LineGlyph`, with its `List<DeferredLayer>` |
| `DeferredLayer.x()`, `y()`, `key()`, `request()` | The same methods of `DeferredLayer.mask()` |

`TextLine.toImage` places the line at the origin, creates an image for its `bounds()` and calls `drawTo`. This passes every layer to the image, either with the color of its segment or with the one from the palette. The rasterizer comes from the line. Deferred drawing works in the same way.

```java
// TextLine.drawDeferred(x, baselineY, target)
drawDeferred(x, baselineY, rendering.positioning(), rendering.rasterizer(), rendering.colors(),
        (glyph, layers) -> target.accept(new DeferredGlyph(glyph, layers)));

// DeferredLayer.color(textColor)
return layer.usesForeground() ? textColor : color;
```

## Gaps

Nothing is missing for either example. These limitations can be addressed separately.

- **Speed.** The reference rasterizer tests every sample. Large glyphs and a burst of new requests can be expensive. Exposing the sample count leaves room for a faster implementation later.
- **Work on the render thread.** Layout, reading outlines and checking color layers for the first draw are not deferred. To avoid this, an application can lay out a line on a worker with a `LayoutCache` of its own, call `place(0, 0).colorInkBounds()` to check its layers, and pass it to the render thread. `request()` still reads the outlines of missing color layers there.
- **Checked exceptions while drawing.** `drawDeferred` can throw a `FontFormatException` for a malformed color layer. After a successful `colorInkBounds()` this does not happen, but the compiler does not know it.
- **Line metrics of variable fonts.** They are always those of the default settings, because `MVAR` is not read. Variations of the choice of ligatures and other lookups are ignored too, and version 2 of `avar` is not supported.
- **Loading fallback fonts.** A provider loads fonts on the thread of the layout. There is no asynchronous form that draws the text without the font until it is there.
- **Hinting.** Only the default settings of TrueType fonts are supported, and an application cannot find out which fonts or glyphs were hinted.
- **Text.** There is no wrapping, bidirectional text or complex shaping, see [Limitations](../README.md#limitations).

## Defaults

These defaults are provisional and may change as we integrate CheatUtils. Use `TextOptions` to select the settings your application depends on.

| Option | Internal | Public | Reason |
| --- | --- | --- | --- |
| Kerning | `NONE` | On (`AUTO`) | Use the font’s pair adjustments, including across segment boundaries. |
| Ligatures | `NONE` | On (`STANDARD`) | Allow standard ligatures within a segment at zero letter spacing. |
| Ligatures turned off | `NONE`, without required ones | `STANDARD.withoutOptionalLigatures()` | Keeps what the script requires, as with letter spacing |
| Combining marks | `NONE` | Always attached and stacked (`GPOS_STACKED`) | Otherwise accents are next to their letter |
| Script and language | `latn`, `dflt` | The same | |
| Digits and small capitals | None | Digits by default of the font, no small capitals | |
| Subpixel steps | No default, 4 by 1 in the viewer | 4 by 1 | Better spacing for images. An atlas needs up to 4 masks per glyph, so the atlas example uses 1. |
| Samples per axis | No default, 8 in the viewer | 8 | 64 samples per pixel give 65 coverage levels including both endpoints. |
| Color layers | Separate calls | Always on, palette 0 unless selected for a face | U+FE0E still requests text for a character |
| Fallback | No candidates, `CHARACTER` | No candidates unless supplied, `COMBINING_SEQUENCE` | Discovery stays with the application. A shared face keeps marks attached to their letter. |
| Settings of variable fonts | Default instance | The same, also for fallback fonts | Independent of the primary font. A provider can select others. |
| Hinting | Off | Off (`NONE`) | It changes the shapes and widths of the design, so opt in at layout time. |
| `LayoutCache` | No default | 8 plans, 8 MiB of outlines, and 8 sizes with 4 MiB of hinted glyphs | Values from the README, not measured for this purpose |

## Stages

Review each stage independently. Keep existing internal behavior and tests intact.

| Stage | Content | Done when | Status |
| --- | --- | --- | --- |
| 73 | This proposal | Both usage patterns have been exercised against the renderer and the decisions are ready for review | Done |
| 74 | Prepare the four records for selective exposure and test their value semantics. Keep all types package-private. | Existing tests pass, including mask cache reuse and concurrency checks | Done |
| 75 | Fonts, options, layout, explicit fallback and `ColorImage` | The bitmap example runs from another package, with tests for overhangs, blank lines, empty text and fallback | Done |
| 76 | `DeferredGlyph`, `DeferredLayer`, `GlyphKey`, `GlyphRequest`, `CoverageMask`, `LayoutCache` | The atlas example runs from another package with a fake texture and controlled workers, and matches `toImage` pixel by pixel | Done |
| 77 | Lazy fallback and variations | Their examples run from another package | Done |
| 78 | Hinting, figures, small capitals, script and palettes | `bounds()` covers all pixels of monochrome text | Done |
| 79 | `FontFile.inspect` and `FontInfo` | Tests check every read for fonts and collections, and malformed files are handled | Done |
| Any time | Faster rasterizer | It matches the reference within an agreed tolerance | |

An artifact for other projects and changes to CheatUtils are separate steps after stage 76.

## Decisions

The API follows these.

1. **One options type.** Keep `TextOptions` immutable and use it for both layout and rendering. Hinting affects both. A later draw-only override could change the sampling rate without changing advances.
2. **Entry point.** Use `font.layout(text)` for the common case. Keep the existing type names and package. Keep the low-level static overloads private to the package.
3. **Fallback.** Accept an ordered list of faces, or a provider with its own method name, so that `withFallback(null)` stays unambiguous. The provider is only called during a layout, on its thread. The application is responsible for the lifetime of fonts and for concurrent calls.
4. **Bytes.** Copy a caller’s font data once on parse so later edits cannot invalidate the font. Share finished coverage arrays as read-only for fast uploads.
5. **Variations.** Settings belong to no font and instances to one face. A line has only one instance of each face. Axes and named instances are final classes, because their name IDs stay internal.
6. **Color layers.** They are always enabled. A separate monochrome option would need matching bounds, bitmap and deferred paths.
7. **Standard ligatures.** Enable them by default. Allow the application to disable them, and retain the existing suppression for nonzero letter spacing.
8. **Features.** Choices that exclude each other are enums instead of tags for arbitrary features, so that only supported ones can be selected. Discretionary ligatures stay internal for now.
9. **Hinting without support.** Draw the text without hinting instead of failing, so that the same options work for all fonts and sizes.
10. **Palettes.** Select them by face with an index that is checked immediately. The options only keep the key of the face.
