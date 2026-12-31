package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Describes how much of a line is hinted, and why the rest is not.
 */
final class HintingText {

    /** Number of different glyphs whose problems are listed. */
    private static final int MAX_LISTED = 3;

    private HintingText() {}

    /** Describes the line for the side panel, including all problems. */
    static String summary(TextRender render) {
        if (render.settings().hinting() == TextHinting.OFF) {
            return "Off. Glyphs have the outlines and advance widths of the font.";
        }
        if (render.glyphs().isEmpty()) {
            return "There are no glyphs.";
        }
        List<String> lines = new ArrayList<>();
        long hinted = render.shapes().stream().filter(GlyphShape::isHinted).count();
        if (hinted > 0) {
            lines.add(String.format(Locale.US, "%,d of %,d %s hinted, at whole pixels.", hinted,
                    render.glyphs().size(), render.glyphs().size() == 1 ? "glyph" : "glyphs"));
        }
        for (boolean isFallback : new boolean[] { false, true }) {
            if (render.line().line().runs().stream().anyMatch(run -> isFallback == isFallback(render, run)
                    && run.hinting().filter(RunHinting::skipsGlyphs).isPresent())) {
                lines.add(name(isFallback) + " turns off the instructions of glyphs at this size.");
            }
        }
        if (render.settings().coloring().usesLayers()
                && render.glyphs().stream().anyMatch(glyph -> glyph.glyph().colorGlyph().isColored())) {
            lines.add("Color layers are never hinted.");
        }
        lines.addAll(problems(render));
        return String.join("\n", lines);
    }

    /** Describes in one line what could not be hinted although it was requested, or returns empty. */
    static Optional<String> warning(TextRender render) {
        List<String> problems = problems(render);
        return problems.isEmpty() ? Optional.empty() : Optional.of(String.join("  ·  ", problems));
    }

    private static List<String> problems(TextRender render) {
        List<String> problems = new ArrayList<>();
        for (boolean isFallback : new boolean[] { false, true }) {
            render.line().line().runs().stream().filter(run -> isFallback == isFallback(render, run))
                    .flatMap(run -> run.hinting().flatMap(RunHinting::problem).stream()).findFirst()
                    .ifPresent(problem -> problems.add(name(isFallback) + " is not hinted: " + problem + "."));
        }
        int count = 0;
        Map<String, String> glyphs = new LinkedHashMap<>(); // The first character for each reason.
        for (PlacedGlyph glyph : render.glyphs()) {
            Optional<String> problem = problem(glyph);
            if (problem.isPresent()) {
                count++;
                glyphs.putIfAbsent(problem.get(), GlyphInput.describe(glyph.glyph().characters()));
            }
        }
        if (count > 0) {
            List<String> listed = new ArrayList<>();
            glyphs.entrySet().stream().limit(MAX_LISTED)
                    .forEach(entry -> listed.add(entry.getValue() + " (" + entry.getKey() + ")"));
            problems.add(String.format(Locale.US, "%,d %s without hinting: %s%s.", count,
                    count == 1 ? "glyph" : "glyphs", String.join(", ", listed), glyphs.size() > MAX_LISTED
                            ? String.format(Locale.US, " and %,d more", glyphs.size() - MAX_LISTED) : ""));
        }
        return problems;
    }

    /** Returns the reason why a single glyph is not hinted, although its font is. */
    static Optional<String> problem(PlacedGlyph glyph) {
        return glyph.glyph().fit().flatMap(GridFit::problem);
    }

    private static boolean isFallback(TextRender render, TextLine.Run run) {
        return run.font().face() != render.line().line().font().face();
    }

    private static String name(boolean isFallback) {
        return isFallback ? "The fallback font" : "This font";
    }
}
