package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Main window. It connects the controls with the canvas, and runs file access and rendering in the background.
 */
final class ViewerFrame extends JFrame implements ControlPanel.Listener, GlyphCanvas.Listener {

    private static final int SIDE_PANEL_WIDTH = 316;
    private static final double ZOOM_STEP = 1.5;

    private final LatestTask fontTask = new LatestTask(worker("font loader"), SwingUtilities::invokeLater);
    private final LatestTask fallbackTask = new LatestTask(worker("fallback loader"), SwingUtilities::invokeLater);
    private final LatestTask fallbackListTask = new LatestTask(worker("fallback list"), SwingUtilities::invokeLater);
    private final LatestTask renderTask = new LatestTask(worker("renderer"), SwingUtilities::invokeLater);
    private final LatestTask hintTask = new LatestTask(worker("hint inspector"), SwingUtilities::invokeLater);
    private final RenderCache renderCache = new RenderCache(); // only used within the tasks of the renderer

    private final JLabel fontName = Theme.label("No font", Theme.TEXT);
    private final JLabel fontDetails = Theme.label(" ", Theme.MUTED);
    private final JComboBox<String> faces = new JComboBox<>();
    private final JLabel status = new JLabel(" ");
    private final JLabel readout = Theme.label(" ", Theme.MUTED);
    private final JLabel zoom = new JLabel("100%", SwingConstants.CENTER);
    private final JToggleButton fit = new JToggleButton("Fit");
    private final Map<ViewMode, JToggleButton> modeButtons = new EnumMap<>(ViewMode.class);
    private final CardLayout canvasCards = new CardLayout();
    private final JPanel canvases = new JPanel(canvasCards);
    private final GlyphCanvas glyphCanvas = new GlyphCanvas("Glyph canvas", this);
    private final GlyphCanvas textCanvas = new GlyphCanvas("Text canvas", this); // has its own zoom and position
    private final TextInput textInput = new TextInput(this::textChanged);
    private final MeasurementBar measurements = new MeasurementBar();
    private ControlPanel controls; // null while it is being created

    private ViewerFont font; // null until one is loaded
    private ViewerFont fallback; // for characters of the line that the font does not have, or null
    private int fallbackRequest; // changes whenever the user chooses or clears the fallback
    private ViewerFont glyphFont; // font of the single glyph, which is the fallback after opening one of its glyphs
    private GlyphSelection selection; // in the font of the single glyph
    private GlyphSelection previousSelection; // in the primary font, to go back to from a glyph of the fallback
    private ViewMode mode = ViewMode.GLYPH;
    private TextRender textRender; // null until the line is rendered, or if that is not possible
    private TextRender.Selection lineGlyph; // selected in the line, or null
    private TextRender.Selection pairPartner; // the other glyph of the selected kerning pair, or null to choose any
    private HintDialog hintDialog; // null unless it is open
    private Path directory;

    ViewerFrame() {
        super("Glyph Viewer");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        controls = new ControlPanel(this);
        controls.showSelection(null, null);
        overlaysChanged();
        for (GlyphCanvas canvas : List.of(glyphCanvas, textCanvas)) {
            canvas.clear("Open a font to begin");
        }
        canvases.add(glyphCanvas, ViewMode.GLYPH.name());
        canvases.add(textCanvas, ViewMode.TEXT.name());

        JScrollPane side = new JScrollPane(
                controls, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        side.setBorder(null);
        side.getViewport().setBackground(Theme.PANEL);
        JPanel sidePanel = new JPanel(new BorderLayout());
        sidePanel.setBorder(line(0, 1, 0, 0));
        sidePanel.setPreferredSize(new Dimension(SIDE_PANEL_WIDTH, 0));
        sidePanel.add(createModeSwitch(), BorderLayout.PAGE_START);
        sidePanel.add(side);

        textInput.setBorder(BorderFactory.createCompoundBorder(line(0, 0, 1, 0), textInput.getBorder()));
        measurements.setBorder(BorderFactory.createCompoundBorder(
                line(1, 0, 0, 0), BorderFactory.createEmptyBorder(7, 16, 7, 8)));
        JPanel above = new JPanel(new BorderLayout());
        above.add(textInput, BorderLayout.PAGE_START);
        above.add(status);
        JPanel below = new JPanel(new BorderLayout());
        below.add(measurements, BorderLayout.PAGE_START);
        below.add(createViewBar());
        JPanel center = new JPanel(new BorderLayout());
        center.add(above, BorderLayout.PAGE_START);
        center.add(canvases);
        center.add(below, BorderLayout.PAGE_END);
        status.setOpaque(true);
        status.setBorder(BorderFactory.createCompoundBorder(
                line(0, 0, 1, 0), BorderFactory.createEmptyBorder(7, 16, 7, 16)));
        showStatus("No glyph selected", Theme.MUTED, Theme.PANEL);

        JPanel content = new JPanel(new BorderLayout());
        content.add(createHeader(), BorderLayout.PAGE_START);
        content.add(center);
        content.add(sidePanel, BorderLayout.LINE_END);
        setContentPane(content);
        addShortcuts();
        showMode();

        setMinimumSize(new Dimension(820, 480));
        pack();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1180, screen.width), Math.min(800, screen.height));
        setLocationRelativeTo(null);
        glyphCanvas.requestFocusInWindow();
    }

    // Layout

    private JPanel createHeader() {
        // A font can supply any string as its name. Always display it as plain text.
        fontName.putClientProperty("html.disable", Boolean.TRUE);
        fontName.setFont(Theme.font(Font.BOLD, 1.4f));
        JPanel title = new JPanel(new BorderLayout(0, 2));
        title.setOpaque(false);
        title.add(fontName);
        title.add(fontDetails, BorderLayout.PAGE_END);

        JButton installed = Theme.describe(
                new JButton("Installed fonts…"), "Installed fonts", "Choose a Windows font file (Ctrl+I)");
        installed.addActionListener(_ -> openInstalledFont());
        JButton open = Theme.describe(new JButton("Open file…"), "Open file", "Open a font or collection (Ctrl+O)");
        open.addActionListener(_ -> openFontFile());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 5));
        buttons.setOpaque(false);
        Theme.describe(faces, "Collection face", "Choose a face from this collection");
        faces.setPreferredSize(new Dimension(224, installed.getPreferredSize().height + 4));
        faces.setVisible(false);
        faces.addActionListener(_ -> {
            if (faces.isEnabled() && faces.getSelectedIndex() >= 0) {
                openFace(faces.getSelectedIndex());
            }
        });
        buttons.add(faces);
        for (JButton button : List.of(installed, open)) {
            button.setMargin(new Insets(4, 12, 4, 12));
            buttons.add(button);
        }

        JPanel header = new JPanel(new BorderLayout(16, 0));
        header.setBackground(Theme.PAPER);
        header.setBorder(BorderFactory.createCompoundBorder(
                line(0, 0, 1, 0), BorderFactory.createEmptyBorder(10, 16, 10, 8)));
        header.add(title);
        header.add(buttons, BorderLayout.LINE_END);
        return header;
    }

    private JPanel createModeSwitch() {
        JPanel panel = new JPanel(new GridLayout(1, 0, 4, 0));
        panel.setBackground(Theme.PANEL);
        panel.setBorder(BorderFactory.createCompoundBorder(
                line(0, 0, 1, 0), BorderFactory.createEmptyBorder(8, 16, 8, 16)));
        ButtonGroup group = new ButtonGroup();
        for (ViewMode mode : ViewMode.values()) {
            JToggleButton button = Theme.describe(new JToggleButton(mode.label), mode.label, mode.description);
            button.setMargin(new Insets(4, 8, 4, 8));
            button.addActionListener(_ -> setMode(mode));
            group.add(button);
            modeButtons.put(mode, button);
            panel.add(button);
        }
        return panel;
    }

    private JPanel createViewBar() {
        JButton zoomOut = Theme.describe(new JButton("−"), "Zoom out", "Zoom out (Ctrl+Minus)");
        zoomOut.addActionListener(_ -> canvas().zoomTo(canvas().zoom() / ZOOM_STEP));
        JButton zoomIn = Theme.describe(new JButton("+"), "Zoom in", "Zoom in (Ctrl+Plus)");
        zoomIn.addActionListener(_ -> canvas().zoomTo(canvas().zoom() * ZOOM_STEP));
        Theme.describe(fit, "Fit", "Fit the content and keep it fitted (Ctrl+0 or double-click)");
        fit.addActionListener(_ -> canvas().fit());
        JButton actualSize = Theme.describe(new JButton("1:1"), "Actual size", "Show at 100% (Ctrl+1)");
        actualSize.addActionListener(_ -> canvas().showActualSize());

        zoom.setForeground(Theme.TEXT);
        zoom.setPreferredSize(new Dimension(68, zoom.getPreferredSize().height));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
        buttons.setOpaque(false);
        for (JComponent component : List.of(zoomOut, zoom, zoomIn, fit, actualSize)) {
            if (component instanceof AbstractButton button) {
                button.setMargin(new Insets(2, 8, 2, 8));
            }
            buttons.add(component);
        }

        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setBackground(Theme.PANEL);
        bar.setBorder(BorderFactory.createCompoundBorder(
                line(1, 0, 0, 0), BorderFactory.createEmptyBorder(6, 16, 6, 8)));
        bar.add(readout);
        bar.add(buttons, BorderLayout.LINE_END);
        return bar;
    }

    private static Border line(int top, int left, int bottom, int right) {
        return BorderFactory.createMatteBorder(top, left, bottom, right, Theme.BORDER);
    }

    private void addShortcuts() {
        addShortcut("ctrl O", this::openFontFile);
        addShortcut("ctrl I", this::openInstalledFont);
        addShortcut("ctrl G", () -> setMode(ViewMode.GLYPH));
        addShortcut("ctrl T", () -> setMode(ViewMode.TEXT));
        addShortcut("ctrl H", this::hintingRequested);
        addShortcut("alt LEFT", () -> glyphStepped(-1));
        addShortcut("alt RIGHT", () -> glyphStepped(1));
        addShortcut("alt shift LEFT", () -> characterOrPairStepped(-1));
        addShortcut("alt shift RIGHT", () -> characterOrPairStepped(1));
        addShortcut("ctrl 0", () -> canvas().fit());
        addShortcut("ctrl NUMPAD0", () -> canvas().fit());
        addShortcut("ctrl 1", () -> canvas().showActualSize());
        addShortcut("ctrl NUMPAD1", () -> canvas().showActualSize());
        for (String key : List.of("ctrl EQUALS", "ctrl shift EQUALS", "ctrl PLUS", "ctrl ADD")) {
            addShortcut(key, () -> canvas().zoomTo(canvas().zoom() * ZOOM_STEP));
        }
        for (String key : List.of("ctrl MINUS", "ctrl SUBTRACT")) {
            addShortcut(key, () -> canvas().zoomTo(canvas().zoom() / ZOOM_STEP));
        }
    }

    private void addShortcut(String key, Runnable action) {
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key), key);
        getRootPane().getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private void characterOrPairStepped(int direction) {
        if (mode == ViewMode.TEXT) {
            kerningPairStepped(direction);
        } else {
            characterStepped(direction);
        }
    }

    // Modes

    private GlyphCanvas canvas() {
        return mode == ViewMode.GLYPH ? glyphCanvas : textCanvas;
    }

    private void setMode(ViewMode mode) {
        if (this.mode != mode) {
            this.mode = mode;
            if (mode == ViewMode.TEXT && glyphFont != font) {
                showGlyphFont(font, previousSelection);
            }
            showMode();
            requestRender();
        }
        if (mode == ViewMode.TEXT) {
            textInput.focus();
        } else {
            glyphCanvas.requestFocusInWindow();
        }
    }

    private void showMode() {
        modeButtons.get(mode).setSelected(true);
        controls.setMode(mode);
        showPalettes();
        textInput.setVisible(mode == ViewMode.TEXT);
        measurements.setVisible(mode == ViewMode.TEXT);
        canvasCards.show(canvases, mode.name());
        viewChanged();
        hoverChanged();
    }

    // Fonts

    /** Opens the file, or a common installed font if it is null. */
    void openInitialFont(Path file) {
        if (file != null) {
            openFont(file);
            return;
        }
        showStatus("Looking for installed fonts…", Theme.MUTED, Theme.PANEL);
        fontTask.submit(
                () -> InstalledFonts.preferred(listInstalledFonts()),
                preferred -> preferred.ifPresentOrElse(this::openFont,
                        () -> showStatus("No installed fonts found", Theme.MUTED, Theme.PANEL)),
                e -> showFontError("Cannot list installed fonts", e));
    }

    private void openFont(Path file) {
        faces.setEnabled(false);
        showStatus("Opening " + file.getFileName() + "…", Theme.MUTED, Theme.PANEL);
        fontTask.submit(
                () -> ViewerFont.open(file),
                this::fontOpened,
                e -> showFontError("Cannot open " + file.getFileName(), e));
    }

    private void openFace(int index) {
        ViewerFile file = font.file();
        faces.setEnabled(false);
        showStatus("Opening face " + (index + 1) + "…", Theme.MUTED, Theme.PANEL);
        fontTask.submit(
                () -> file.openFace(index),
                this::fontOpened,
                e -> showFontError("Cannot open face " + (index + 1), e));
    }

    private void fontOpened(ViewerFont opened) {
        // Keep the character to make it easy to compare fonts. A glyph ID means nothing in another font.
        GlyphSelection next = glyphFont == null || !opened.hasCharacters() || selection.codePoint().isEmpty()
                ? opened.initialSelection()
                : opened.selectCharacter(selection.codePoint().getAsInt(), selection.variation()
                        .map(variation -> OptionalInt.of(variation.selector())).orElseGet(OptionalInt::empty));
        if (font == null || font.file() != opened.file()) {
            List<String> labels = opened.file().faceLabels();
            faces.setModel(new DefaultComboBoxModel<>(labels.toArray(String[]::new)));
        }
        font = opened;
        controls.resetPalette();
        // Neither canvas should allow inspection of the previous face while the new one renders.
        clearText("Rendering…");
        restoreFaceSelection();
        showGlyphFont(opened, next);
        requestRender();
    }

    /** Changes the font of the single glyph, either to the primary one or to the fallback of a line. */
    private void showGlyphFont(ViewerFont glyphFont, GlyphSelection selection) {
        if (this.glyphFont != glyphFont) {
            glyphCanvas.clear("Rendering…");
        }
        this.glyphFont = glyphFont;
        this.selection = selection;
        controls.showSelection(glyphFont, selection);
        showPalettes();

        // The header always describes the font that the controls refer to. A line itself belongs to the primary one.
        boolean isFallback = glyphFont != font;
        fontName.setText(glyphFont.name());
        fontDetails.setText(String.format(Locale.US, "%s%s  ·  %,d glyphs  ·  %,d units per em",
                isFallback ? "Fallback font of the line  ·  " : "",
                glyphFont.path().getFileName(), glyphFont.numGlyphs(), glyphFont.unitsPerEm()));
        fontDetails.setToolTipText(glyphFont.path().toString());
        faces.setVisible(!isFallback && !font.file().faceLabels().isEmpty());
        setTitle(glyphFont.path().getFileName() + " – Glyph Viewer");
    }

    /** Offers the palettes of all fonts that the current mode shows. */
    private void showPalettes() {
        if (font == null) {
            controls.showPalettes(0, 0);
        } else if (mode == ViewMode.TEXT) {
            controls.showPalettes(font.paletteCount(), fallback == null ? 0 : fallback.paletteCount());
        } else if (glyphFont == font) {
            controls.showPalettes(font.paletteCount(), 0);
        } else {
            controls.showPalettes(0, glyphFont.paletteCount());
        }
    }

    private void restoreFaceSelection() {
        faces.setEnabled(false);
        if (faces.getItemCount() > 0) {
            faces.setSelectedIndex(font.faceIndex());
        }
        faces.setEnabled(true);
    }

    private void showFontError(String message, Throwable cause) {
        restoreFaceSelection();
        showStatus(message + ": " + describe(cause), Theme.ERROR, Theme.ERROR_BACKGROUND);
    }

    private static String describe(Throwable cause) {
        return switch (cause) {
            case NoSuchFileException _ -> "the file does not exist";
            case AccessDeniedException _ -> "access is denied";
            case OutOfMemoryError _ -> "the file is too large";
            default -> cause.getMessage() == null ? cause.toString() : cause.getMessage();
        };
    }

    private void openFontFile() {
        chooseFile("Open font").ifPresent(this::openFont);
    }

    private Optional<Path> chooseFile(String title) {
        JFileChooser chooser = new JFileChooser(directory == null ? null : directory.toFile());
        chooser.setDialogTitle(title);
        chooser.setAcceptAllFileFilterUsed(true);
        chooser.setFileFilter(new FileNameExtensionFilter(
                "Font files (*.ttf, *.ttc, *.otf, *.otc)", "ttf", "ttc", "otf", "otc"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return Optional.empty();
        }
        File file = chooser.getSelectedFile();
        directory = file.toPath().toAbsolutePath().getParent();
        return Optional.of(file.toPath());
    }

    private void openInstalledFont() {
        fontTask.submit(ViewerFrame::listInstalledFonts, fonts -> {
            restoreFaceSelection();
            chooseInstalledFont(fonts, font).ifPresent(this::openFont);
        }, e -> showFontError("Cannot list installed fonts", e));
    }

    /**
     * Lets the user choose one of the installed fonts.
     *
     * @param current font to select first, or null
     */
    private Optional<Path> chooseInstalledFont(List<Path> fonts, ViewerFont current) {
        if (fonts.isEmpty()) {
            showStatus("No installed fonts found", Theme.WARNING, Theme.WARNING_BACKGROUND);
            return Optional.empty();
        }
        return InstalledFontsDialog.choose(this, fonts, current == null ? null : current.path());
    }

    private static List<Path> listInstalledFonts() {
        return InstalledFonts.list(InstalledFonts.directories(System::getenv));
    }

    // Fallback font

    @Override
    public void installedFallbackRequested() {
        // A separate task, because it must not replace a font that is still waiting to be opened.
        fallbackListTask.submit(
                ViewerFrame::listInstalledFonts,
                fonts -> chooseInstalledFont(fonts, fallback).ifPresent(this::openFallback),
                e -> showStatus("Cannot list installed fonts: " + describe(e), Theme.ERROR, Theme.ERROR_BACKGROUND));
    }

    @Override
    public void fallbackFileRequested() {
        chooseFile("Open fallback font").ifPresent(this::openFallback);
    }

    /** Opens a fallback font in the background. The previous one stays in use until then, or if this fails. */
    private void openFallback(Path file) {
        int request = ++fallbackRequest;
        controls.showFallbackOpening(file.getFileName().toString());
        fallbackTask.submit(() -> ViewerFont.openFallback(file), opened -> {
            if (request == fallbackRequest) {
                setFallback(opened);
            }
        }, e -> {
            if (request == fallbackRequest) {
                controls.showFallback(Optional.ofNullable(fallback));
                showStatus("Cannot use " + file.getFileName() + " as a fallback: " + describe(e),
                        Theme.ERROR, Theme.ERROR_BACKGROUND);
            }
        });
    }

    @Override
    public void fallbackCleared() {
        fallbackRequest++; // ignores a font that is still being opened
        setFallback(null);
    }

    private void setFallback(ViewerFont fallback) {
        this.fallback = fallback;
        controls.showFallback(Optional.ofNullable(fallback));
        controls.resetFallbackPalette();
        showPalettes();
        if (mode == ViewMode.TEXT) { // A single glyph does not depend on the fallback.
            requestRender();
        }
    }

    // Selection

    @Override
    public void characterEntered(String text) {
        enter(() -> {
            GlyphInput.Input input = GlyphInput.parseCharacter(text);
            select(glyphFont.selectCharacter(input.codePoint(), input.selector()));
        });
    }

    @Override
    public void glyphIdEntered(String text) {
        enter(() -> select(glyphFont.selectGlyph(GlyphInput.parseGlyphId(text, glyphFont.numGlyphs()))));
    }

    private void enter(Runnable selection) {
        try {
            selection.run();
        } catch (IllegalArgumentException e) {
            controls.showInputError(e.getMessage());
        }
    }

    @Override
    public void characterStepped(int direction) {
        if (font == null || mode != ViewMode.GLYPH) {
            return;
        }
        int current = selection.codePoint().orElse(direction < 0 ? 0 : -1);
        OptionalInt next = glyphFont.nextCodePoint(current, direction);
        if (next.isPresent()) {
            select(glyphFont.selectCodePoint(next.getAsInt()));
        }
    }

    @Override
    public void glyphStepped(int direction) {
        if (mode == ViewMode.TEXT) {
            lineGlyphStepped(direction);
        } else if (font != null) {
            int next = selection.glyphId() + direction;
            if (next >= 0 && next < glyphFont.numGlyphs()) {
                select(glyphFont.selectGlyph(next));
            }
        }
    }

    @Override
    public void hintingRequested() {
        if (font == null) {
            return;
        }
        if (mode == ViewMode.TEXT) {
            controls.switchTextHinting();
            return;
        }
        if (hintDialog == null) {
            hintDialog = new HintDialog(this, hintTask);
            hintDialog.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    hintDialog = null; // drops everything that it has read
                }
            });
            hintDialog.setLocationRelativeTo(this);
        }
        updateHintDialog(controls.settings());
        hintDialog.setVisible(true);
        hintDialog.toFront();
    }

    /** Shows the single glyph in the dialog if it is open. Its own worker does not delay the canvas. */
    private void updateHintDialog(RenderSettings settings) {
        if (hintDialog != null) {
            hintDialog.show(glyphFont, selection.glyphId(), settings,
                    controls.axisValues(glyphFont).equals(glyphFont.axes().defaults()));
        }
    }

    private void select(GlyphSelection selection) {
        this.selection = selection;
        controls.showSelection(glyphFont, selection);
        requestRender();
    }

    // Selection in the line

    private void lineGlyphStepped(int direction) {
        if (textRender != null && !textRender.glyphs().isEmpty()) {
            int count = textRender.glyphs().size();
            // Without a selection start at the closer end.
            int next = selectedInLine().orElse(direction < 0 ? count : -1) + direction;
            if (next >= 0 && next < count) {
                selectInLine(OptionalInt.of(next));
            }
        }
    }

    private void selectInLine(OptionalInt index) {
        lineGlyph = index.isEmpty() ? null : textRender.selectionAt(index.getAsInt());
        pairPartner = null;
        showTextScene();
    }

    /**
     * Returns the kerning pair to show. It always includes the selected glyph. After a change of the kerning or the
     * font, the same pair is shown again if it still exists, which makes it easy to compare the sources.
     */
    private Optional<KerningPair> selectedPair() {
        OptionalInt selected = selectedInLine();
        if (selected.isEmpty()) {
            return Optional.empty();
        }
        int glyph = selected.getAsInt();
        OptionalInt partner = pairPartner == null ? OptionalInt.empty() : textRender.find(pairPartner);
        return partner.isEmpty() ? textRender.pairOf(glyph)
                : textRender.pair(glyph, partner.getAsInt()).or(() -> textRender.pairOf(glyph));
    }

    @Override
    public void kerningPairStepped(int direction) {
        if (textRender != null) {
            textRender.nextAdjustedPair(selectedPair(), direction).ifPresent(pair -> {
                lineGlyph = textRender.selectionAt(pair.left());
                pairPartner = textRender.selectionAt(pair.right());
                showTextScene();
            });
        }
    }

    @Override
    public void kerningPairZoomed() {
        selectedPair().ifPresent(pair -> textCanvas.showArea(textRender.areaOf(pair)));
    }

    private OptionalInt selectedInLine() {
        return textRender == null || lineGlyph == null ? OptionalInt.empty() : textRender.find(lineGlyph);
    }

    @Override
    public void clicked(double x, double y) {
        if (mode == ViewMode.TEXT && textRender != null) {
            selectInLine(textRender.glyphAt(x, y));
        }
    }

    @Override
    public void lineGlyphOpened() {
        OptionalInt selected = selectedInLine();
        if (selected.isPresent()) {
            PlacedGlyph glyph = textRender.glyphs().get(selected.getAsInt());
            previousSelection = selection;
            // The line knows its own fallback, even if another one has been chosen since.
            ViewerFont source = textRender.fontOf(glyph, font);
            showGlyphFont(source, source.select(glyph.glyph()));
            setMode(ViewMode.GLYPH);
        }
    }

    // Rendering

    private void textChanged() {
        controls.showSegmentColors(textInput.isSplit());
        if (mode == ViewMode.TEXT) {
            requestRender();
        }
    }

    @Override
    public void settingsChanged() {
        if (controls != null) {
            requestRender();
        }
    }

    @Override
    public void foregroundRequested() {
        Color chosen = JColorChooser.showDialog(this, "Foreground color", controls.inkColor(), false);
        if (chosen != null) {
            controls.setInkColor(chosen);
        }
    }

    @Override
    public void segmentColorRequested(int index) {
        Color chosen = JColorChooser.showDialog(
                this, "Color of segment " + (index + 1), controls.segmentColor(index), false);
        if (chosen != null) {
            controls.setSegmentColor(index, chosen);
        }
    }

    @Override
    public void overlaysChanged() {
        if (controls != null) {
            glyphCanvas.setOverlays(controls.visibleOverlays());
            textCanvas.setOverlays(controls.visibleOverlays());
            if (textRender != null) {
                showTextScene(); // The background is a part of the scene.
            }
        }
    }

    private void requestRender() {
        if (font == null) {
            return;
        }
        RenderSettings settings = controls.settings();
        if (mode == ViewMode.GLYPH || settings.hinting() == TextHinting.OFF) { // Otherwise, only the line can tell.
            controls.showOrigins(settings, settings.position());
        }
        updateHintDialog(settings);
        switch (mode) {
            case GLYPH -> requestGlyph(settings);
            case TEXT -> requestText(settings);
        }
    }

    private void requestGlyph(RenderSettings settings) {
        ViewerFont font = glyphFont;
        GlyphSelection selection = this.selection;
        List<Double> axisValues = controls.axisValues(font);
        RenderSettings glyphSettings = font == this.font
                ? settings : settings.withColoring(settings.coloring().forFallback());
        Set<FontFace.Key> openFonts = openFonts();
        submitRender(
                () -> glyphFont == font && this.selection == selection,
                () -> {
                    RenderCache cache = renderCache.forFonts(openFonts);
                    return font.render(selection, axisValues, glyphSettings, cache.masks(), cache.outlines());
                },
                render -> showRender(render, selection),
                e -> showGlyphError(e, selection));
    }

    private void requestText(RenderSettings settings) {
        ViewerFont font = this.font;
        List<String> segments = textInput.segments();
        ViewerFont fallback = this.fallback;
        FontDesign design = new FontDesign(font, controls.axisValues(font));
        Optional<FontDesign> fallbackDesign = Optional.ofNullable(fallback)
                .map(other -> new FontDesign(other, controls.axisValues(other)));
        Set<FontFace.Key> openFonts = openFonts();
        submitRender(
                () -> this.font == font && this.fallback == fallback,
                // A boundary within a character is reported like any other text that cannot be shown.
                () -> renderCache.forFonts(openFonts).line(
                        design, fallbackDesign, new SegmentedText(segments), settings),
                this::showText, this::showTextError);
    }

    /** Returns the fonts whose cached data can still be useful. The single glyph can be from an earlier fallback. */
    private Set<FontFace.Key> openFonts() {
        return Stream.of(font, fallback, glyphFont).filter(Objects::nonNull).map(open -> open.face().key())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Renders in the background. Results for earlier parameters are shown while newer ones are on the way, but not
     * those for another font or mode.
     *
     * @param isCurrent tells whether the fonts are still the same
     */
    private <T> void submitRender(
            BooleanSupplier isCurrent, Callable<T> task, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        ViewMode mode = this.mode;
        renderTask.submit(() -> this.mode == mode && isCurrent.getAsBoolean(), task, onSuccess, onFailure);
    }

    private void showText(TextRender render) {
        textRender = render;
        if (selectedInLine().isEmpty()) {
            lineGlyph = null;
            pairPartner = null;
        }
        showTextScene();
        measurements.show(render);
        controls.showOrigins(render.settings(), render.origin());
        Optional<String> missing = FallbackText.missing(render);
        Optional<String> unhinted = HintingText.warning(render);
        if (render.problem().isPresent()) {
            showStatus(render.problem().get(), Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else if (missing.isPresent()) {
            showStatus(missing.get() + unhinted.map(text -> "  ·  " + text).orElse(""),
                    Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else if (unhinted.isPresent()) {
            showStatus(unhinted.get(), Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else if (render.glyphs().isEmpty()) {
            showStatus("The line is empty. Type some text above.", Theme.MUTED, Theme.PANEL);
        } else {
            showStatus(count(render.glyphs().size(), "glyph")
                    + (render.ink().isEmpty() ? "  ·  nothing to draw" : FallbackText.used(render)
                            .map(used -> "  ·  " + used).orElse("  ·  all characters are in this font"))
                    + "  ·  line metrics from "
                    + MeasurementBar.source(render.line().line().font().lineMetrics().source()),
                    Theme.MUTED, Theme.PANEL);
        }
    }

    private void showTextScene() {
        OptionalInt selected = selectedInLine();
        Optional<KerningPair> pair = selectedPair();
        textCanvas.show(new TextScene(textRender, controls.background(), selected, pair));
        controls.showLineGlyph(textRender, selected);
        controls.showKerningPair(textRender, pair);
        if (mode == ViewMode.TEXT) { // The note is about the current mode, unlike the rest.
            controls.showColorNote(ColorText.describe(textRender, selected));
        }
    }

    private void showTextError(Throwable cause) {
        clearText("This text cannot be shown");
        RenderSettings settings = controls.settings();
        controls.showOrigins(settings, settings.position());
        String reason = cause instanceof OutOfMemoryError ? "there is not enough memory" : describe(cause);
        // Unsuitable text is not a defect, unlike a malformed font.
        boolean isInput = cause instanceof IllegalArgumentException;
        showStatus("Cannot lay out the text: " + reason,
                isInput ? Theme.WARNING : Theme.ERROR, isInput ? Theme.WARNING_BACKGROUND : Theme.ERROR_BACKGROUND);
    }

    private void clearText(String message) {
        textRender = null; // The selected glyph can come back with the next line.
        textCanvas.clear(message);
        measurements.show(null);
        controls.showLineGlyph(null, OptionalInt.empty());
        controls.showKerningPair(null, Optional.empty());
        controls.showColorNote(ColorText.EMPTY);
    }

    private void showRender(GlyphRender render, GlyphSelection selection) {
        glyphCanvas.show(render);
        controls.showColorNote(ColorText.describe(render));
        if (render.problem().isPresent()) {
            showStatus(render.problem().get(), Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else if (selection.isMissing()) {
            showStatus(GlyphInput.format(selection.codePoint().getAsInt(), selection.variation())
                    + " is not in this font. Showing .notdef (glyph 0).", Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else {
            showStatus(describe(render), Theme.MUTED, Theme.PANEL);
        }
    }

    private void showGlyphError(Throwable cause, GlyphSelection selection) {
        glyphCanvas.clear("This glyph cannot be shown");
        controls.showColorNote(ColorText.EMPTY);
        showStatus("Cannot read glyph " + selection.glyphId() + ": " + describe(cause),
                Theme.ERROR, Theme.ERROR_BACKGROUND);
    }

    private static String describe(GlyphRender render) {
        GlyphData glyph = render.glyph();
        String shape = render.isColored() ? ColorText.layers(render.color().orElseThrow().layers().size())
                : glyph.outline().contourCount() == 0 ? "no contours"
                : count(glyph.outline().contourCount(), "contour") + "  ·  "
                        + count(glyph.outline().pointCount(), "point");
        return "Glyph " + glyph.glyphId() + (render.isColored() ? "" : "  ·  " + glyph.kind())
                + "  ·  " + shape + "  ·  " + glyph.describeMetrics(render.scale());
    }

    private static String count(int count, String noun) {
        return String.format(Locale.US, "%,d %s", count, count == 1 ? noun : noun + "s");
    }

    private void showStatus(String text, Color color, Color background) {
        status.setText(text);
        status.setToolTipText(text);
        status.setForeground(color);
        status.setBackground(background);
    }

    // View

    @Override
    public void viewChanged() {
        zoom.setText(CanvasPainter.percent(canvas().zoom()));
        fit.setSelected(canvas().isFitting());
    }

    @Override
    public void hoverChanged() {
        var pointer = canvas().pointerPosition();
        if (pointer == null) {
            readout.setText(mode == ViewMode.GLYPH
                    ? "Wheel to zoom  ·  Drag to pan"
                    : "Click to inspect  ·  Wheel to zoom");
            return;
        }
        int x = (int) Math.floor(pointer.getX());
        int y = (int) Math.floor(pointer.getY());
        CanvasContent content = canvas().content();
        String detail = content.describe(pointer.getX(), pointer.getY());
        String full = String.format(Locale.US, "Pixel %d, %d  ·  %s  ·  %s", x, y,
                content.describePixel(x, y, false), detail);
        if (readout.getFontMetrics(readout.getFont()).stringWidth(full) > readout.getWidth()) {
            readout.setText(x + ", " + y + "  ·  " + content.describePixel(x, y, true) + "  ·  " + detail);
        } else {
            readout.setText(full);
        }
    }

    private static Executor worker(String name) {
        return Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name(name).factory());
    }
}
