package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.Scrollable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.text.DefaultCaret;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Side panel with the glyph selection, the rendering parameters and the overlays. The parameters keep their values
 * when the mode changes.
 */
final class ControlPanel extends JPanel implements Scrollable {

    private static final String ADVANCE_TOOLTIP =
            "Advance width from the font, without any adjustments. Not used for marks if they are attached.";

    /** Receives user input. Texts are passed as they were typed. */
    interface Listener {

        void characterEntered(String text);

        void glyphIdEntered(String text);

        void characterStepped(int direction);

        /** Called for the previous or next glyph ID, or for a neighbor in the line, depending on the mode. */
        void glyphStepped(int direction);

        /** Called when the user wants to inspect the instructions of the single glyph. */
        void hintingRequested();

        /** Called when the selected glyph of the line should be shown on its own. */
        void lineGlyphOpened();

        /** Called for the previous or next adjusted kerning pair of the line. */
        void kerningPairStepped(int direction);

        /** Called when the selected kerning pair should fill the canvas. */
        void kerningPairZoomed();

        /** Called when the user wants to choose the fallback font from the installed ones. */
        void installedFallbackRequested();

        /** Called when the user wants to open a file as the fallback font. */
        void fallbackFileRequested();

        void fallbackCleared();

        /** Called when the user wants to choose the foreground color. */
        void foregroundRequested();

        /** Called when the user wants to choose one of the colors for segments of the line. */
        void segmentColorRequested(int index);

        void settingsChanged();

        void overlaysChanged();
    }

    private static final int LABEL_WIDTH = 66;
    private static final Integer[] STEPS = {
            RenderSettings.UNRESTRICTED, 1, 2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32, 48, 64 };

    private static final int DEFAULT_PIXELS_PER_EM = 32;
    private static final int DEFAULT_SAMPLES = 8;
    private static final int DEFAULT_STEPS_X = 4;
    private static final int DEFAULT_STEPS_Y = 1;
    private static final Kerning DEFAULT_KERNING = Kerning.NONE;

    /** Largest letter spacing in either direction in pixels. The slider only covers common distances. */
    private static final double MAX_LETTER_SPACING = 100;
    private static final double MAX_SLIDER_SPACING = 5;
    private static final Color DEFAULT_INK = Theme.INK;

    private final Listener listener;
    private boolean resetting;

    private final JTextField character = new JTextField();
    private final JButton previousCharacter = new JButton("‹");
    private final JButton nextCharacter = new JButton("›");
    private final JTextField glyphId = new JTextField();
    private final JButton previousGlyph = new JButton("‹");
    private final JButton nextGlyph = new JButton("›");
    private final JTextArea selectionNote = note();
    private final JButton hinting = Theme.describe(new JButton("Hinting…"), "Hinting",
            "Show the TrueType instructions and compare hinted pixels (Ctrl+H)");
    private String shownCharacter = "";
    private String shownGlyphId = "";
    private final AxisSelection axisSelection = new AxisSelection();
    private final VariationPanel variations = new VariationPanel(axisSelection, "", this::axesChanged);
    private final VariationPanel fallbackVariations = new VariationPanel(
            axisSelection, "Fallback", this::axesChanged); // only for a line

    private final SliderSpinner pixelsPerEm;
    private final SliderSpinner samples;
    private final JCheckBox standardLigatures = checkBox("Standard");
    private final JCheckBox discretionaryLigatures = checkBox("Discretionary");
    private final JComboBox<FigureSpacing> figureSpacing = new JComboBox<>(FigureSpacing.values());
    private final JComboBox<FigureStyle> figureStyle = new JComboBox<>(FigureStyle.values());
    private final JCheckBox lowercaseSmallCaps = checkBox("Lowercase");
    private final JCheckBox uppercaseSmallCaps = checkBox("Uppercase");
    private final JTextArea substitutionNote = note();
    private final SliderSpinner letterSpacing;
    private final JTextArea spacingNote = note(1);
    private final JCheckBox attachMarks = checkBox("Attach to base glyphs");
    private final JCheckBox stackMarks = checkBox("Stack on other marks");
    private final JTextArea markNote = note(1);
    private final Map<TextHinting, JToggleButton> hintings = new EnumMap<>(TextHinting.class); // of a line
    private final JTextArea hintingNote = note();
    private final Map<Kerning, JToggleButton> kerning = new EnumMap<>(Kerning.class);
    private final JTextArea kerningNote = note();
    private final KerningPairPanel kerningPair;
    private final JToggleButton color = new JToggleButton("Color");
    private final JToggleButton monochrome = new JToggleButton("Monochrome");
    private final JButton foregroundButton = new JButton();
    private Color ink = DEFAULT_INK; // the foreground of glyphs, not of the panel
    private final SegmentColorPanel segmentColors;
    private JComponent foregroundRow;
    private JComponent segmentColorRow;
    private boolean split;
    private ViewMode mode;
    private final PaletteSpinner palette = new PaletteSpinner("Palette", "Palette of the font for its color layers");
    private final PaletteSpinner fallbackPalette = new PaletteSpinner(
            "Fallback palette", "Palette of the fallback font for its color layers");
    private final JTextArea colorNote = note();
    private final Box layerList = Box.createVerticalBox();
    private ColorText shownColors = ColorText.EMPTY;
    private final JComboBox<Integer> stepsX = new JComboBox<>(STEPS);
    private final JComboBox<Integer> stepsY = new JComboBox<>(STEPS);
    private final SliderSpinner offsetX;
    private final SliderSpinner offsetY;
    private final JLabel requestedX = value();
    private final JLabel requestedY = value();
    private final JLabel resolvedX = value();
    private final JLabel resolvedY = value();

    private final JButton previousInLine = new JButton("‹");
    private final JButton nextInLine = new JButton("›");
    private final JTextArea lineNote = note();
    private final JLabel lineGlyphId = value();
    private final JLabel lineFont = value();
    private final JLabel lineAdvance = value();
    private final JLabel lineKerning = value();
    private final JLabel idealX = value();
    private final JLabel idealY = value();
    private final JLabel snappedX = value();
    private final JLabel snappedY = value();
    private final JLabel shiftX = value();
    private final JLabel shiftY = value();
    private final JButton openLineGlyph = new JButton("Open in single glyph view");

    private final JTextArea fallbackNote = note(1);
    private final JButton clearFallback = new JButton("Clear");
    private final Map<FallbackStrategy, JToggleButton> fallbackStrategies = new EnumMap<>(FallbackStrategy.class);
    private final JTextArea strategyNote = note(5); // so that the controls below stay in place when it changes

    private final Map<LineBackground, JToggleButton> backgrounds = new EnumMap<>(LineBackground.class);
    private final Map<Overlay, JCheckBox> overlays = new EnumMap<>(Overlay.class);
    private final List<JComponent> positionRows = new ArrayList<>();
    private final Component filler = Box.createGlue(); // takes the remaining height
    private final Map<ViewMode, List<JComponent>> modeRows = new EnumMap<>(ViewMode.class); // hidden in other modes

    ControlPanel(Listener listener) {
        super(new GridBagLayout());
        this.listener = listener;
        kerningPair = new KerningPairPanel(listener);
        segmentColors = new SegmentColorPanel(listener::segmentColorRequested, this::settingsChanged);
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createEmptyBorder(14, 16, 16, 16));

        pixelsPerEm = SliderSpinner.ofIntegers(
                "Size", "Pixels per em. The slider goes up to 256.",
                1, RenderSettings.MAX_PIXELS_PER_EM, 256, this::settingsChanged);
        samples = SliderSpinner.ofIntegers(
                "Samples", "Sample rows and columns in each pixel", 1,
                ReferenceSupersamplingRasterizer.MAX_SAMPLES_PER_AXIS,
                ReferenceSupersamplingRasterizer.MAX_SAMPLES_PER_AXIS, this::settingsChanged);
        offsetX = SliderSpinner.ofFractions(
                "Offset X", "Requested horizontal origin in pixels, positive to the right",
                1, 0.05, this::settingsChanged);
        offsetY = SliderSpinner.ofFractions(
                "Offset Y", "Requested baseline in pixels, positive down", 1, 0.05, this::settingsChanged);

        letterSpacing = SliderSpinner.ofFractions(
                "Letter spacing", "Distance in pixels to add between characters, negative to move them closer together."
                        + " The slider goes up to 5 in both directions.",
                MAX_LETTER_SPACING, MAX_SLIDER_SPACING, 0.05, this::letterSpacingChanged);

        for (ViewMode mode : ViewMode.values()) {
            modeRows.put(mode, new ArrayList<>());
        }
        addSelection();
        addLineSelection();
        addPanel(variations);
        addFallback();
        addRendering();
        addColors();
        addPositioning();
        addBackgrounds();
        addOverlays();
        showLineGlyph(null, OptionalInt.empty());
        showFallback(Optional.empty());
        showPalettes(0, 0);
        setMode(ViewMode.GLYPH);
        reset();
    }

    /** Shows the controls of a mode. For a line, the background and the overlays come before the position. */
    void setMode(ViewMode mode) {
        this.mode = mode;
        updateColorRows();
        modeRows.forEach((rowMode, rows) -> rows.forEach(row -> row.setVisible(rowMode == mode)));
        GridBagLayout layout = (GridBagLayout) getLayout();
        for (int i = 0; i < getComponentCount(); i++) {
            Component row = getComponent(i);
            GridBagConstraints constraints = layout.getConstraints(row);
            constraints.gridy = mode == ViewMode.TEXT && positionRows.contains(row) ? getComponentCount() + i : i;
            if (row == filler) {
                constraints.gridy = 2 * getComponentCount();
            }
            layout.setConstraints(row, constraints);
        }
        revalidate();
    }

    // Values

    RenderSettings settings() {
        return new RenderSettings(
                pixelsPerEm.intValue(), samples.intValue(),
                (Integer) stepsX.getSelectedItem(), (Integer) stepsY.getSelectedItem(),
                offsetX.value(), offsetY.value(),
                kerning(), substitutions(), marks(),
                new Coloring(color.isSelected(), ink.getRGB(), palette.value(), fallbackPalette.value(),
                        segmentColorRow.isVisible()
                                ? segmentColors.colors().stream().map(Color::getRGB).toList() : List.of()),
                fallbackStrategies.get(FallbackStrategy.COMBINING_SEQUENCE).isSelected()
                        ? FallbackStrategy.COMBINING_SEQUENCE : FallbackStrategy.CHARACTER,
                textHinting(), letterSpacing.value());
    }

    private TextHinting textHinting() {
        for (var entry : hintings.entrySet()) {
            if (entry.getValue().isSelected()) {
                return entry.getKey();
            }
        }
        return TextHinting.OFF;
    }

    /** Selects the next way to hint a line, and starts again after the last one. */
    void switchTextHinting() {
        TextHinting[] values = TextHinting.values();
        hintings.get(values[(textHinting().ordinal() + 1) % values.length]).doClick(0);
    }

    /**
     * Returns the selected value for each axis of an open font. This is the same for single glyphs and lines, and does
     * not depend on which controls are shown.
     */
    List<Double> axisValues(ViewerFont font) {
        return axisSelection.values(font.axes());
    }

    private void axesChanged() {
        // Both panels have the same font while a glyph of the fallback is shown on its own.
        variations.refresh();
        fallbackVariations.refresh();
        settingsChanged();
    }

    /** Shows that optional ligatures have no effect, but keeps them selected for when the spacing is 0 again. */
    private void letterSpacingChanged() {
        boolean isSuppressed = letterSpacing.value() != 0;
        for (JCheckBox checkBox : List.of(standardLigatures, discretionaryLigatures)) {
            checkBox.setForeground(isSuppressed ? Theme.MUTED : Theme.TEXT);
        }
        settingsChanged();
    }

    private MarkPositioning marks() {
        if (!attachMarks.isSelected()) {
            return MarkPositioning.NONE;
        }
        return stackMarks.isSelected() ? MarkPositioning.GPOS_STACKED : MarkPositioning.GPOS;
    }

    Color inkColor() {
        return ink;
    }

    /** Changes the color of everything that has none from the font. */
    void setInkColor(Color ink) {
        this.ink = ink;
        foregroundButton.setText(ColorText.format(ink.getRGB()));
        foregroundButton.setIcon(new Swatch(ink));
        settingsChanged();
    }

    /** Shows and uses the colors of segments, or only the foreground color. This is not reported as user input. */
    void showSegmentColors(boolean isSplit) {
        split = isSplit;
        updateColorRows();
        revalidate();
    }

    private void updateColorRows() {
        boolean showSegments = mode == ViewMode.TEXT && split;
        segmentColorRow.setVisible(showSegments);
        foregroundRow.setVisible(!showSegments);
    }

    Color segmentColor(int index) {
        return segmentColors.colors().get(index);
    }

    void setSegmentColor(int index, Color color) {
        segmentColors.setColor(index, color);
    }

    /**
     * Shows a choice for each font that has several palettes. The selected ones stay the same if they still exist.
     *
     * @param count         number of palettes of the opened font, or 0 if it does not matter
     * @param fallbackCount number of palettes of the fallback font, or 0 if it does not matter
     */
    void showPalettes(int count, int fallbackCount) {
        silently(() -> {
            palette.setCount(count);
            fallbackPalette.setCount(fallbackCount);
        });
        revalidate();
    }

    /** Selects the default palette for another font. An index has a different meaning there. */
    void resetPalette() {
        silently(palette::reset);
    }

    /** Selects the default palette for another fallback font. */
    void resetFallbackPalette() {
        silently(fallbackPalette::reset);
    }

    /** Explains the colors of what is shown, see {@link ColorText}. */
    void showColorNote(ColorText text) {
        if (text.equals(shownColors)) {
            return;
        }
        shownColors = text;
        colorNote.setText(text.summary());
        layerList.removeAll();
        for (ColorText.Layer layer : text.layers()) {
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setAlignmentX(LEFT_ALIGNMENT);
            row.setOpaque(false);
            row.add(new JLabel(new Swatch(new Color(layer.color(), true))), BorderLayout.LINE_START);
            JTextArea label = note(1);
            label.setForeground(Theme.TEXT);
            label.setText(layer.label());
            row.add(label);
            layerList.add(row);
        }
        if (text.remaining() > 0) {
            layerList.add(Theme.label("… and " + text.remaining() + " more", Theme.MUTED));
        }
        layerList.setVisible(!text.layers().isEmpty());
        revalidate();
        repaint();
    }

    /** Changes controls without reporting it as user input. */
    private void silently(Runnable change) {
        boolean before = resetting;
        resetting = true;
        change.run();
        resetting = before;
    }

    private Substitutions substitutions() {
        return new Substitutions(standardLigatures.isSelected(), discretionaryLigatures.isSelected(),
                (FigureSpacing) figureSpacing.getSelectedItem(), (FigureStyle) figureStyle.getSelectedItem(),
                lowercaseSmallCaps.isSelected(), uppercaseSmallCaps.isSelected());
    }

    private Kerning kerning() {
        for (var entry : kerning.entrySet()) {
            if (entry.getValue().isSelected()) {
                return entry.getKey();
            }
        }
        return DEFAULT_KERNING;
    }

    Set<Overlay> visibleOverlays() {
        Set<Overlay> visible = EnumSet.noneOf(Overlay.class);
        overlays.forEach((overlay, checkBox) -> {
            if (checkBox.isSelected()) {
                visible.add(overlay);
            }
        });
        return visible;
    }

    LineBackground background() {
        for (var entry : backgrounds.entrySet()) {
            if (entry.getValue().isSelected()) {
                return entry.getKey();
            }
        }
        return LineBackground.OFF;
    }

    /** Restores the initial parameters and overlays. The selected glyph and the text stay the same. */
    void reset() {
        resetting = true;
        pixelsPerEm.setValue(DEFAULT_PIXELS_PER_EM);
        samples.setValue(DEFAULT_SAMPLES);
        standardLigatures.setSelected(false);
        discretionaryLigatures.setSelected(false);
        figureSpacing.setSelectedItem(FigureSpacing.DEFAULT);
        figureStyle.setSelectedItem(FigureStyle.DEFAULT);
        lowercaseSmallCaps.setSelected(false);
        uppercaseSmallCaps.setSelected(false);
        attachMarks.setSelected(false);
        stackMarks.setSelected(false);
        stackMarks.setEnabled(false);
        letterSpacing.setValue(0.0);
        hintings.get(TextHinting.OFF).setSelected(true);
        kerning.get(DEFAULT_KERNING).setSelected(true);
        fallbackStrategies.get(FallbackStrategy.CHARACTER).setSelected(true);
        stepsX.setSelectedItem(DEFAULT_STEPS_X);
        stepsY.setSelectedItem(DEFAULT_STEPS_Y);
        offsetX.setValue(0.0);
        offsetY.setValue(0.0);
        overlays.forEach((overlay, checkBox) -> checkBox.setSelected(overlay.initiallyVisible));
        backgrounds.get(LineBackground.OFF).setSelected(true);
        color.setSelected(true);
        setInkColor(DEFAULT_INK);
        segmentColors.reset();
        palette.reset();
        fallbackPalette.reset();
        axisSelection.reset();
        variations.refresh();
        fallbackVariations.refresh();
        resetting = false;
        listener.settingsChanged();
        listener.overlaysChanged();
    }

    /** Shows the selected glyph, or disables the selection if there is no font. */
    void showSelection(ViewerFont font, GlyphSelection selection) {
        boolean hasCharacters = font != null && font.hasCharacters();
        for (JComponent component : new JComponent[] { character, previousCharacter, nextCharacter }) {
            component.setEnabled(hasCharacters);
        }
        for (JComponent component : new JComponent[] { glyphId, previousGlyph, nextGlyph, hinting }) {
            component.setEnabled(font != null);
        }
        if (font == null) {
            return;
        }
        variations.show(font.axes());
        previousGlyph.setEnabled(selection.glyphId() > 0);
        nextGlyph.setEnabled(selection.glyphId() < font.numGlyphs() - 1);
        shownGlyphId = Integer.toString(selection.glyphId());
        glyphId.setText(shownGlyphId);
        glyphId.setToolTipText("Glyph ID from 0 to " + (font.numGlyphs() - 1) + ", applied by Enter");

        if (selection.codePoint().isEmpty()) {
            shownCharacter = "";
            showNote((hasCharacters ? "No character maps directly to this glyph."
                    : "No supported Unicode mapping. Select glyphs by ID.") + presentationNote(selection), Theme.MUTED);
        } else {
            int codePoint = selection.codePoint().getAsInt();
            Optional<Variation> variation = selection.variation();
            String code = GlyphInput.format(codePoint, variation);
            shownCharacter = GlyphInput.isPrintable(codePoint) ? GlyphInput.toString(codePoint, variation) : code;
            if (selection.isMissing()) {
                showNote(code + " is not in this font.", Theme.WARNING);
            } else {
                String name = Character.getName(codePoint);
                showNote((name == null ? code : code + "  " + name)
                        + variation.map(value -> "\n" + GlyphInput.explain(value)).orElse(presentationNote(selection)),
                        Theme.MUTED);
            }
        }
        character.setText(shownCharacter);
        (character.isFocusOwner() ? character : glyphId).selectAll();
    }

    /** Explains why a glyph from a line has no colors if there is no variation selector to explain it. */
    private static String presentationNote(GlyphSelection selection) {
        return selection.isText() ? "\nText presentation does not use color layers." : "";
    }

    /** Shows a glyph of the line. The line can be null, and the index empty if no glyph is selected. */
    void showLineGlyph(TextRender render, OptionalInt index) {
        int count = render == null ? 0 : render.glyphs().size();
        previousInLine.setEnabled(count > 0 && index.orElse(count) > 0);
        nextInLine.setEnabled(index.orElse(-1) < count - 1);
        openLineGlyph.setEnabled(index.isPresent());
        substitutionNote.setText(render == null ? "" : SubstitutionText.summary(render));
        spacingNote.setText(render == null ? "" : describeSpacing(render));
        markNote.setText(render == null ? "" : MarkText.summary(render));
        strategyNote.setText(render == null ? "" : FallbackText.strategy(render, index));
        kerningNote.setText(render == null ? "" : describeKerning(render));
        hintingNote.setText(render == null ? "" : HintingText.summary(render));
        hintingNote.setForeground(render != null && HintingText.warning(render).isPresent()
                ? Theme.WARNING : Theme.MUTED);
        // A mark can gain or lose its attachment when comparing fallback strategies. Reserve room for its
        // anchor details so the buttons below do not move under the pointer when this happens.
        boolean comparingMark = index.isPresent() && render.fallback().isPresent()
                && render.settings().marks() != MarkPositioning.NONE
                && CharacterResolver.isMark(render.glyphs().get(index.getAsInt()).glyph().codePoint());
        lineNote.setRows(comparingMark ? 5 : 2);
        if (index.isEmpty()) {
            lineNote.setText(count == 0 ? "There are no glyphs." : "Click a glyph in the line to inspect it.");
            lineNote.setForeground(Theme.MUTED);
            for (JLabel label : List.of(
                    lineGlyphId, lineFont, lineAdvance, lineKerning,
                    idealX, idealY, snappedX, snappedY, shiftX, shiftY)) {
                label.setText("–");
            }
            lineFont.setToolTipText(null);
            lineAdvance.setToolTipText(ADVANCE_TOOLTIP);
            return;
        }
        PlacedGlyph placed = render.glyphs().get(index.getAsInt());
        int codePoint = placed.glyph().codePoint();
        String name = Character.getName(codePoint);
        boolean missing = TextRender.isMissing(placed);
        String missingNote = render.fallback().isPresent() ? " is in neither font." : " is not in this font.";
        Optional<Variation> variation = placed.glyph().variation();
        String character = GlyphInput.describe(codePoint, variation) + (missing ? missingNote
                : (name == null ? "" : "  " + name)
                        + variation.map(value -> "\n" + GlyphInput.explain(value)).orElse(""));
        if (placed.glyph().isLigature()) {
            character = SubstitutionText.ligature(placed.glyph());
        } else if (placed.glyph().isExpanded()) {
            character += "\nExpanded from glyph " + placed.glyph().characters().getFirst().glyphId() + ".";
        } else if (placed.glyph().isSubstituted()) {
            character += "\nSubstituted for glyph " + placed.glyph().characters().getFirst().glyphId() + ".";
        }
        int segments = render.text().segments().size();
        if (segments > 1) {
            character += String.format(Locale.US, "\nSegment %,d of %,d.",
                    placed.glyph().segmentIndex() + 1, segments);
        }
        lineNote.setText(character + render.part(index.getAsInt())
                .map(part -> "\nGlyph " + part + " for " + GlyphInput.describe(codePoint, variation) + ".").orElse("")
                + (TextRender.isPositioned(placed)
                        ? "\nPositioned by features:  " + KerningText.values(placed.glyph().positioning()) : "")
                + (placed.letterSpacing() != 0
                        ? "\nLetter spacing after it:  " + formatShift(placed.letterSpacing()) + " px" : "")
                + MarkText.details(render, index.getAsInt()).map(details -> "\n" + details).orElse("")
                + HintingText.problem(placed).map(problem -> "\nNot hinted:  " + problem + ".").orElse(""));
        lineNote.setForeground(missing ? Theme.WARNING : Theme.TEXT);
        lineGlyphId.setText(String.format(Locale.US, "%d  (%,d of %,d)",
                placed.glyph().glyphId(), index.getAsInt() + 1, count));
        lineFont.setText(FallbackText.source(render, placed));
        lineFont.setToolTipText("Font: " + lineFont.getText());
        // The controls below must stay in place while an axis moves, so this has no line of its own.
        Optional<String> advanceProblem = placed.glyph().font().instance().metrics(placed.glyph().outline())
                .flatMap(InstanceMetrics::advanceProblem);
        Optional<GridFit> fit = placed.glyph().fit();
        String advanceNote = fit.isEmpty() ? "" : fit.get().hinted().isPresent() ? ", hinted" : ", rounded";
        lineAdvance.setText(placed.glyph().isZeroWidthMark() && placed.glyph().advanceWidth() != 0
                ? String.format(Locale.US, "0 px  (originally %,d units)", placed.glyph().advanceWidth())
                : String.format(Locale.US, "%s px  (%,d units%s)", formatPixels(placed.advanceWidth()),
                        placed.glyph().advanceWidth(), advanceProblem.isPresent() ? ", default" : advanceNote));
        lineAdvance.setToolTipText(ADVANCE_TOOLTIP + (fit.isEmpty() ? "" : String.format(
                Locale.US, " Without hinting, it would be %.2f px.",
                placed.glyph().font().scale() * placed.glyph().advanceWidth())) + advanceProblem
                .map(problem -> " It does not follow the axes: " + problem + ".").orElse(""));
        lineKerning.setText(String.format(Locale.US, "%s px  (%,d units)",
                formatPixels(placed.kerning()), placed.glyph().kerning()));
        GlyphPosition position = placed.position();
        double resolvedX = position.x() + position.fractionX();
        double resolvedY = position.baselineY() + position.fractionY();
        idealX.setText(formatPixels(placed.originX()));
        idealY.setText(formatPixels(placed.originY()));
        snappedX.setText(formatPixels(resolvedX));
        snappedY.setText(formatPixels(resolvedY));
        shiftX.setText(formatShift(resolvedX - placed.originX()));
        shiftY.setText(formatShift(resolvedY - placed.originY()));
    }

    /** Shows which font supplies missing characters of the line, together with its axes. */
    void showFallback(Optional<ViewerFont> fallback) {
        fallbackNote.setText(fallback.map(ViewerFont::name).orElse("None. Missing characters appear as .notdef."));
        fallbackNote.setToolTipText(fallback.map(font -> "File: " + font.path()).orElse(null));
        fallbackNote.setForeground(fallback.isPresent() ? Theme.TEXT : Theme.MUTED);
        clearFallback.setEnabled(fallback.isPresent());
        fallback.ifPresentOrElse(font -> fallbackVariations.show(font.axes()), fallbackVariations::clear);
        revalidate();
    }

    /** Shows that a fallback font is being opened. Clearing cancels it. */
    void showFallbackOpening(String fileName) {
        fallbackNote.setText("Opening " + fileName + "…");
        fallbackNote.setToolTipText(null);
        fallbackNote.setForeground(Theme.MUTED);
        clearFallback.setEnabled(true);
    }

    /** Shows a kerning pair of the line, which can be null. */
    void showKerningPair(TextRender render, Optional<KerningPair> pair) {
        kerningPair.show(render, pair);
        revalidate();
    }

    /** Shows the contribution of the gaps alone, separate from changes in substitutions. */
    static String describeSpacing(TextRender render) {
        if (render.settings().letterSpacing() == 0) {
            return "Off. Nonzero spacing disables optional ligatures.";
        }
        long gaps = render.glyphs().stream().filter(glyph -> glyph.letterSpacing() != 0).count();
        return String.format(Locale.US, "%,d %s, %s px in total.", gaps, gaps == 1 ? "gap" : "gaps",
                formatShift(render.letterSpacing()));
    }

    /** Explains which kerning was used and why it does or does not change the line. */
    static String describeKerning(TextRender render) {
        Kerning requested = render.settings().kerning();
        if (requested == Kerning.NONE) {
            if (render.glyphs().stream().anyMatch(glyph -> glyph.glyph().isZeroWidthMark())) {
                return "Off. Mark positioning remains active.";
            }
            return render.glyphs().stream().anyMatch(TextRender::isPositioned)
                    ? "Off. Only the selected features position glyphs."
                    : render.letterSpacing() != 0 ? "Off. Only the letter spacing adjusts the advance widths."
                    : "Off. Glyphs follow each other at their advance widths.";
        }
        Kerning source = render.line().line().kerning();
        List<PlacedGlyph> fallback = render.glyphs().stream().filter(render::isFallback).toList();
        String text;
        if (fallback.isEmpty()) {
            text = describeKerning(requested, source, render.glyphs());
        } else {
            List<PlacedGlyph> primary = render.glyphs().stream().filter(glyph -> !render.isFallback(glyph)).toList();
            text = primary.isEmpty() ? "" : "Primary  ·  " + describeKerning(requested, source, primary) + "\n";
            text += "Fallback  ·  " + describeKerning(requested, fallback.getFirst().glyph().run().kerning(), fallback);
        }
        return render.adjustedGlyphs() > 0 && render.hasTooManyPairs()
                ? text + " There are too many pairs to list them." : text;
    }

    /** Describes the kerning of all glyphs from one font. */
    private static String describeKerning(Kerning requested, Kerning used, List<PlacedGlyph> glyphs) {
        if (used == Kerning.NONE) {
            return switch (requested) {
                case GPOS -> "This font has no supported GPOS kerning for Latin.";
                case LEGACY -> "This font has no usable kern table.";
                default -> "This font has neither supported GPOS kerning for Latin nor a usable kern table.";
            };
        }
        String source = used == Kerning.GPOS ? "GPOS" : "kern table";
        long count = glyphs.stream().filter(TextRender::isAdjusted).count();
        return count == 0
                ? "No pairs adjusted (" + source + ")."
                : String.format(Locale.US, "%,d %s adjusted, %.2f px in total (%s).",
                        count, count == 1 ? "glyph" : "glyphs",
                        glyphs.stream().mapToDouble(PlacedGlyph::kerning).sum(), source);
    }

    private static String formatShift(double value) {
        String text = formatPixels(value);
        return text.equals("0") || text.startsWith("-") ? text : "+" + text;
    }

    /** Explains why the typed text was not accepted. The previous glyph stays selected. */
    void showInputError(String message) {
        showNote(message, Theme.ERROR);
    }

    /** @param resolved where the glyph or the start of the line is drawn */
    void showOrigins(RenderSettings settings, GlyphPosition resolved) {
        requestedX.setText(formatPixels(settings.originX()));
        requestedY.setText(formatPixels(settings.originY()));
        resolvedX.setText(formatPixels(resolved.x() + resolved.fractionX()));
        resolvedY.setText(formatPixels(resolved.baselineY() + resolved.fractionY()));
    }

    static String formatPixels(double value) {
        DecimalFormat format = new DecimalFormat("0.######", DecimalFormatSymbols.getInstance(Locale.US));
        String text = format.format(value);
        return text.equals("-0") ? "0" : text;
    }

    private void showNote(String text, Color color) {
        selectionNote.setText(text);
        selectionNote.setForeground(color);
    }

    private void settingsChanged() {
        if (!resetting) {
            listener.settingsChanged();
        }
    }

    // Sections

    private void addSelection() {
        int first = getComponentCount();
        addHeader("GLYPH", null, 0);
        Theme.describe(character, "Character",
                "One character or a code point such as U+1F600, or a sequence such as U+2764 U+FE0F, applied by Enter");
        Theme.describe(previousCharacter, "Previous character", "Previous character in the font (Alt+Shift+Left)");
        Theme.describe(nextCharacter, "Next character", "Next character in the font (Alt+Shift+Right)");
        addRow("Character", withButtons(character, previousCharacter, nextCharacter), 8);
        Theme.describe(glyphId, "Glyph ID", "Glyph ID, applied by Enter");
        Theme.describe(previousGlyph, "Previous glyph", "Previous glyph ID (Alt+Left)");
        Theme.describe(nextGlyph, "Next glyph", "Next glyph ID (Alt+Right)");
        addRow("Glyph ID", withButtons(glyphId, previousGlyph, nextGlyph), 6);

        previousCharacter.addActionListener(_ -> listener.characterStepped(-1));
        nextCharacter.addActionListener(_ -> listener.characterStepped(1));
        previousGlyph.addActionListener(_ -> listener.glyphStepped(-1));
        nextGlyph.addActionListener(_ -> listener.glyphStepped(1));
        // An error always refers to the last input, so the other field goes back to the selected glyph.
        commitOnEnterOrExit(character, () -> shownCharacter, text -> {
            glyphId.setText(shownGlyphId);
            listener.characterEntered(text);
        });
        commitOnEnterOrExit(glyphId, () -> shownGlyphId, text -> {
            character.setText(shownCharacter);
            listener.glyphIdEntered(text);
        });

        addWide(selectionNote, 8);
        hinting.addActionListener(_ -> listener.hintingRequested());
        addWide(hinting, 8);
        showOnlyIn(ViewMode.GLYPH, first);
    }

    private void addLineSelection() {
        int first = getComponentCount();
        Theme.describe(previousInLine, "Previous glyph in line", "Previous glyph in the line (Alt+Left)");
        Theme.describe(nextInLine, "Next glyph in line", "Next glyph in the line (Alt+Right)");
        previousInLine.addActionListener(_ -> listener.glyphStepped(-1));
        nextInLine.addActionListener(_ -> listener.glyphStepped(1));
        addHeader("GLYPH IN LINE", buttons(previousInLine, nextInLine), 0);
        addWide(lineNote, 6);
        addRow("Glyph ID", lineGlyphId, 4);
        lineFont.putClientProperty("html.disable", Boolean.TRUE); // The name can be any string from the font.
        addRow("Font", lineFont, 4);
        addRow("Advance", lineAdvance, 4);
        lineAdvance.setToolTipText(ADVANCE_TOOLTIP);
        addRow("Kerning", lineKerning, 4);
        lineKerning.setToolTipText("Adjustment of the distance to the next glyph, without that of other features");
        idealX.setToolTipText("Glyph origin before snapping, including any placement from GPOS");
        idealY.setToolTipText(idealX.getToolTipText());
        addRow("", pair(Theme.label("X", Theme.MUTED), Theme.label("Y", Theme.MUTED)), 4);
        addRow("Ideal", pair(idealX, idealY), 2);
        addRow("Snapped", pair(snappedX, snappedY), 4);
        addRow("Shift", pair(shiftX, shiftY), 4);
        Theme.describe(openLineGlyph, "Open in single glyph view",
                "Show this glyph on its own, with its points and bounds");
        openLineGlyph.setMargin(new Insets(2, 8, 2, 8));
        openLineGlyph.addActionListener(_ -> listener.lineGlyphOpened());
        addWide(openLineGlyph, 8);
        showOnlyIn(ViewMode.TEXT, first);
    }

    private void addFallback() {
        int first = getComponentCount();
        addHeader("FALLBACK FONT", null, 14);
        addWide(fallbackNote, 6);
        JButton installed = Theme.describe(new JButton("Installed…"), "Installed fallback font",
                "Choose an installed font file for characters that this font does not have");
        installed.addActionListener(_ -> listener.installedFallbackRequested());
        JButton file = Theme.describe(new JButton("File…"), "Fallback font file",
                "Open a font file for characters that this font does not have");
        file.addActionListener(_ -> listener.fallbackFileRequested());
        Theme.describe(clearFallback, "Clear fallback font", "Show missing characters as .notdef again");
        clearFallback.addActionListener(_ -> listener.fallbackCleared());
        JPanel row = new JPanel(new GridLayout(1, 0, 4, 0));
        row.setOpaque(false);
        for (JButton button : List.of(installed, file, clearFallback)) {
            button.setMargin(new Insets(2, 2, 2, 2));
            row.add(button);
        }
        addWide(row, 4);

        ButtonGroup group = new ButtonGroup();
        JPanel strategies = new JPanel(new GridLayout(1, 0, 4, 0));
        strategies.setOpaque(false);
        for (FallbackStrategy strategy : FallbackStrategy.values()) {
            JToggleButton button = switch (strategy) {
                case CHARACTER -> Theme.describe(new JToggleButton("Per character"), "Fallback per character",
                        "Every character uses the first font that has it, so a mark can come from another font than its"
                                + " base character");
                case COMBINING_SEQUENCE -> Theme.describe(new JToggleButton("Keep marks"), "Keep marks with fallback",
                        "Use the fallback for a base character and its marks if only this font has all of them, so that"
                                + " they can be attached. Try x and U+0301, and x, U+0302 and U+0301");
            };
            button.setMargin(new Insets(2, 2, 2, 2));
            button.addActionListener(_ -> settingsChanged());
            group.add(button);
            fallbackStrategies.put(strategy, button);
            strategies.add(button);
        }
        addWide(strategies, 6);
        strategyNote.setForeground(Theme.MUTED);
        addWide(strategyNote, 4);
        addPanel(fallbackVariations);
        showOnlyIn(ViewMode.TEXT, first);
    }

    /** Adds the controls for the axes of a font. The mode can hide the row, while the panel in it hides itself. */
    private void addPanel(VariationPanel panel) {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.add(panel);
        addWide(row, 0);
    }

    /** Hides all rows added since then in other modes. */
    private void showOnlyIn(ViewMode mode, int firstRow) {
        modeRows.get(mode).addAll(rowsFrom(firstRow));
    }

    private List<JComponent> rowsFrom(int first) {
        List<JComponent> rows = new ArrayList<>();
        for (int i = first; i < getComponentCount(); i++) {
            rows.add((JComponent) getComponent(i));
        }
        return rows;
    }

    private void addRendering() {
        JButton reset = new JButton("Reset");
        Theme.describe(reset, "Reset", "Restore the initial rendering, axes, position and overlays");
        reset.addActionListener(_ -> reset());
        addHeader("RENDERING", reset, 14);
        addRow("Size, ppem", pixelsPerEm, 6);
        addRow("Samples", samples, 6);

        int first = getComponentCount();
        addTextHinting();
        addSubstitutions();
        substitutionNote.setForeground(Theme.MUTED);
        addWide(substitutionNote, 2);
        addLetterSpacing();

        Theme.describe(attachMarks, "Attach marks to base glyphs",
                "Place accents and other marks by the anchors of the GPOS mark feature for Latin. They have no width"
                        + " then. This needs text with separate marks, such as e and U+0301. In a ligature, a mark"
                        + " stays at the character that it follows. Try f, U+0327 and i with standard ligatures in"
                        + " Sans Serif Collection");
        attachMarks.addActionListener(_ -> {
            stackMarks.setEnabled(attachMarks.isSelected());
            settingsChanged();
        });
        addRow("Marks", attachMarks, 6);
        Theme.describe(stackMarks, "Stack marks on other marks",
                "Also attach marks to the mark before them by the anchors of the GPOS mkmk feature for Latin, so that"
                        + " several accents do not overlap. Try x, U+0302 and U+0301");
        stackMarks.setEnabled(false);
        stackMarks.addActionListener(_ -> settingsChanged());
        addRow("", stackMarks, 2);
        markNote.setForeground(Theme.MUTED);
        addWide(markNote, 2);

        ButtonGroup group = new ButtonGroup();
        JPanel row = new JPanel(new GridLayout(1, 0, 4, 0));
        row.setOpaque(false);
        for (Kerning source : Kerning.values()) {
            JToggleButton button = switch (source) {
                case NONE -> kerningButton("Off", "No kerning");
                case AUTO -> kerningButton("Auto", "Supported GPOS kerning, or else the kern table");
                case GPOS -> kerningButton("GPOS", "Adjustments of the GPOS kern feature for Latin");
                case LEGACY -> kerningButton("Legacy", "Pairs from the legacy kern table");
            };
            group.add(button);
            kerning.put(source, button);
            row.add(button);
        }
        addRow("Kerning", row, 6);
        kerningNote.setForeground(Theme.MUTED);
        addWide(kerningNote, 2);
        // Below the buttons, so that they stay in place when the kerning is turned on. The row belongs to the mode,
        // while the panel inside of it hides itself without any pairs.
        JPanel pairRow = new JPanel(new BorderLayout());
        pairRow.setOpaque(false);
        pairRow.add(kerningPair);
        addWide(pairRow, 8);
        showOnlyIn(ViewMode.TEXT, first);
    }

    private void addTextHinting() {
        ButtonGroup group = new ButtonGroup();
        JPanel row = new JPanel(new GridBagLayout());
        row.setOpaque(false);
        GridBagConstraints cell = new GridBagConstraints();
        cell.weightx = 1;
        cell.fill = GridBagConstraints.HORIZONTAL;
        for (TextHinting hinting : TextHinting.values()) {
            JToggleButton button = Theme.describe(new JToggleButton(hinting.label), hinting.label + " hinting",
                    hinting.description + " (Ctrl+H for the next one)");
            button.setMargin(new Insets(2, 2, 2, 2));
            button.addActionListener(_ -> settingsChanged());
            group.add(button);
            hintings.put(hinting, button);
            row.add(button, cell);
            cell.insets = new Insets(0, 4, 0, 0);
        }
        addRow("Hinting", row, 6);
        hintingNote.setForeground(Theme.MUTED);
        addWide(hintingNote, 2);
    }

    private void addLetterSpacing() {
        JButton reset = Theme.describe(new JButton("0"), "Reset letter spacing",
                "Set the letter spacing to 0, and apply the selected ligatures again");
        reset.setMargin(new Insets(2, 6, 2, 6));
        reset.addActionListener(_ -> letterSpacing.setValue(0.0));
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        row.add(letterSpacing);
        row.add(reset, BorderLayout.LINE_END);
        addRow("Spacing", row, 6);
        spacingNote.setForeground(Theme.MUTED);
        addWide(spacingNote, 2);
    }

    private void addSubstitutions() {
        Theme.describe(standardLigatures, "Standard ligatures and substitutions",
                "Apply liga from the GSUB table for Latin, "
                        + "such as fi ligatures and letters that change next to certain others");
        Theme.describe(discretionaryLigatures, "Discretionary ligatures",
                "Apply dlig from the GSUB table for Latin, such as decorative ligatures for ct and st");
        addCheckBoxes("Ligatures", standardLigatures, discretionaryLigatures);

        Theme.describe(figureSpacing, "Digit width",
                "Digits meant to have the same width (tnum), or individual widths (pnum), if the font has them");
        addChoice("Digit width", figureSpacing, spacing -> switch (spacing) {
            case DEFAULT -> "Font default";
            case PROPORTIONAL -> "Proportional (pnum)";
            case TABULAR -> "Tabular (tnum)";
        });
        Theme.describe(figureStyle, "Digit style",
                "Digits as tall as capitals (lnum), or of different heights (onum), if the font has them");
        addChoice("Digit style", figureStyle, style -> switch (style) {
            case DEFAULT -> "Font default";
            case LINING -> "Lining (lnum)";
            case OLD_STYLE -> "Old-style (onum)";
        });

        Theme.describe(lowercaseSmallCaps, "Small capitals for lowercase letters",
                "Apply smcp for Latin with its substitutions (GSUB) and positions (GPOS), if the font has small"
                        + " capitals. The text stays the same");
        Theme.describe(uppercaseSmallCaps, "Small capitals for uppercase letters",
                "Apply c2sc for Latin with its substitutions (GSUB) and positions (GPOS), if the font has small"
                        + " capitals. The text stays the same");
        addCheckBoxes("Small caps", lowercaseSmallCaps, uppercaseSmallCaps);
    }

    private void addCheckBoxes(String text, JCheckBox first, JCheckBox second) {
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.add(first, BorderLayout.LINE_START);
        row.add(second);
        for (JCheckBox checkBox : List.of(first, second)) {
            checkBox.addActionListener(_ -> settingsChanged());
        }
        addRow(text, row, 6);
    }

    private <T> void addChoice(String text, JComboBox<T> choice, Function<T, String> label) {
        choice.setRenderer(new DefaultListCellRenderer() {
            @Override
            @SuppressWarnings("unchecked")
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean selected, boolean focused) {
                return super.getListCellRendererComponent(list, label.apply((T) value), index, selected, focused);
            }
        });
        choice.addActionListener(_ -> settingsChanged());
        addRow(text, choice, 6);
    }

    private void addColors() {
        addHeader("COLOR", null, 18);
        Theme.describe(color, "Color", "Draw glyphs from their color layers if the font has any");
        Theme.describe(monochrome, "Monochrome", "Draw every glyph from its own outline in the foreground color");
        ButtonGroup group = new ButtonGroup();
        JPanel row = new JPanel(new GridLayout(1, 0, 4, 0));
        row.setOpaque(false);
        for (JToggleButton button : List.of(color, monochrome)) {
            button.setMargin(new Insets(2, 2, 2, 2));
            button.addActionListener(_ -> settingsChanged());
            group.add(button);
            row.add(button);
        }
        addWide(row, 6);
        Theme.describe(foregroundButton, "Foreground color",
                "Color of the text, for glyphs without color layers and layers that ask for it");
        foregroundButton.setMargin(new Insets(2, 8, 2, 8));
        foregroundButton.setHorizontalAlignment(SwingConstants.LEADING);
        foregroundButton.addActionListener(_ -> listener.foregroundRequested());
        foregroundRow = addRow("Foreground", foregroundButton, 6);
        segmentColorRow = addRow("Segments", segmentColors, 6);
        for (PaletteSpinner spinner : List.of(palette, fallbackPalette)) {
            spinner.addChangeListener(_ -> settingsChanged());
            addRow(spinner == palette ? "Palette" : "Fallback", spinner, 6);
            spinner.row = (JComponent) getComponent(getComponentCount() - 1);
        }
        colorNote.setForeground(Theme.MUTED);
        addWide(colorNote, 6);
        layerList.setVisible(false);
        addWide(layerList, 4);
    }

    private JToggleButton kerningButton(String label, String description) {
        JToggleButton button = Theme.describe(new JToggleButton(label), label + " kerning", description);
        button.setMargin(new Insets(2, 2, 2, 2));
        button.addActionListener(_ -> settingsChanged());
        return button;
    }

    private void addPositioning() {
        int first = getComponentCount();
        addHeader("POSITION", null, 18);
        for (JComboBox<Integer> steps : List.of(stepsX, stepsY)) {
            steps.setRenderer(new StepsRenderer());
            steps.setMaximumRowCount(STEPS.length);
            steps.setPreferredSize(new Dimension(60, steps.getPreferredSize().height));
            steps.addActionListener(_ -> settingsChanged());
        }
        Theme.describe(stepsX, "Horizontal steps",
                "Allowed horizontal origins within a pixel. Hinted glyphs are always at whole pixels");
        Theme.describe(stepsY, "Vertical steps",
                "Allowed baselines within a pixel. Lines with hinted glyphs always have a whole one");
        addRow("", pair(Theme.label("X", Theme.MUTED), Theme.label("Y", Theme.MUTED)), 6);
        addRow("Steps", pair(stepsX, stepsY), 2);
        addRow("Offset X", offsetX, 8);
        addRow("Offset Y", offsetY, 6);
        addRow("Requested", pair(requestedX, requestedY), 10);
        addRow("Resolved", pair(resolvedX, resolvedY), 4);
        positionRows.addAll(rowsFrom(first));
    }

    private void addBackgrounds() {
        int first = getComponentCount();
        addHeader("BACKGROUND", null, 18);
        ButtonGroup group = new ButtonGroup();
        JPanel row = new JPanel(new GridLayout(1, 0, 4, 0));
        row.setOpaque(false);
        for (LineBackground background : LineBackground.values()) {
            JToggleButton button = Theme.describe(
                    new JToggleButton(background.label), background.label + " background", background.description);
            button.setMargin(new Insets(2, 2, 2, 2));
            button.addActionListener(_ -> listener.overlaysChanged());
            group.add(button);
            backgrounds.put(background, button);
            row.add(button);
        }
        addWide(row, 6);
        showOnlyIn(ViewMode.TEXT, first);
    }

    private void addOverlays() {
        addHeader("OVERLAYS", null, 18);
        for (Overlay overlay : Overlay.values()) {
            JCheckBox checkBox = checkBox(overlay.label);
            Theme.describe(checkBox, overlay.label, overlay.description);
            checkBox.addActionListener(_ -> listener.overlaysChanged());
            overlays.put(overlay, checkBox);
            JPanel row = new JPanel(new BorderLayout());
            row.setOpaque(false);
            row.add(checkBox);
            row.add(new Legend(overlay), BorderLayout.LINE_END);
            addWide(row, overlay.ordinal() == 0 ? 6 : 1);
            if (overlay.modes.size() == 1) {
                modeRows.get(overlay.modes.iterator().next()).add(row);
            }
        }
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.weighty = 1;
        add(filler, constraints);
    }

    private static void commitOnEnterOrExit(
            JTextField field, Supplier<String> shown, Consumer<String> commit) {
        field.addActionListener(_ -> commit.accept(field.getText()));
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                field.selectAll();
            }

            @Override
            public void focusLost(FocusEvent e) {
                if (!e.isTemporary() && !field.getText().equals(shown.get())) {
                    commit.accept(field.getText());
                }
            }
        });
    }

    // Layout

    private void addHeader(String text, JComponent action, int gap) {
        addWide(header(text, action), gap);
    }

    /** @param action control on the right side, or null */
    static JPanel header(String text, JComponent action) {
        JLabel label = Theme.label(text, Theme.MUTED);
        label.setFont(Theme.font(Font.BOLD, 0.92f));
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(label);
        if (action != null) {
            header.add(action, BorderLayout.LINE_END);
        }
        return header;
    }

    private JPanel addRow(String text, JComponent component, int gap) {
        JLabel label = Theme.label(text, Theme.TEXT);
        label.setPreferredSize(new Dimension(LABEL_WIDTH, label.getPreferredSize().height));
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(label, BorderLayout.LINE_START);
        row.add(component);
        addWide(row, gap);
        return row;
    }

    private void addWide(JComponent component, int gap) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.insets = new Insets(gap, 0, 0, 0);
        add(component, constraints);
    }

    private static JPanel pair(JComponent first, JComponent second) {
        JPanel pair = new JPanel(new GridLayout(1, 2, 8, 0));
        pair.setOpaque(false);
        pair.add(first);
        pair.add(second);
        return pair;
    }

    private static JPanel withButtons(JTextField field, JButton previous, JButton next) {
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.setOpaque(false);
        panel.add(field);
        panel.add(buttons(previous, next), BorderLayout.LINE_END);
        return panel;
    }

    static JPanel buttons(JButton previous, JButton next) {
        int height = new JTextField().getPreferredSize().height + 4;
        JPanel buttons = new JPanel(new GridLayout(1, 2, 4, 0));
        buttons.setOpaque(false);
        for (JButton button : new JButton[] { previous, next }) {
            button.setMargin(new Insets(0, 0, 0, 0));
            button.setPreferredSize(new Dimension(36, height));
            buttons.add(button);
        }
        return buttons;
    }

    /** Creates a text that wraps instead of being cut off. */
    private static JTextArea note() {
        return note(2);
    }

    /** Creates a text that wraps and has at least the given number of rows. */
    static JTextArea note(int rows) {
        JTextArea note = new JTextArea(rows, 1);
        note.setEditable(false);
        note.setFocusable(false);
        // Updating a read-only note must not scroll the side panel to its invisible caret.
        if (note.getCaret() instanceof DefaultCaret caret) {
            caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        }
        note.setOpaque(false);
        note.setLineWrap(true);
        note.setWrapStyleWord(true);
        note.setBorder(null);
        note.setFont(Theme.font(Font.PLAIN, 1));
        return note;
    }

    private static JCheckBox checkBox(String text) {
        JCheckBox checkBox = new JCheckBox(text);
        checkBox.setOpaque(false);
        checkBox.setForeground(Theme.TEXT);
        checkBox.setMargin(new Insets(0, 0, 0, 0));
        checkBox.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        return checkBox;
    }

    private static JLabel value() {
        return Theme.label("–", Theme.TEXT);
    }

    // The panel fills the width of the scroll pane and scrolls only vertically.

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return 24;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return orientation == SwingConstants.VERTICAL ? visible.height : visible.width;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() > getPreferredSize().height;
    }

    /** Index of a palette, starting from the default one with 0. The row is only visible if there is a choice. */
    private static final class PaletteSpinner extends JSpinner {

        private final SpinnerNumberModel model;
        private final String description;
        private JComponent row;

        PaletteSpinner(String name, String description) {
            super(new SpinnerNumberModel(0, 0, 0, 1));
            model = (SpinnerNumberModel) getModel();
            this.description = description;
            Theme.describe(this, name, description);
        }

        int value() {
            return model.getNumber().intValue();
        }

        void setCount(int count) {
            int last = Math.max(count - 1, 0);
            if (count > 0) { // Otherwise, the selection is only hidden for now.
                model.setValue(Math.min(value(), last));
                model.setMaximum(last);
            }
            setToolTipText(description + ", from 0 to " + last);
            row.setVisible(count > 1);
        }

        void reset() {
            model.setValue(0);
        }
    }

    record Swatch(Color color) implements Icon {

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            if (color.getAlpha() < 255) {
                for (int i = 0; i < getIconWidth(); i += 4) {
                    for (int j = 0; j < getIconHeight(); j += 4) {
                        graphics.setColor((i + j) % 8 == 0 ? Theme.PAPER : Theme.BORDER);
                        graphics.fillRect(x + i, y + j, 4, 4);
                    }
                }
            }
            graphics.setColor(color);
            graphics.fillRect(x, y, getIconWidth(), getIconHeight());
            graphics.setColor(Theme.MUTED);
            graphics.drawRect(x, y, getIconWidth() - 1, getIconHeight() - 1);
        }

        @Override
        public int getIconWidth() {
            return 24;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }

    private static final class StepsRenderer extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focused) {
            int steps = (Integer) value;
            String text = switch (steps) {
                case RenderSettings.UNRESTRICTED -> "Any";
                case 1 -> "1 (whole)";
                default -> Integer.toString(steps);
            };
            return super.getListCellRendererComponent(list, text, index, selected, focused);
        }
    }

    /** Sample of how an overlay looks on the canvas. */
    private static final class Legend extends JComponent {

        private final Overlay overlay;

        Legend(Overlay overlay) {
            this.overlay = overlay;
            setPreferredSize(new Dimension(34, 16));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D graphics = (Graphics2D) g.create();
            Theme.setHints(graphics);
            double x = getWidth() / 2.0;
            double y = getHeight() / 2.0;
            graphics.setColor(overlay.color);
            switch (overlay) {
                case PIXEL_GRID -> {
                    graphics.setStroke(new BasicStroke(1));
                    for (int i = -1; i <= 1; i++) {
                        graphics.draw(new Line2D.Double(x - 9, y + i * 5, x + 9, y + i * 5));
                        graphics.draw(new Line2D.Double(x + i * 5, y - 8, x + i * 5, y + 8));
                    }
                }
                case SAMPLES -> {
                    for (int i = -2; i <= 2; i++) {
                        for (int j = -1; j <= 1; j++) {
                            graphics.fillRect((int) x + i * 5 - 1, (int) y + j * 5 - 1, 2, 2);
                        }
                    }
                }
                case POINTS -> {
                    GlyphPainter.paintMarker(GlyphPainter.Marker.ON_CURVE, x - 7, y, graphics);
                    GlyphPainter.paintMarker(GlyphPainter.Marker.OFF_CURVE, x + 7, y, graphics);
                }
                case IMPLIED_POINTS -> GlyphPainter.paintMarker(GlyphPainter.Marker.IMPLIED, x, y, graphics);
                case POINT_INDICES -> {
                    graphics.setFont(Theme.font(Font.PLAIN, 0.9f));
                    var metrics = graphics.getFontMetrics();
                    graphics.drawString("12", (float) (x - metrics.stringWidth("12") / 2.0),
                            (float) (y + metrics.getAscent() / 2.0 - 1));
                }
                case KERNING_PAIR -> {
                    graphics.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
                            new float[] { 4, 3 }, 0));
                    graphics.draw(new Rectangle2D.Double(x + 2, y - 5, 10, 10));
                    graphics.setStroke(new BasicStroke(2));
                    graphics.draw(new Line2D.Double(x + 1, y, x - 12, y));
                    graphics.draw(new Line2D.Double(x - 12, y, x - 8, y - 4));
                    graphics.draw(new Line2D.Double(x - 12, y, x - 8, y + 4));
                }
                case LINE_ORIGINS -> TextPainter.paintOrigins(x - 4, y, x + 6, y, graphics);
                case MARK_ATTACHMENTS -> TextPainter.paintAnchors(
                        x - 4, y, x + 6, y, TextPainter.AnchorShape.DIAMOND, false, graphics);
                case MISSING_GLYPHS, FALLBACK_GLYPHS -> {
                    graphics.setColor(new Color(
                            overlay.color.getRed(), overlay.color.getGreen(), overlay.color.getBlue(), 110));
                    graphics.fill(new Rectangle2D.Double(x - 13, y - 5, 26, 10));
                }
                case LINE_ADVANCES -> {
                    graphics.setStroke(new BasicStroke(1.5f));
                    graphics.draw(new Line2D.Double(x - 13, y, x + 13, y));
                    for (int i = -1; i <= 1; i++) {
                        graphics.draw(new Line2D.Double(x + i * 12, y - 4, x + i * 12, y + 4));
                    }
                }
                case OUTLINE, BASELINE, ADVANCE, COMPUTED_BOUNDS, DECLARED_BOUNDS,
                     LINE_BASELINE, LINE_EXTENTS, LOGICAL_BOUNDS, INK_BOUNDS, LINE_OUTLINES -> {
                    boolean dashed = switch (overlay) {
                        case ADVANCE, DECLARED_BOUNDS, LINE_EXTENTS, INK_BOUNDS -> true;
                        default -> false;
                    };
                    graphics.setStroke(dashed
                            ? new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
                                    overlay == Overlay.LINE_EXTENTS
                                            ? new float[] { 3, 2.25f }
                                            : new float[] { 6, 4 }, 0)
                            : new BasicStroke(2));
                    graphics.draw(new Line2D.Double(x - 13, y, x + 13, y));
                }
            }
            graphics.dispose();
        }
    }
}
