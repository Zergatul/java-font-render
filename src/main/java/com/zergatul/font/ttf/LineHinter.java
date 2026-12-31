package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import com.zergatul.font.ttf.TextLine.Run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Moves the glyphs of a line to whole pixels and hints their outlines, see {@link TextLine#hinted}. An instance
 * processes a single line. Characters, glyphs and all adjustments stay as they were laid out in font units.
 */
final class LineHinter {

    /**
     * Limit on the work for all different glyphs of a line, which is 8 times that for a single one. Those that come
     * after it are not hinted. Common fonts need a few thousand steps for each glyph.
     */
    static final long MAX_STEPS = 8L * HintInterpreter.MAX_STEPS;

    /**
     * Instructions can move points anywhere. A glyph is not hinted if its bounds or its advance width change by more
     * than this number of ems, or by {@link #MIN_TOLERANCE} at small sizes, where every stroke takes up a pixel.
     */
    private static final int MAX_CHANGE = 2;
    private static final int MIN_TOLERANCE = 64; // pixels

    /** Limit on the length of the outline in pixels, which is far below what the rasterizers can handle. */
    private static final long MAX_LENGTH = MonochromeRasterizer.MAX_CROSSINGS / 2;

    private record GlyphId(FontInstance instance, int glyphId) {}

    /** Hinted outline, or the reason why there is none. */
    private record Outcome(Optional<HintedGlyph> glyph, Optional<String> problem) {

        private static Outcome failed(String problem) {
            return new Outcome(Optional.empty(), Optional.of(problem));
        }
    }

    private final TextLine line;
    private final HintCache cache;
    // The programs of this line run only once, even if the cache cannot keep anything.
    private final Map<FontInstance, HintCache.Attempt<HintedSize>> sizes = new HashMap<>();
    private final Map<GlyphId, Outcome> outcomes = new HashMap<>();
    private long steps; // including those of glyphs from the cache, so that they do not affect the result

    LineHinter(TextLine line, HintCache cache) {
        this.line = line;
        this.cache = cache;
    }

    TextLine hint() {
        List<Run> runs = new ArrayList<>(line.runs().size());
        List<LineGlyph> glyphs = new ArrayList<>(line.glyphs().size());
        double x = 0; // Letter spacing is not a part of it, and each glyph keeps its own.
        for (Run original : line.runs()) {
            List<LineGlyph> own = line.glyphs().subList(original.start(), original.end());
            HintCache.Attempt<HintedSize> size = sizes.computeIfAbsent(
                    original.font().instance(), _ -> prepare(original.font()));
            Run run = original.hinted(x, new RunHinting(
                    size.value().filter(hinted -> hinted.state.skipsGlyphs()).isPresent(),
                    size.value().isPresent() ? Optional.empty() : Optional.of(size.problem())));
            runs.add(run);
            if (size.value().isPresent()) {
                x += fit(run, own, size.value().get(), glyphs);
            } else {
                long width = 0; // in font units, as in the original line
                for (LineGlyph glyph : own) {
                    glyphs.add(glyph.with(run, Optional.empty()));
                    width += glyph.advance();
                }
                x += run.font().scale() * width;
            }
        }
        return new TextLine(line.font(), line.kerning(), List.copyOf(runs), List.copyOf(glyphs),
                x + LetterSpacing.total(glyphs), line.rendering());
    }

    private HintCache.Attempt<HintedSize> prepare(ScaledFont font) {
        String problem = null;
        double pixelsPerEm = font.pixelsPerEm();
        if (font.face().outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
            problem = "the font has " + font.face().outlineFormat() + " outlines, which have no TrueType instructions";
        } else if (!font.instance().coordinates().isDefault()) {
            problem = "only the default instance of a variable font can be hinted";
        } else if (pixelsPerEm != Math.rint(pixelsPerEm) || pixelsPerEm < 1
                || pixelsPerEm > HintFont.MAX_PIXELS_PER_EM) {
            problem = "the size has to be a whole number of pixels per em up to " + HintFont.MAX_PIXELS_PER_EM;
        }
        return problem == null ? cache.size(font.face(), (int) pixelsPerEm)
                : new HintCache.Attempt<>(Optional.empty(), problem, 0);
    }

    /**
     * Adds the glyphs of a run whose font is hinted.
     *
     * @return width of the run in pixels
     */
    private long fit(Run run, List<LineGlyph> own, HintedSize size, List<LineGlyph> target) {
        double scale = run.font().scale();
        long x = 0;
        for (LineGlyph glyph : own) {
            Outcome outcome = outcomes.computeIfAbsent(
                    new GlyphId(run.font().instance(), glyph.glyphId()), _ -> hint(glyph, size));
            long advanceWidth = outcome.glyph.isPresent()
                    ? outcome.glyph.get().advanceWidth() / F26Dot6.ONE : round(scale, glyph.advanceWidth());
            long kerning = round(scale, glyph.kerning());
            long positioning = round(scale, glyph.positioning().xAdvance());
            long originX;
            long originY;
            if (glyph.attachment().isPresent()) {
                // The distance to the other glyph matters more than that to the pen, so only this one is rounded.
                int index = glyph.attachment().get().base();
                LineGlyph base = line.glyphs().get(index);
                GridFit fit = target.get(index).fit().orElseThrow();
                originX = fit.originX() + round(scale, glyph.originX() - base.originX());
                originY = fit.originY() + round(scale, (long) glyph.yPlacement() - base.yPlacement());
            } else {
                originX = x + round(scale, glyph.xPlacement());
                originY = round(scale, glyph.yPlacement());
            }
            target.add(glyph.with(run, Optional.of(new GridFit(
                    x, advanceWidth, kerning, positioning, originX, originY, outcome.glyph, outcome.problem))));
            x += glyph.isZeroWidthMark() ? 0 : advanceWidth + kerning + positioning;
        }
        return x;
    }

    static long round(double scale, long units) {
        return Math.round(scale * units);
    }

    private Outcome hint(LineGlyph glyph, HintedSize size) {
        if (steps >= MAX_STEPS) {
            return Outcome.failed("the instructions of this line need more than " + MAX_STEPS + " steps");
        }
        HintCache.Attempt<HintedGlyph> attempt = cache.glyph(glyph.font().face(), size, glyph.glyphId());
        steps += attempt.steps();
        if (attempt.value().isEmpty()) {
            return Outcome.failed(attempt.problem());
        }
        HintedGlyph hinted = attempt.value().get();
        return check(glyph, hinted).map(problem -> Outcome.failed("glyph " + glyph.glyphId() + ": " + problem))
                .orElseGet(() -> new Outcome(Optional.of(hinted), Optional.empty()));
    }

    /** Finds outlines that would make the whole line unreadable, although their program has not failed. */
    private static Optional<String> check(LineGlyph glyph, HintedGlyph hinted) {
        double scale = glyph.font().scale();
        double tolerance = Math.max(MAX_CHANGE * glyph.font().pixelsPerEm(), MIN_TOLERANCE);
        double advanceWidth = hinted.advanceWidth() / (double) F26Dot6.ONE;
        if (Math.abs(advanceWidth - scale * glyph.advanceWidth()) > tolerance) {
            return Optional.of("the instructions change the advance width too much");
        }
        Optional<OutlineBounds> bounds = hinted.bounds();
        if (bounds.isEmpty()) {
            return Optional.empty();
        }
        OutlineBounds original = glyph.outline().bounds().orElse(new OutlineBounds(0, 0, 0, 0));
        if (bounds.get().xMin() < scale * original.xMin() - tolerance
                || bounds.get().yMin() < scale * original.yMin() - tolerance
                || bounds.get().xMax() > scale * original.xMax() + tolerance
                || bounds.get().yMax() > scale * original.yMax() + tolerance) {
            return Optional.of("the instructions move points too far away");
        }
        return length(hinted) > MAX_LENGTH
                ? Optional.of("the instructions make the outline too long") : Optional.empty();
    }

    /** Adds up the horizontal and vertical distances along the points in pixels, which curves never exceed. */
    private static long length(HintedGlyph glyph) {
        long length = 0;
        for (int contour = 0, point = 0; contour < glyph.contourCount(); contour++) {
            int previous = glyph.contourEnd(contour);
            for (; point <= glyph.contourEnd(contour); point++) {
                length += Math.abs((long) glyph.x(point) - glyph.x(previous))
                        + Math.abs((long) glyph.y(point) - glyph.y(previous));
                previous = point;
            }
        }
        return length / F26Dot6.ONE;
    }
}
