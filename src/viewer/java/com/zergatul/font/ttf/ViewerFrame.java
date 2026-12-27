package com.zergatul.font.ttf;

import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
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
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Main window. It connects the controls with the canvas, and runs file access and rendering in the background.
 */
final class ViewerFrame extends JFrame implements ControlPanel.Listener, GlyphCanvas.Listener {

    private static final int SIDE_PANEL_WIDTH = 316;
    private static final double ZOOM_STEP = 1.5;

    private final LatestTask fontTask = new LatestTask(worker("font loader"), SwingUtilities::invokeLater);
    private final LatestTask renderTask = new LatestTask(worker("renderer"), SwingUtilities::invokeLater);

    private final JLabel fontName = Theme.label("No font", Theme.TEXT);
    private final JLabel fontDetails = Theme.label(" ", Theme.MUTED);
    private final JComboBox<String> faces = new JComboBox<>();
    private final JLabel status = new JLabel(" ");
    private final JLabel readout = Theme.label(" ", Theme.MUTED);
    private final JLabel zoom = new JLabel("100%", SwingConstants.CENTER);
    private final JToggleButton fit = new JToggleButton("Fit");
    private final GlyphCanvas canvas = new GlyphCanvas(this);
    private ControlPanel controls; // null while it is being created

    private ViewerFont font; // null until one is loaded
    private GlyphSelection selection;
    private GlyphRender render; // null until the selected glyph is rendered, or if it cannot be read
    private Path directory;

    ViewerFrame() {
        super("Glyph Viewer");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        controls = new ControlPanel(this);
        controls.showSelection(null, null);
        canvas.setOverlays(controls.visibleOverlays());
        canvas.clear("Open a font to begin");

        JScrollPane side = new JScrollPane(
                controls, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        side.setBorder(line(0, 1, 0, 0));
        side.setPreferredSize(new Dimension(SIDE_PANEL_WIDTH, 0));
        side.getViewport().setBackground(Theme.PANEL);

        JPanel center = new JPanel(new BorderLayout());
        center.add(status, BorderLayout.PAGE_START);
        center.add(canvas);
        center.add(createViewBar(), BorderLayout.PAGE_END);
        status.setOpaque(true);
        status.setBorder(BorderFactory.createCompoundBorder(
                line(0, 0, 1, 0), BorderFactory.createEmptyBorder(7, 16, 7, 16)));
        showStatus("No glyph selected", Theme.MUTED, Theme.PANEL);

        JPanel content = new JPanel(new BorderLayout());
        content.add(createHeader(), BorderLayout.PAGE_START);
        content.add(center);
        content.add(side, BorderLayout.LINE_END);
        setContentPane(content);
        addShortcuts();

        setMinimumSize(new Dimension(820, 480));
        pack();
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1180, screen.width), Math.min(800, screen.height));
        setLocationRelativeTo(null);
        canvas.requestFocusInWindow();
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
        installed.addActionListener(_ -> chooseInstalledFont());
        JButton open = Theme.describe(new JButton("Open file…"), "Open file", "Open a font or collection (Ctrl+O)");
        open.addActionListener(_ -> chooseFile());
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

    private JPanel createViewBar() {
        JButton zoomOut = Theme.describe(new JButton("−"), "Zoom out", "Zoom out (Ctrl+Minus)");
        zoomOut.addActionListener(_ -> canvas.zoomTo(canvas.zoom() / ZOOM_STEP));
        JButton zoomIn = Theme.describe(new JButton("+"), "Zoom in", "Zoom in (Ctrl+Plus)");
        zoomIn.addActionListener(_ -> canvas.zoomTo(canvas.zoom() * ZOOM_STEP));
        Theme.describe(fit, "Fit", "Fit the glyph and keep it fitted (Ctrl+0 or double-click)");
        fit.addActionListener(_ -> canvas.fit());
        JButton actualSize = Theme.describe(new JButton("1:1"), "Actual size", "Show at 100% (Ctrl+1)");
        actualSize.addActionListener(_ -> canvas.showActualSize());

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
        addShortcut("ctrl O", this::chooseFile);
        addShortcut("ctrl I", this::chooseInstalledFont);
        addShortcut("alt LEFT", () -> glyphStepped(-1));
        addShortcut("alt RIGHT", () -> glyphStepped(1));
        addShortcut("alt shift LEFT", () -> characterStepped(-1));
        addShortcut("alt shift RIGHT", () -> characterStepped(1));
        addShortcut("ctrl 0", canvas::fit);
        addShortcut("ctrl NUMPAD0", canvas::fit);
        addShortcut("ctrl 1", canvas::showActualSize);
        addShortcut("ctrl NUMPAD1", canvas::showActualSize);
        for (String key : List.of("ctrl EQUALS", "ctrl shift EQUALS", "ctrl PLUS", "ctrl ADD")) {
            addShortcut(key, () -> canvas.zoomTo(canvas.zoom() * ZOOM_STEP));
        }
        for (String key : List.of("ctrl MINUS", "ctrl SUBTRACT")) {
            addShortcut(key, () -> canvas.zoomTo(canvas.zoom() / ZOOM_STEP));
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
        GlyphSelection next = font == null || !opened.hasCharacters() || selection.codePoint().isEmpty()
                ? opened.initialSelection()
                : opened.selectCodePoint(selection.codePoint().getAsInt());
        if (font == null || font.file() != opened.file()) {
            List<String> labels = opened.file().faceLabels();
            faces.setModel(new DefaultComboBoxModel<>(labels.toArray(String[]::new)));
            faces.setVisible(!labels.isEmpty());
        }
        font = opened;
        restoreFaceSelection();
        fontName.setText(font.name());
        fontDetails.setText(String.format(Locale.US, "%s  ·  %,d glyphs  ·  %,d units per em",
                font.path().getFileName(), font.numGlyphs(), font.unitsPerEm()));
        fontDetails.setToolTipText(font.path().toString());
        setTitle(font.path().getFileName() + " – Glyph Viewer");
        select(next);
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

    private void chooseFile() {
        JFileChooser chooser = new JFileChooser(directory == null ? null : directory.toFile());
        chooser.setDialogTitle("Open font");
        chooser.setAcceptAllFileFilterUsed(true);
        chooser.setFileFilter(new FileNameExtensionFilter(
                "Font files (*.ttf, *.ttc, *.otf, *.otc)", "ttf", "ttc", "otf", "otc"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            directory = file.toPath().toAbsolutePath().getParent();
            openFont(file.toPath());
        }
    }

    private void chooseInstalledFont() {
        fontTask.submit(ViewerFrame::listInstalledFonts, fonts -> {
            restoreFaceSelection();
            if (fonts.isEmpty()) {
                showStatus("No installed fonts found", Theme.WARNING, Theme.WARNING_BACKGROUND);
                return;
            }
            InstalledFontsDialog.choose(this, fonts, font == null ? null : font.path()).ifPresent(this::openFont);
        }, e -> showFontError("Cannot list installed fonts", e));
    }

    private static List<Path> listInstalledFonts() {
        return InstalledFonts.list(InstalledFonts.directories(System::getenv));
    }

    // Selection

    @Override
    public void characterEntered(String text) {
        enter(() -> select(font.selectCodePoint(GlyphInput.parseCodePoint(text))));
    }

    @Override
    public void glyphIdEntered(String text) {
        enter(() -> select(font.selectGlyph(GlyphInput.parseGlyphId(text, font.numGlyphs()))));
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
        if (font == null) {
            return;
        }
        int current = selection.codePoint().orElse(direction < 0 ? 0 : -1);
        OptionalInt next = font.nextCodePoint(current, direction);
        if (next.isPresent()) {
            select(font.selectCodePoint(next.getAsInt()));
        }
    }

    @Override
    public void glyphStepped(int direction) {
        if (font != null) {
            int next = selection.glyphId() + direction;
            if (next >= 0 && next < font.numGlyphs()) {
                select(font.selectGlyph(next));
            }
        }
    }

    private void select(GlyphSelection selection) {
        this.selection = selection;
        controls.showSelection(font, selection);
        requestRender();
    }

    // Rendering

    @Override
    public void settingsChanged() {
        if (controls != null && font != null) {
            requestRender();
        }
    }

    @Override
    public void overlaysChanged() {
        if (controls != null) {
            canvas.setOverlays(controls.visibleOverlays());
        }
    }

    private void requestRender() {
        ViewerFont font = this.font;
        GlyphSelection selection = this.selection;
        RenderSettings settings = controls.settings();
        controls.showOrigins(settings);
        renderTask.submit(
                () -> GlyphRender.create(font.glyph(selection.glyphId()), font.unitsPerEm(), settings),
                render -> showRender(render, selection),
                e -> showGlyphError(e, selection));
    }

    private void showRender(GlyphRender render, GlyphSelection selection) {
        this.render = render;
        canvas.show(render);
        if (render.problem().isPresent()) {
            showStatus(render.problem().get(), Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else if (selection.isMissing()) {
            showStatus(GlyphInput.format(selection.codePoint().getAsInt())
                    + " is not in this font. Showing .notdef (glyph 0).", Theme.WARNING, Theme.WARNING_BACKGROUND);
        } else {
            showStatus(describe(render), Theme.MUTED, Theme.PANEL);
        }
    }

    private void showGlyphError(Throwable cause, GlyphSelection selection) {
        render = null;
        canvas.clear("This glyph cannot be shown");
        showStatus("Cannot read glyph " + selection.glyphId() + ": " + describe(cause),
                Theme.ERROR, Theme.ERROR_BACKGROUND);
    }

    private static String describe(GlyphRender render) {
        GlyphData glyph = render.glyph();
        String shape = glyph.outline().contourCount() == 0
                ? "no contours"
                : count(glyph.outline().contourCount(), "contour") + "  ·  "
                        + count(glyph.outline().pointCount(), "point");
        String advance = glyph.metrics()
                .map(metrics -> String.format(Locale.US, "advance %,d units (%.2f px)",
                        metrics.advanceWidth(), metrics.advanceWidth() * render.scale()))
                .orElse("no supported metrics");
        return "Glyph " + glyph.glyphId() + "  ·  " + glyph.kind() + "  ·  " + shape + "  ·  " + advance;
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
        zoom.setText(GlyphPainter.percent(canvas.zoom()));
        fit.setSelected(canvas.isFitting());
    }

    @Override
    public void hoverChanged() {
        var pointer = canvas.pointerPosition();
        if (pointer == null || render == null) {
            readout.setText("Wheel to zoom  ·  Drag to pan  ·  Hover for coverage");
            return;
        }
        int x = (int) Math.floor(pointer.getX());
        int y = (int) Math.floor(pointer.getY());
        OptionalInt coverage = render.coverageAt(x, y);
        String coverageText = coverage.isEmpty()
                ? "not rendered"
                : String.format(Locale.US, "%d/255 (%.1f%%)",
                        coverage.getAsInt(), coverage.getAsInt() / 2.55);
        readout.setText(String.format(Locale.US, "Pixel %d, %d  ·  %s  ·  units %.0f, %.0f",
                x, y, coverageText,
                (pointer.getX() - render.originX()) / render.scale(),
                (render.originY() - pointer.getY()) / render.scale()));
    }

    private static Executor worker(String name) {
        return Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name(name).factory());
    }
}
