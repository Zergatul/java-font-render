package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TrueTypeHints.ControlValues;
import com.zergatul.font.ttf.TrueTypeHints.GlyphProgram;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Texts about the hinting data of a font and one of its glyphs. Every part that is missing or malformed says so, and
 * none of them has more than about {@value #MAX_LINES} lines.
 */
record HintReport(String overview, String glyph, String prep, String fpgm, String cvt) {

    static final int MAX_LINES = 5000;
    private static final int VALUES_PER_LINE = 10;
    private static final int MAX_LISTED_COMPONENTS = 12;

    /** Everything that does not depend on the glyph, so that it is only read once for a font. */
    static final class FontPart {

        private final ViewerFont font;
        private final Optional<TrueTypeHints> hints;
        private final String overview;
        private final String prep;
        private final String fpgm;
        private final String cvt;

        private FontPart(ViewerFont font, Optional<TrueTypeHints> hints, String overview, String prep, String fpgm,
                         String cvt) {
            this.font = font;
            this.hints = hints;
            this.overview = overview;
            this.prep = prep;
            this.fpgm = fpgm;
            this.cvt = cvt;
        }

        ViewerFont font() {
            return font;
        }
    }

    /** Text of a program, preceded by a summary for the overview. */
    private record Listing(String summary, String text) {

        static Listing ofProblem(String problem) {
            return new Listing(problem, problem);
        }

        static Listing of(HintProgram program) {
            String summary = program.bytes().length == 0 ? "exists, but has no instructions"
                    : String.format(Locale.US, "%,d bytes at offset %,d of the file",
                            program.bytes().length, program.fileOffset());
            return new Listing(summary, program.bytes().length == 0 ? summary
                    : Disassembler.disassemble(program.bytes(), MAX_LINES));
        }

        /** Describes a table that the font does not need to have. */
        static <T> Listing read(Source<Optional<T>> source, Function<T, Listing> listing) {
            try {
                return source.read().map(listing).orElseGet(() -> ofProblem("missing, which is allowed"));
            } catch (FontFormatException e) {
                return ofProblem("malformed: " + e.getMessage());
            }
        }
    }

    private interface Source<T> {
        T read() throws FontFormatException;
    }

    static FontPart readFont(ViewerFont font) {
        String name = "Font   " + font.name() + "\nFile   " + font.path().getFileName()
                + (font.file().faceLabels().isEmpty() ? "" : ", face " + (font.faceIndex() + 1)) + "\n";
        TrueTypeHints hints;
        try {
            hints = font.hints();
        } catch (FontFormatException e) {
            String text = e.getMessage() + ".";
            return new FontPart(font, Optional.empty(), name + "\n" + text, text, text, text);
        }
        String limits;
        try {
            limits = describe(hints.limits());
        } catch (FontFormatException e) {
            limits = "malformed: " + e.getMessage();
        }
        Listing fpgm = Listing.read(hints::fontProgram, Listing::of);
        Listing prep = Listing.read(hints::controlValueProgram, Listing::of);
        Listing cvt = Listing.read(hints::controlValues, HintReport::describe);
        String overview = name + "fpgm   " + fpgm.summary + "\nprep   " + prep.summary + "\ncvt    " + cvt.summary
                + "\nmaxp   " + limits + "\n";
        return new FontPart(font, Optional.of(hints), overview, prep.text, fpgm.text, cvt.text);
    }

    /** Adds a glyph to the parts of its font. */
    static HintReport of(FontPart font, int glyphId) {
        String prefix = "Glyph  " + glyphId + ": ";
        if (font.hints.isEmpty()) {
            return new HintReport(font.overview, font.fpgm, font.prep, font.fpgm, font.cvt);
        }
        Listing listing;
        try {
            GlyphProgram glyph = font.hints.get().glyph(glyphId);
            listing = switch (glyph.kind()) {
                case EMPTY -> Listing.ofProblem("empty, without a description or instructions");
                case SIMPLE -> describe("simple, ", glyph);
                case COMPOSITE -> describe("composite" + components(font.font, glyphId) + ", ", glyph);
            };
        } catch (FontFormatException e) {
            listing = Listing.ofProblem("malformed: " + e.getMessage());
        }
        return new HintReport(
                font.overview + prefix + listing.summary + "\n", listing.text, font.prep, font.fpgm, font.cvt);
    }

    private static Listing describe(String kind, GlyphProgram glyph) {
        Listing listing = glyph.program().map(Listing::of)
                .orElseGet(() -> Listing.ofProblem("does not declare any instructions"));
        String note = glyph.kind() == TrueTypeHints.GlyphKind.COMPOSITE
                ? "\n       The instructions of its components are not included." : "";
        return new Listing(kind + listing.summary + note, listing.text);
    }

    /** Lists the components, unless they are malformed. */
    private static String components(ViewerFont font, int glyphId) {
        try {
            if (font.face().glyph(glyphId) instanceof CompositeGlyph composite) {
                List<CompositeGlyph.Component> components = composite.components();
                return components.stream().limit(MAX_LISTED_COMPONENTS)
                        .map(component -> Integer.toString(component.glyphId()))
                        .collect(Collectors.joining(", ", " of glyphs ",
                                components.size() > MAX_LISTED_COMPONENTS ? ", …" : ""));
            }
        } catch (FontFormatException _) {
            // The instructions can still be read.
        }
        return "";
    }

    private static String describe(HintLimits limits) {
        return String.format(Locale.US, "zones %,d, twilight points %,d, storage %,d, functions %,d,\n"
                        + "       instruction definitions %,d, stack %,d, bytes of instructions per glyph %,d",
                limits.maxZones(), limits.maxTwilightPoints(), limits.maxStorage(), limits.maxFunctionDefs(),
                limits.maxInstructionDefs(), limits.maxStackElements(), limits.maxSizeOfInstructions());
    }

    private static Listing describe(ControlValues table) {
        short[] values = table.values();
        String summary = String.format(Locale.US, "%,d values", values.length)
                + (table.hasTrailingByte() ? " and an extra byte" : "");
        StringBuilder text = new StringBuilder("Values in font units, with the index of the first one in each line\n");
        int shown = Math.min(values.length, MAX_LINES * VALUES_PER_LINE);
        for (int i = 0; i < shown; i++) {
            if (i % VALUES_PER_LINE == 0) {
                text.append(String.format(Locale.ROOT, "\n%6d ", i));
            }
            text.append(String.format(Locale.ROOT, " %6d", values[i]));
        }
        if (shown < values.length) {
            text.append("\n… stopped at value ").append(shown).append(" of ").append(values.length);
        }
        return new Listing(summary, text.append('\n').toString());
    }
}
