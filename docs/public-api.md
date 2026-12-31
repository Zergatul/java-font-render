# Public API proposal

**Draft for review.** The examples use a proposed Java API. At `e46b249` the library types are package-private. The [README](../README.md) describes that implementation.

The same layout should drive a one-line bitmap and a GPU renderer. Both need the advance for alignment, the ink for backgrounds, and the baseline for placement. Only the second needs to see individual masks.

- [From a font file to a bitmap](#from-a-font-file-to-a-bitmap)
- [Styled text with a glyph atlas](#styled-text-with-a-glyph-atlas)
- [Proposed API](#proposed-api)
- [Backing it with the current code](#backing-it-with-the-current-code)
- [Gaps](#gaps)
- [Defaults to review](#defaults-to-review)
- [Stages](#stages)
- [Open decisions](#open-decisions)

## From a font file to a bitmap

**Proposed.** This program writes one line of text to a transparent PNG file.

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

**Proposed.** Supply the faces in the order to try. For the original HP prefix, the application can load Segoe Print Bold, Segoe UI Symbol and Segoe UI Emoji once and reuse them across titles.

```java
static ColorImage title(FontFace primary, FontFace symbols, FontFace emoji) throws FontFormatException {
    ScaledFont font = new ScaledFont(primary, 26);
    TextOptions options = TextOptions.DEFAULT.withFallback(List.of(symbols, emoji));
    return font.layout("♡16 🙂", options).toImage(0xFFFF4040);
}
```

The options take a snapshot of the ordered list. The primary face sets the line metrics. A missing character uses the first usable candidate that covers it. The existing [fallback rules](../README.md#fallback-fonts) also handle combining marks and variation selectors. With no match the primary face supplies glyph 0. There is no implicit scan of system fonts.

### Several lines

**Proposed.** The library does not wrap or split text. An application can stack lines and draw them into one image. Blank lines keep their height.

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

## Styled text with a glyph atlas

This adapter illustrates how CheatUtils could use the API. It measures and draws text whose parts have their own colors, while workers rasterize new glyphs. The application keeps `StylizedText`, the choice of fonts, the worker pool, the atlas and all GPU resources. The library knows nothing about them. To keep the example independent of a graphics API, two small interfaces of the application stand for the GPU.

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

**Proposed.** The atlas owns finished glyphs and pending work. Only the request travels to a worker. The render thread collects completed masks before it starts a new batch.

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

**Proposed.** There is one renderer for each font and size, like `GlyphFontRenderer` today.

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

- **Size.** STB sizes are the distance from ascent to descent, while `ScaledFont` takes pixels per em. To keep the size of existing settings, convert it once:

  ```java
  ScaledFont unit = new ScaledFont(face, 1);
  double pixelsPerEm = size / (unit.ascender() - unit.descender());
  ```

  The result can differ slightly for fonts that ask for the metrics in `OS/2`, because STB always uses `hhea`.
- **Width.** `GlyphFontRenderer` adds the left side bearing to the advance width, but STB already includes it in the position of the bitmap. At equal scales, removing that extra term changes the width by the sum of those bearings before kerning, substitutions and rounding.
- **Characters.** It handles one `char` at a time without kerning. The new path handles supplementary code points, including many emoji, and applies supported ligatures and mark positioning.

## Proposed API

Everything stays in `com.zergatul.font.ttf`. Facades can then use the internals without making them public, and no code has to move. A separate package would need public bridges into this one, which is the leak that we want to avoid. Internal types stay package-private, so users only see those below.

The approach is a hybrid of selective promotion and small facades. Classes are promoted one method at a time, since their other members stay package-private. A public record exposes its components and canonical constructor. A public interface exposes its abstract methods. They are only promoted if nothing in them is internal, and otherwise become final classes or stay behind a facade.

```java
// Fonts
public final class FontFile {
    public static FontFile open(Path path) throws IOException; // reads the whole file and closes it
    public static FontFile parse(byte[] data) throws FontFormatException; // takes a defensive copy
    public int faceCount(); // more than 1 for a collection
    public FontFace face(int index) throws FontFormatException;
}
public final class FontFace {
    public Optional<String> fullName();
}
public final class ScaledFont {
    public ScaledFont(FontFace face, double pixelsPerEm);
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
    public TextOptions withFallback(List<FontFace> faces); // replaces the list, empty disables fallback
    public TextOptions withKerning(boolean kerning);
    public TextOptions withLigatures(boolean ligatures); // optional ones only
    public TextOptions withLetterSpacing(double pixels);
    public TextOptions withSubpixelSteps(int stepsPerPixel); // horizontal, from 1 to 64
    public TextOptions withSamples(int samplesPerAxis); // antialiasing, from 1 to 64
}
public final class SegmentedText {
    public SegmentedText(List<String> segments);
    public static SegmentedText of(String text);
    public List<String> segments();
    public String text();
    public int start(int segmentIndex);
}
public final class LayoutCache { // for one thread at a time
    public LayoutCache();
    public LayoutCache(int maxPlans, long maxOutlineBytes);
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

There are 16 public types. The shortest path only needs a face, a size, text and a foreground color. The extra methods support layout reuse, explicit fallback and asynchronous rendering.

- **Units** are pixels of the target, as `double` for measurements and `int` for masks. Font units never appear. Lay out text at its final size instead of scaling it, for example at the GUI scale of a game.
- **Threads.** The goal is to share fonts, options, lines, keys and requests across threads. Verify concurrent reads of fonts and lines before promising this. Use a `LayoutCache` and a `ColorImage` on one thread at a time. Consume `DeferredGlyph` and `DeferredLayer` within the draw callback. Only pass the result of `request()` to workers.
- **Memory.** Library objects require no explicit close. Options retain their fallback faces. Lines and layout caches can retain fonts. Keys, requests and masks are independent of font data. The image owns its writable pixels. Treat the shared array from `CoverageMask.coverage()` as read-only. For a RAM cache, key masks by `GlyphKey` and remember empty masks as completed. Use `key.isFrom(face)` to evict one face from a shared cache.
- **Errors.** `FontFormatException` means that the font is damaged or not supported. `IllegalArgumentException` means that the text or a value cannot be used.

### Features for later

The proposed first version includes font collections and explicit fallback. Later steps can add variable instances, lazy fallback and hinting.

**Proposed for later**

```java
// Collections already work with the first version.
FontFile collection = FontFile.open(path);
for (int i = 0; i < collection.faceCount(); i++) {
    System.out.println(i + ": " + collection.face(i).fullName().orElse("?"));
}

// Variable fonts: keep the instance, it can be used at any size
FontInstance semiBold = face.instance(VariationSettings.DEFAULT.with("wght", 600));
ScaledFont font = new ScaledFont(semiBold, 32);

// Fallback fonts are already available. Hinting is proposed for a later stage.
TextOptions options = TextOptions.DEFAULT
        .withFallback(List.of(symbols, emoji))
        .withHinting(Hinting.ANTIALIASED);
```

| Feature | Public form | Notes |
| --- | --- | --- |
| Lazy fallback | A candidate provider and `FallbackStrategy` | Application code can load candidates on demand. Keep the internal `FontFallback` interface private until all types in its signatures are public. |
| Variations | `FontInstance`, `VariationSettings`, `VariationAxis`, `NamedInstance` | `FontFace` gets `instance(settings)`, `axes()`, `namedInstances()` and `namedInstance(index)`. Normalized coordinates stay internal. |
| Hinting | `enum Hinting { NONE, ANTIALIASED, MONOCHROME }` | Changes advance widths, so it is an option of the layout. Needs TrueType outlines and a whole number of pixels per em. Otherwise the text is drawn unhinted. Replaces the subpixel steps. |
| Other features | `withTabularFigures`, `withSmallCaps`, `withScript(script, language)`, `withPalette` | Already supported internally. Tabular figures would keep changing numbers in an overlay from moving. |

The following types and features stay internal. They include all table parsers, `FontReader`, outlines and path sinks, the TrueType interpreter, `LayoutPlan`, glyph IDs, lookups, kerning traces and custom rasterizers. The synchronous `GlyphCache` does too, because `prepare` can call `request().rasterize()` directly for the same effect.

## Backing it with the current code

The layout, measurement and deferred drawing of both examples exist. The facades mostly fill in arguments.

| Proposed | Current |
| --- | --- |
| `FontFile.open(path)`, `parse(data)` | `new FontFile(FontReader.open(path))`, `new FontFile(new FontReader(data.clone()))` |
| `ScaledFont.ascender()` and others | Delegate to `lineMetrics()` and keep the metrics source internal |
| `TextOptions` | `LayoutSettings`, `SubpixelPositioning(steps, 1)` and `ReferenceSupersamplingRasterizer(samples)` |
| `LayoutCache` | `LayoutPlanCache` and `OutlineCache`, later also `HintCache` |
| `font.layout(text, options, cache)` | Convert a string to `SegmentedText.of(text)` and call `TextLine.layOut(font, fallback, segments, settings, PairAdjustment.NO_TRACE, plans, Optional.of(outlines))`. Use `FontFallback.NONE` or `FontFallback.of(faces).with(FallbackStrategy.COMBINING_SEQUENCE)`. |
| `TextLine.place(x, y)` | `place(x, y, positioning)` |
| `PlacedTextLine.colorInkBounds()` | Promote directly. Keep `inkBounds()` internal for the viewer’s monochrome mode. |
| `GlyphKey.isFrom(face)` | `this.face() == face.key()` |
| `DeferredGlyph` | `LineGlyph` with its `List<DeferredLayer>` |
| `DeferredLayer.x()`, `y()`, `key()`, `request()` | The same methods of `DeferredLayer.mask()` |

The following implementation sketches use current internals. `positioning` and `rasterizer` would come from options stored on the line. `DeferredGlyph` is proposed.

```java
// TextLine.toImage(argb)
PlacedTextLine placed = place(0, 0, positioning);
PixelBounds logical = placed.logicalBounds();
ColorImage image = ColorImage.covering(placed.colorInkBounds().map(logical::union).orElse(logical));
placed.draw(rasterizer, new GlyphColors(argb), (glyph, layer) -> image.draw(layer));
return image;

// PlacedTextLine.drawTo(image, colorOfSegment)
draw(rasterizer, new GlyphColors(0), (glyph, layer) -> image.draw(layer.placed(),
        layer.layer().usesForeground() ? colorOfSegment.applyAsInt(glyph.glyph().segmentIndex()) : layer.color()));

// TextLine.drawDeferred(x, baselineY, target)
drawDeferred(x, baselineY, positioning, rasterizer, new GlyphColors(0),
        (glyph, layers) -> target.accept(new DeferredGlyph(glyph, layers)));

// DeferredLayer.color(textColor)
return layer.usesForeground() ? textColor : color;
```

## Gaps

The first version needs the following work.

1. **Records with internals.** `ScaledFont` has a `FontInstance`, `GlyphKey` has coordinates and a rasterizer key, `GlyphRequest` has an outline and a rasterizer, and `DeferredLayer` has a `ColorLayer`. They can become final classes with the same package-private accessors. Keep only intended constructors public. `equals` and `hashCode` must stay the same, which matters most for `GlyphKey`.
2. **A line does not know its options.** `TextLine` and `PlacedTextLine` have to keep the positioning and the rasterizer, also in the line that `hinted` returns.
3. **Different defaults.** The existing `TextLine.layOut(font, text)` turns off kerning, substitutions and mark positioning. Leave this internal overload unchanged. Put the new defaults in `ScaledFont.layout` and test the two paths independently.
4. **New code.** `TextOptions`, `LayoutCache`, `DeferredGlyph`, `bounds()`, `toImage`, `drawTo` and `drawDeferred` with one target.
5. **Tests from outside.** All tests are in the same package, so they cannot notice a missing `public`. Compile and run both examples from another package in the normal tests. A separate Gradle source set is optional.
6. **Thread safety.** Only rasterization has a documented contract. After loading, tables seem to be read only through independent slices of the data, and `TextLine` uses a concurrent map. A quick check with three threads that share a face found no differences, but a permanent test is needed before the documentation promises that fonts and lines can be shared.
7. **Javadoc.** Comments of the promoted types link to internal ones, which a public documentation cannot show.

These limitations can be addressed separately.

- **Speed.** The reference rasterizer tests every sample. Large glyphs and a burst of new requests can be expensive. Exposing the sample count leaves room for a faster implementation later.
- **Work on the render thread.** Layout, reading outlines and checking color layers for the first draw are not deferred. With immutable lines, an application could lay out text on a worker with a `LayoutCache` of its own.
- **Checked exceptions while drawing.** `drawDeferred` can throw a `FontFormatException` for a malformed color layer. After a successful `colorInkBounds()` this does not happen, but the compiler does not know it.
- **Monochrome hinting.** Drop-out control can fill pixels outside of the ink bounds, even for an outline without area. `bounds()` has to cover the actual pixels before `Hinting.MONOCHROME` is public, or `toImage` can cut them off.
- **Text.** There is no wrapping, bidirectional text or complex shaping, see [Limitations](../README.md#limitations).

## Defaults to review

The defaults of a public API are hard to change later. Today's shortest calls turn most features off, which is right for tests but not for users.

| Option | Current | Proposed | Reason |
| --- | --- | --- | --- |
| Kerning | `NONE` | On (`AUTO`) | Expected from any text renderer |
| Ligatures | `NONE` | On (`STANDARD`) | The same, but monospaced fonts for code can surprise |
| Ligatures turned off | `NONE`, without required ones | `STANDARD.withoutOptionalLigatures()` | Keeps what the script requires, as with letter spacing |
| Combining marks | `NONE` | Always attached and stacked (`GPOS_STACKED`) | Otherwise accents are next to their letter |
| Script and language | `latn`, `dflt` | The same | |
| Subpixel steps | No default, 4 by 1 in the viewer | 4 by 1 | Better spacing for images. An atlas needs up to 4 masks per glyph, so the atlas example uses 1. |
| Samples per axis | No default, 8 in the viewer | 8 | 64 samples per pixel give 65 coverage levels including both endpoints. |
| Color layers | Separate calls | Always on, palette 0 | U+FE0E still requests text for a character |
| Fallback | No candidates | No candidates unless supplied. Prefer a shared face for each combining sequence. | Discovery stays with the application. |
| Hinting | Off | Off | Later, opt in at layout time. |
| `LayoutCache` | No default | 8 plans and 8 MiB of outlines | Values from the README, not measured for this purpose |

## Stages

Review each stage independently. Keep existing internal behavior and tests intact.

| Stage | Content | Done when |
| --- | --- | --- |
| 73 | This proposal | Both usage patterns have been exercised against the renderer and the decisions are ready for review |
| 74 | Prepare the four records for selective exposure and test their value semantics. Keep all types package-private. | Existing tests pass, including mask cache reuse and concurrency checks |
| 75 | Fonts, options, layout, explicit fallback and `ColorImage` | The bitmap example runs from another package, with tests for overhangs, blank lines, empty text and fallback |
| 76 | `DeferredGlyph`, `DeferredLayer`, `GlyphKey`, `GlyphRequest`, `CoverageMask`, `LayoutCache` | The atlas example runs from another package with a fake texture and controlled workers, and matches `toImage` pixel by pixel |
| 77 | Lazy fallback and variations | Their examples run from another package |
| 78 | Hinting, figures, small capitals, script and palettes | `bounds()` covers all pixels of monochrome text |
| Any time | Faster rasterizer | It matches the reference within an agreed tolerance |

An artifact for other projects and changes to CheatUtils are separate steps after stage 76.

## Open decisions

These are recommendations for review. Production types remain package-private.

1. **One options type.** Keep `TextOptions` immutable and use it for both layout and rendering. Hinting affects both. A later draw-only override could change the sampling rate without changing advances.
2. **Entry point.** Use `font.layout(text)` for the common case. Keep the existing type names and package. Keep the low-level static overloads private to the package.
3. **Fallback.** Accept an ordered list of faces from the start. Defer provider callbacks until the lifetime and threading contract is clear.
4. **Bytes.** Copy a caller’s font data once on parse so later edits cannot invalidate the font. Share finished coverage arrays as read-only for fast uploads.
5. **Color layers.** Enable them by default. A separate monochrome option would need matching bounds, bitmap and deferred paths.
6. **Standard ligatures.** Enable them by default. Allow the application to disable them, and retain the existing suppression for nonzero letter spacing.
