package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintComparison.Contours;
import com.zergatul.font.ttf.HintComparison.Image;
import com.zergatul.font.ttf.HintedRasterizer.Mode;
import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Reads the instructions of a glyph and renders it with and without them, for the hinting window.
 *
 * <p>Both images of this library come from {@link ReferenceSupersamplingRasterizer} with the same samples, so they only
 * differ in their outline: the one of the font, and the one after {@link HintedFace} has executed the instructions. On
 * request, {@link MonochromeRasterizer} draws the hinted one instead, with or without the drop-out control of the font.
 * The other two images are from a {@link HintedRasterizer} if there is one. A failure of one image does not affect the
 * others.
 *
 * <p>An instance keeps what it has prepared for the last font, size and glyph. Changing the sample count redraws
 * only the sampled images. Changing the interpreter redraws only FreeType's images. It must not be used by several threads
 * at once.
 */
final class HintInspector {

    static final String UNAVAILABLE = "Not available. Start the viewer with -PfreeType to see it.";

    /** How to draw the hinted image of this library. The unhinted one always uses samples. */
    enum Pixels {

        SAMPLES,
        /** One bit per pixel without drop-out control. */
        MONOCHROME,
        /** One bit per pixel with the settings of the font. */
        MONOCHROME_WITH_DROP_OUT_CONTROL;

        private boolean isMonochrome() {
            return this != SAMPLES;
        }
    }

    /**
     * What to inspect.
     *
     * @param samplesPerAxis     only for this library
     * @param hintedPixels       only for the hinted image of this library
     * @param interpreterVersion only for the other renderer. This library always uses version 35.
     */
    record Subject(ViewerFont font, int glyphId, int pixelsPerEm, int samplesPerAxis, Pixels hintedPixels,
                   int interpreterVersion) {

        boolean isSameGlyph(Subject other) {
            return font == other.font && glyphId == other.glyphId;
        }
    }

    /** Everything to show for a subject. */
    record Inspection(HintReport report, ComparisonView.Content comparison) {}

    private record Size(ViewerFont font, int pixelsPerEm) {}

    private record ScaledGlyph(Size size, int glyphId) {}

    private record JavaGlyph(ScaledGlyph glyph, int samplesPerAxis, Pixels pixels) {}

    private record NativeGlyph(ScaledGlyph glyph, int interpreterVersion) {}

    private record Original(GlyphData glyph, double scale, Optional<Contours> contours, String note) {}

    private record Hinted(HintedGlyph glyph, Optional<Contours> contours, boolean skipsPrograms) {}

    /** Result of a step, or the reason why there is none. */
    private record Attempt<T>(Optional<T> value, String problem) {

        private interface Step<T> {
            T run() throws FontFormatException;
        }

        private static <T> Attempt<T> of(String action, Step<T> step) {
            try {
                return new Attempt<>(Optional.of(step.run()), "");
            } catch (FontFormatException e) {
                return failed("Cannot " + action + ": " + e.getMessage());
            } catch (RuntimeException e) { // An error in the library should not hide the other images.
                return failed("Cannot " + action + " because of an unexpected error: " + e);
            }
        }

        private static <T> Attempt<T> failed(String problem) {
            return new Attempt<>(Optional.empty(), problem);
        }
    }

    /** Keeps the value for the last key, including failures. */
    private static final class Last<K, V> {

        private K key;
        private V value;

        private V get(K key, Function<K, V> create) {
            if (!key.equals(this.key)) {
                this.key = null; // Release the old value first, and keep nothing if this fails.
                value = null;
                value = create.apply(key);
                this.key = key;
            }
            return value;
        }
    }

    private final Supplier<Optional<HintedRasterizer>> rasterizerSource;
    private Optional<HintedRasterizer> rasterizer; // null until it is needed

    private final Last<ViewerFont, HintReport.FontPart> reports = new Last<>();
    private final Last<ViewerFont, Attempt<HintedFace>> faces = new Last<>();
    private final Last<Size, Attempt<HintedSize>> sizes = new Last<>();
    private final Last<ScaledGlyph, Attempt<Original>> originals = new Last<>();
    private final Last<ScaledGlyph, Attempt<Hinted>> hintedGlyphs = new Last<>();
    private final Last<JavaGlyph, Image> unhintedImages = new Last<>();
    private final Last<JavaGlyph, Image> hintedImages = new Last<>();
    private final Last<NativeGlyph, List<Image>> nativeImages = new Last<>();

    /** @param rasterizer finds the other renderer, which is only called once and not before it is needed */
    HintInspector(Supplier<Optional<HintedRasterizer>> rasterizer) {
        rasterizerSource = rasterizer;
    }

    Inspection inspect(Subject subject) {
        HintReport report = HintReport.of(reports.get(subject.font, HintReport::readFont), subject.glyphId);
        return new Inspection(report, ComparisonView.Content.of(compare(subject)));
    }

    /** Renders all images. */
    HintComparison compare(Subject subject) {
        ScaledGlyph key = new ScaledGlyph(new Size(subject.font, subject.pixelsPerEm), subject.glyphId);
        Attempt<Original> original = originals.get(key, HintInspector::read);
        Attempt<Hinted> hinted = hintedGlyphs.get(key, this::hint);
        List<Image> images = new ArrayList<>(ComparisonView.IMAGE_COUNT);
        images.add(unhintedImages.get(new JavaGlyph(key, subject.samplesPerAxis, Pixels.SAMPLES),
                _ -> drawUnhinted(original, subject)));
        images.add(hintedImages.get(new JavaGlyph(key,
                subject.hintedPixels.isMonochrome() ? 1 : subject.samplesPerAxis, subject.hintedPixels),
                _ -> drawHinted(hinted, subject)));
        images.addAll(nativeImages.get(new NativeGlyph(key, subject.interpreterVersion), this::drawNative));
        return HintComparison.of(images, original.value.flatMap(Original::contours),
                hinted.value.flatMap(Hinted::contours), subject.pixelsPerEm,
                original.value.map(Original::note).orElse(""));
    }

    // This library

    private static Attempt<Original> read(ScaledGlyph key) {
        return Attempt.of("read the glyph", () -> {
            ViewerFont font = key.size.font;
            GlyphData glyph = font.glyph(key.glyphId);
            double scale = new ScaledFont(font.face(), key.size.pixelsPerEm).scale();
            String note = describeDifference(font.face(), glyph);
            if (glyph.outline().pointCount() > Contours.MAX_POINTS) {
                note += (note.isEmpty() ? "" : " ") + "The outlines have too many points to be drawn over the images.";
            }
            return new Original(glyph, scale, Contours.of(glyph.outline(), scale), note);
        });
    }

    private Attempt<Hinted> hint(ScaledGlyph key) {
        Attempt<HintedSize> size = sizes.get(key.size, this::prepare);
        if (size.value.isEmpty()) {
            return Attempt.failed(size.problem);
        }
        return Attempt.of("hint the glyph", () -> {
            HintedGlyph glyph = size.value.get().glyph(key.glyphId);
            return new Hinted(glyph, Contours.of(glyph, 1), size.value.get().state.skipsGlyphs());
        });
    }

    private Attempt<HintedSize> prepare(Size key) {
        Attempt<HintedFace> face = faces.get(key.font, font -> Attempt.of("hint this font", font::hintedFace));
        return face.value.isEmpty() ? Attempt.failed(face.problem)
                : Attempt.of("hint at this size", () -> face.value.get().atSize(key.pixelsPerEm));
    }

    private static Image drawUnhinted(Attempt<Original> attempt, Subject subject) {
        String title = "Java unhinted";
        if (attempt.value.isEmpty()) {
            return Image.failed(title, Optional.empty(), attempt.problem);
        }
        Original original = attempt.value.get();
        GlyphRender render = GlyphRender.createAtScale(original.glyph, original.scale, new RenderSettings(
                subject.pixelsPerEm, subject.samplesPerAxis, 1, 1, 0, 0));
        Optional<Double> advance = original.glyph.metrics().map(
                metrics -> metrics.advanceWidth() * original.scale);
        return render.problem().map(problem -> Image.failed(title, advance, problem)).orElseGet(() -> Image.drawn(
                title, render.placed().mask(), advance, describeSamples(subject) + ", outline of the font"));
    }

    private static Image drawHinted(Attempt<Hinted> attempt, Subject subject) {
        boolean isMonochrome = subject.hintedPixels.isMonochrome();
        String title = isMonochrome ? "Java hinted, monochrome" : "Java hinted";
        if (attempt.value.isEmpty()) {
            return Image.failed(title, Optional.empty(), attempt.problem);
        }
        HintedGlyph glyph = attempt.value.get().glyph;
        Optional<Double> advance = Optional.of(glyph.advanceWidth() / (double) F26Dot6.ONE);
        // Its coordinates are already pixels. Instructions can move points anywhere, so the limits are necessary.
        int samplesPerAxis = isMonochrome ? 1 : subject.samplesPerAxis;
        Optional<String> problem = glyph.bounds().filter(OutlineBounds::hasArea).flatMap(
                bounds -> GlyphRender.checkWorkload(bounds, 1,
                        GlyphRender.workload(glyph, bounds, 1, samplesPerAxis)));
        if (problem.isPresent()) {
            return Image.failed(title, advance, problem.get());
        }
        try {
            CoverageMask mask;
            String pixels;
            if (subject.hintedPixels == Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL) {
                MonochromeRasterizer.Result result = MonochromeRasterizer.renderWithStatistics(glyph);
                mask = result.mask();
                pixels = describeDropOutControl(glyph, result.addedPixels()) + "\nOne bit per pixel";
            } else if (isMonochrome) {
                mask = MonochromeRasterizer.rasterize(glyph);
                pixels = "One bit per pixel, no drop-out control";
            } else {
                mask = new ReferenceSupersamplingRasterizer(samplesPerAxis).rasterize(glyph, 1, 0, 0);
                pixels = describeSamples(subject);
            }
            return Image.drawn(title, mask, advance, pixels + ", interpreter 35, strict"
                    + (attempt.value.get().skipsPrograms
                    ? "\nprep disables the instructions of glyphs at this size." : ""));
        } catch (IllegalArgumentException e) {
            return Image.failed(title, advance, e.getMessage() + ".");
        }
    }

    /** @param added number of pixels that it has filled */
    private static String describeDropOutControl(HintedGlyph glyph, int added) {
        String modes = IntStream.range(0, glyph.contourCount()).mapToObj(glyph::dropOutControl).distinct()
                .map(control -> control.description).collect(Collectors.joining(" / ")); // Components can differ.
        return modes.isEmpty() ? "Drop-out control: no contours"
                : modes.equals(DropOutControl.DISABLED.description) ? "Drop-out control: off in the font"
                : String.format(Locale.US, "Drop-out control: %s, %+,d px", modes, added);
    }

    private static String describeSamples(Subject subject) {
        return subject.samplesPerAxis + " × " + subject.samplesPerAxis + " samples";
    }

    /**
     * Explains what else is different. Hinting starts by moving a TrueType glyph so that its left side bearing is
     * right, even if that does not match the outline, while the library otherwise keeps the coordinates of the font.
     */
    private static String describeDifference(FontFace face, GlyphData glyph) throws FontFormatException {
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
            return "This font has no TrueType instructions. FreeType uses its CFF hints instead.";
        }
        int metricsGlyphId = glyph.outline().metricsGlyphId();
        Optional<GlyphBounds> bounds = switch (face.glyph(metricsGlyphId)) {
            case Glyph.Empty _ -> Optional.empty();
            case SimpleGlyph simple -> Optional.of(simple.bounds());
            case CompositeGlyph composite -> Optional.of(composite.bounds());
        };
        Optional<GlyphMetrics> metrics = face.ownMetrics(metricsGlyphId);
        if (bounds.isEmpty() || metrics.isEmpty()) {
            return "";
        }
        int shift = metrics.get().leftSideBearing() - bounds.get().xMin();
        return shift == 0 ? "" : String.format(Locale.US, "The left side bearing does not match the outline. "
                + "All images except for the unhinted one are therefore moved by %,d units, "
                + "which hinting usually rounds to whole pixels.", shift);
    }

    // The other renderer

    private List<Image> drawNative(NativeGlyph key) {
        ViewerFont font = key.glyph.size.font;
        Request request = new Request(font.file().bytes(), font.faceIndex(), key.glyph.glyphId,
                key.glyph.size.pixelsPerEm, key.interpreterVersion);
        return List.of(drawNative("FreeType monochrome", request, Mode.MONOCHROME),
                drawNative("FreeType grayscale", request, Mode.GRAYSCALE));
    }

    private Image drawNative(String title, Request request, Mode mode) {
        try {
            if (rasterizer == null) {
                rasterizer = rasterizerSource.get();
            }
            if (rasterizer.isEmpty()) {
                return Image.failed(title, Optional.empty(), UNAVAILABLE);
            }
            Result result = rasterizer.get().render(request, mode);
            Image image = Image.drawn(title, result.mask(), Optional.of(result.advance()), result.renderer());
            return result.problem().map(problem -> image.withWarning("FreeType strict check failed: " + problem))
                    .orElse(image);
        } catch (IOException e) {
            return Image.failed(title, Optional.empty(), e.getMessage());
        } catch (LinkageError e) { // The native library is missing, or not suitable for this system.
            return Image.failed(title, Optional.empty(), "Cannot load the native library: " + e);
        }
    }
}
