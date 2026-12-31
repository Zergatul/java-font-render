package com.zergatul.font.api;

import com.zergatul.font.ttf.ColorImage;
import com.zergatul.font.ttf.CoverageMask;
import com.zergatul.font.ttf.DeferredLayer;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.PixelBounds;
import com.zergatul.font.ttf.PlacedTextLine;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.SegmentedText;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the glyph atlas from docs/public-api.md with a texture in memory. Workers only do something when a test asks for
 * it, so the order of all events is fixed. {@link FontData#text()} describes the glyphs. At 16 pixels per em, all of its
 * units are pixels.
 */
class GlyphAtlasTest {

    private static final String ACCENT = "\u0301";
    private static final String GRIN = "\uD83D\uDE00"; // the shape of "f" in red, and that of "j" in the text color
    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFF0000FF;

    private final FontFace face = face(FontData.text());
    private final Workers workers = new Workers();
    private final Texture texture = new Texture();

    // Code from docs/public-api.md. Keep both the same.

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

    static final class GlyphAtlas<S> implements AutoCloseable {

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

    static final class StylizedTextRenderer<S> implements AutoCloseable {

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

    // What the application has around this code

    private record Chunk(String text, int color) {}

    /** Colors do not have any alpha, as in CheatUtils. */
    static final class StylizedText {

        final List<Chunk> chunks;

        StylizedText(Chunk... chunks) {
            this.chunks = List.of(chunks);
        }

        SegmentedText segments() {
            return new SegmentedText(chunks.stream().map(Chunk::text).toList());
        }
    }

    record TextBounds(int width, int top, int bottom) {}

    /** Keeps tasks until a test runs them, always on a thread of their own. */
    private static final class Workers implements Executor {

        private final List<Runnable> tasks = new ArrayList<>();
        private int submitted;
        private int capacity = Integer.MAX_VALUE;

        @Override
        public void execute(Runnable task) {
            if (tasks.size() >= capacity) {
                throw new RejectedExecutionException();
            }
            tasks.add(task);
            submitted++;
        }

        void run(int index) {
            Thread worker = Thread.ofPlatform().start(tasks.remove(index));
            try {
                worker.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                run(tasks.size() - 1); // The order must not matter.
            }
        }
    }

    /** Place of a glyph in the sheet. */
    private record Sprite(Texture texture, int row, int width, int height) {}

    /** Puts one glyph below the other into a sheet that is replaced when it is full. */
    private static final class Texture implements GlyphTexture<Sprite> {

        private static final int WIDTH = 256;

        private final Thread owner = Thread.currentThread();
        private byte[] texels = new byte[WIDTH];
        private int rows;
        private int count;
        private boolean isClosed;

        @Override
        public Sprite add(byte[] coverage, int width, int height) {
            check();
            assertTrue(width > 0 && width <= WIDTH && height > 0);
            assertEquals(width * height, coverage.length);
            Sprite sprite = new Sprite(this, rows, width, height);
            rows += height;
            if (rows * WIDTH > texels.length) {
                texels = Arrays.copyOf(texels, 2 * rows * WIDTH);
            }
            for (int y = 0; y < height; y++) {
                System.arraycopy(coverage, y * width, texels, (sprite.row + y) * WIDTH, width);
            }
            count++;
            return sprite;
        }

        int coverage(Sprite sprite, int x, int y) {
            check();
            return Byte.toUnsignedInt(texels[(sprite.row + y) * WIDTH + x]);
        }

        private void check() {
            assertSame(owner, Thread.currentThread());
            assertFalse(isClosed);
        }

        @Override
        public void close() {
            check();
            isClosed = true;
        }
    }

    /** Draws quads into an image like a graphics card, with the same blending as the library. */
    private record Screen(ColorImage image) implements QuadBatch<Sprite> {

        Screen() {
            this(ColorImage.covering(new PixelBounds(-40, -40, 160, 60)));
        }

        @Override
        public void quad(int x, int y, int width, int height, Sprite sprite, int argb) {
            assertEquals(List.of(sprite.width, sprite.height), List.of(width, height)); // one texel per pixel
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    int coverage = sprite.texture.coverage(sprite, column, row);
                    blend(image, x + column, y + row, argb, coverage);
                }
            }
        }
    }

    /** Puts a color over a pixel, rounding every component of the exact result once. */
    private static void blend(ColorImage image, int x, int y, int argb, int coverage) {
        assertTrue(x >= image.left() && x < image.left() + image.width());
        assertTrue(y >= image.top() && y < image.top() + image.height());
        int index = (y - image.top()) * image.width() + x - image.left();
        int below = image.pixels()[index];
        long above = (long) (argb >>> 24) * coverage; // of 255 * 255
        long rest = (below >>> 24) * (255 * 255 - above); // of 255 * 255 * 255
        long total = above * 255 + rest;
        int result = (int) ((2 * total + 255 * 255) / (2 * 255 * 255)) << 24;
        if (result == 0) {
            image.pixels()[index] = 0;
            return;
        }
        for (int shift = 0; shift < 24; shift += 8) {
            long sum = (argb >> shift & 0xFF) * above * 255 + (below >> shift & 0xFF) * rest;
            result |= (int) ((sum + total / 2) / total) << shift;
        }
        image.pixels()[index] = result;
    }

    // Comparison with direct drawing

    @Test
    void matchesDirectDrawing() throws FontFormatException {
        FontFace small = face(FontData.characters("h" + ACCENT, 32));
        StylizedText text = new StylizedText(
                new Chunk("jbb f", 0x102030), new Chunk("", 0), new Chunk("jb" + ACCENT + ACCENT, 0x00FF00),
                new Chunk(GRIN + "f", 0x0000FF), new Chunk("fj", 0xFFFFFF), new Chunk("h" + ACCENT + "?", 0x804020),
                new Chunk(GRIN + "\uFE0E", 0xC0C0C0));
        for (double size : new double[] { 16, 13.7, 21.3 }) {
            for (double spacing : new double[] { 0, 0.6, -1.25 }) {
                Workers workers = new Workers();
                try (StylizedTextRenderer<Sprite> renderer = new StylizedTextRenderer<>(
                        face, size, spacing, List.of(small), new GlyphAtlas<>(new Texture(), workers))) {
                    ScaledFont font = new ScaledFont(face, size);
                    TextOptions options = TextOptions.DEFAULT.withFallback(List.of(small))
                            .withLetterSpacing(spacing).withSubpixelSteps(1);
                    TextLine line = font.layout(text.segments(), options);

                    Screen empty = new Screen();
                    renderer.beginFrame();
                    renderer.drawText(empty, text, 0, 0);
                    assertArrayEquals(new Screen().image.pixels(), empty.image.pixels());
                    workers.runAll();
                    int submitted = workers.submitted;
                    renderer.beginFrame();
                    // The renderer rounds the start of the line itself.
                    for (float[] start : new float[][] { { 0, 0 }, { 3.4f, -5.6f }, { -7.5f, 8.5f } }) {
                        Screen screen = new Screen();
                        renderer.drawText(screen, text, start[0], start[1]);
                        ColorImage expected = new Screen().image;
                        line.place(Math.round(start[0]), Math.round(start[1])).drawTo(expected,
                                segment -> 0xFF000000 | text.chunks.get(segment).color());
                        assertArrayEquals(expected.pixels(), screen.image.pixels());
                    }
                    assertEquals(submitted, workers.submitted);
                    assertEquals((float) font.lineHeight(), renderer.getLineHeight());
                }
            }
        }
    }

    /** Without the adapter, so that glyphs can start at a fraction of a pixel and the text can be translucent. */
    @Test
    void matchesImagesAtFractions() throws FontFormatException {
        double[][] starts = { { 0, 0 }, { 0.3, 0.49 }, { -2.9, -0.51 }, { 5.125, 3 } };
        for (int steps : new int[] { 1, 4, 7 }) {
            TextOptions options = TextOptions.DEFAULT.withSubpixelSteps(steps).withSamples(3 + steps);
            TextLine line = new ScaledFont(face, 14.9).layout("jbb" + GRIN + "fj f" + ACCENT, options);
            GlyphAtlas<Sprite> atlas = new GlyphAtlas<>(new Texture(), workers);
            for (double[] start : starts) {
                line.drawDeferred(start[0], start[1], glyph -> atlas.prepare(glyph.layers()));
            }
            workers.runAll();
            atlas.uploadFinished(Integer.MAX_VALUE);
            for (int color : new int[] { RED, 0x80402010, 0 }) {
                for (double[] start : starts) {
                    PlacedTextLine placed = line.place(start[0], start[1]);
                    ColorImage expected = ColorImage.covering(placed.bounds());
                    placed.drawTo(expected, color);
                    Screen screen = new Screen(ColorImage.covering(placed.bounds()));
                    line.drawDeferred(start[0], start[1], glyph -> {
                        assertTrue(atlas.prepare(glyph.layers()));
                        glyph.layers().forEach(layer -> atlas.draw(layer, layer.color(color), screen));
                    });
                    assertArrayEquals(expected.pixels(), screen.image.pixels());
                    if (start == starts[0]) {
                        assertArrayEquals(line.toImage(color).pixels(), screen.image.pixels());
                    }
                }
            }
        }
    }

    // Drawing while masks are missing

    @Test
    void glyphsAppearWhenAllOfTheirLayersAreReady() throws FontFormatException {
        StylizedText text = new StylizedText(new Chunk("b", 0x00FF00), new Chunk(GRIN, 0x0000FF),
                new Chunk("b", 0xFF0000));
        try (StylizedTextRenderer<Sprite> renderer = renderer(new GlyphAtlas<>(texture, workers))) {
            for (int frame = 0; frame < 3; frame++) { // Both layers are requested at once, and nothing twice.
                assertBoxes(draw(renderer, text));
                assertEquals(3, workers.tasks.size());
            }

            // The topmost layer comes first. Without the one below it, nothing of the glyph is drawn.
            workers.run(2);
            assertBoxes(draw(renderer, text));
            assertEquals(1, texture.count);

            // Both boxes are already at their final places.
            Box first = new Box(1, -8, 5, 0, GREEN);
            Box last = new Box(19, -8, 23, 0, RED);
            workers.run(0);
            assertBoxes(draw(renderer, text), first, last);

            workers.run(0);
            Box face = new Box(6, -8, 15, 0, RED); // color of the font
            Box hook = new Box(4, -6, 8, 3, BLUE); // color of the segment
            assertBoxes(draw(renderer, text), first, face, hook, last);
            assertEquals(3, texture.count);
            assertEquals(3, workers.submitted);
        }
    }

    @Test
    void measurementsDoNotNeedAnyMasks() throws FontFormatException {
        StylizedText text = new StylizedText(new Chunk("j\t", 0), new Chunk(GRIN, 0));
        try (StylizedTextRenderer<Sprite> renderer = renderer(new GlyphAtlas<>(texture, workers))) {
            TextBounds bounds = renderer.getTextSize(text);
            assertEquals(new TextBounds(3 + 4 + 12, -8, 3), bounds);
            assertEquals(new PixelBounds(-2, -12, 19, 4), renderer.background(text));
            assertEquals(0, workers.submitted);
            draw(renderer, text);
            workers.runAll();
            draw(renderer, text);
            assertEquals(bounds, renderer.getTextSize(text));
        }
    }

    @Test
    void everyMaskIsRequestedOnce() throws FontFormatException {
        try (StylizedTextRenderer<Sprite> renderer = renderer(new GlyphAtlas<>(texture, workers))) {
            // The emoji consists of "f" and "j", in any color and segment. Its layers wait for the same masks.
            draw(renderer, new StylizedText(new Chunk("f", 1), new Chunk("j f", 2)));
            assertEquals(3, workers.submitted);
            draw(renderer, new StylizedText(new Chunk(GRIN, 3), new Chunk("j", 4)));
            assertEquals(3, workers.submitted);
            workers.runAll();
            draw(renderer, new StylizedText(new Chunk(GRIN + " " + GRIN, 5)));
            assertEquals(3, workers.submitted);
            assertEquals(2, texture.count); // The space is ready, but has no place in the texture.

            draw(renderer, new StylizedText(new Chunk("fjj", 6))); // The ligature is another glyph.
            assertEquals(4, workers.submitted);
        }
        assertTrue(texture.isClosed);
    }

    @Test
    void uploadsAreLimited() throws FontFormatException {
        GlyphAtlas<Sprite> atlas = new GlyphAtlas<>(texture, workers);
        TextLine line = new ScaledFont(face, 16).layout("b" + GRIN);
        line.drawDeferred(0, 0, glyph -> atlas.prepare(glyph.layers()));
        workers.runAll();
        for (int count = 1; count <= 3; count++) {
            atlas.uploadFinished(1);
            assertEquals(count, texture.count);
        }
        line.drawDeferred(0, 0, glyph -> assertTrue(atlas.prepare(glyph.layers())));
    }

    @Test
    void rejectedTasksAreRequestedAgain() throws FontFormatException {
        StylizedText text = new StylizedText(new Chunk("b" + GRIN, 0x0000FF));
        workers.capacity = 2;
        try (StylizedTextRenderer<Sprite> renderer = renderer(new GlyphAtlas<>(texture, workers))) {
            draw(renderer, text);
            assertEquals(2, workers.submitted);
            workers.runAll();
            Box box = new Box(1, -8, 5, 0, BLUE);
            assertBoxes(draw(renderer, text), box); // requests the last layer
            assertEquals(3, workers.submitted);
            workers.runAll();
            assertBoxes(draw(renderer, text), box, new Box(6, -8, 15, 0, RED), new Box(4, -6, 8, 3, BLUE));
            assertEquals(3, workers.submitted);
        }
    }

    /** Only rasterizing can find out that a glyph is too large. */
    @Test
    void failedGlyphsStayHidden() throws FontFormatException {
        TextLine line = new ScaledFont(face, 16 * 1000).layout(" " + GRIN); // 9000 pixels
        GlyphAtlas<Sprite> atlas = new GlyphAtlas<>(texture, workers);
        for (int frame = 0; frame < 3; frame++) {
            atlas.uploadFinished(64);
            List<Integer> ready = new ArrayList<>();
            line.drawDeferred(0, 0, glyph -> {
                if (atlas.prepare(glyph.layers())) {
                    ready.add(glyph.textIndex());
                }
            });
            assertEquals(frame == 0 ? List.of() : List.of(0), ready);
            assertEquals(3, workers.submitted);
            workers.runAll();
        }
        assertEquals(0, texture.count);
        List<GlyphRequest> requests = new ArrayList<>();
        line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> requests.add(layer.request())));
        assertTrue(requests.getFirst().rasterize().isEmpty());
        assertThrows(IllegalArgumentException.class, requests.getLast()::rasterize);
    }

    // Lifetime

    @Test
    void lateResultsAreIgnored() throws FontFormatException {
        StylizedText text = new StylizedText(new Chunk("b" + GRIN, 0));
        StylizedTextRenderer<Sprite> closed = renderer(new GlyphAtlas<>(texture, workers));
        draw(closed, text);
        workers.run(0); // finished, but not collected
        assertEquals(2, workers.tasks.size());
        closed.close();
        workers.runAll(); // The texture would complain.
        assertEquals(0, texture.count);

        // Another atlas with the same font is not affected by the results of the first one.
        Texture other = new Texture();
        try (StylizedTextRenderer<Sprite> renderer = renderer(new GlyphAtlas<>(other, workers))) {
            assertBoxes(draw(renderer, text));
            assertEquals(3, workers.tasks.size());
            workers.runAll();
            draw(renderer, text);
            assertEquals(3, other.count);
        }
    }

    // Helpers

    private StylizedTextRenderer<Sprite> renderer(GlyphAtlas<Sprite> atlas) {
        return new StylizedTextRenderer<>(face, 16, 0, List.of(), atlas);
    }

    /** Draws one frame. */
    private static Screen draw(StylizedTextRenderer<Sprite> renderer, StylizedText text) throws FontFormatException {
        Screen screen = new Screen();
        renderer.beginFrame();
        renderer.drawText(screen, text, 0, 0);
        return screen;
    }

    private record Box(int left, int top, int right, int bottom, int color) {}

    /** Compares the whole screen with opaque boxes from bottom to top. */
    private static void assertBoxes(Screen screen, Box... boxes) {
        ColorImage expected = new Screen().image;
        for (Box box : boxes) {
            for (int y = box.top; y < box.bottom; y++) {
                for (int x = box.left; x < box.right; x++) {
                    expected.pixels()[(y - expected.top()) * expected.width() + x - expected.left()] = box.color;
                }
            }
        }
        assertArrayEquals(expected.pixels(), screen.image.pixels());
    }

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
