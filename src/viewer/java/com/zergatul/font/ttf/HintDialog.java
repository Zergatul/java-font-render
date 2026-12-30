package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Shows the TrueType instructions for a glyph, and compares its unhinted pixels with those of a renderer that executes
 * them. It does not block the main window and follows its glyph and size while it is open.
 */
final class HintDialog extends JDialog {

    /** Everything to show for a glyph. */
    private record Inspection(HintReport report, ComparisonView.Content comparison) {}

    /** Reads and renders glyphs. It is only used by the tasks of the worker. */
    private static final class Inspector {

        private HintReport.FontPart font; // the last one, or null
        private Optional<HintedRasterizer> rasterizer; // null until it is needed

        private Inspection inspect(Subject subject) {
            if (rasterizer == null) {
                rasterizer = HintedRasterizer.find();
            }
            if (font == null || font.font() != subject.font) {
                font = HintReport.readFont(subject.font);
            }
            return new Inspection(HintReport.of(font, subject.glyphId),
                    ComparisonView.Content.of(HintComparison.create(subject.font, subject.glyphId, subject.settings,
                            subject.interpreterVersion, rasterizer)));
        }
    }

    /** What the dialog shows. Changes of other settings do not need another inspection. */
    private record Subject(ViewerFont font, int glyphId, RenderSettings settings, int interpreterVersion) {

        private boolean isSameGlyph(Subject other) {
            return font == other.font && glyphId == other.glyphId;
        }
    }

    private static final Integer[] INTERPRETER_VERSIONS = { 40, 35 };

    private final LatestTask task;
    private final Inspector inspector = new Inspector();
    private final JLabel title = Theme.label(" ", Theme.TEXT);
    private final JTextArea notes = ControlPanel.note(2);
    private final JComboBox<Integer> interpreter = new JComboBox<>(INTERPRETER_VERSIONS);
    private final ComparisonView comparison = new ComparisonView();
    private final JTabbedPane tabs = new JTabbedPane();
    private final Map<JTextArea, Function<HintReport, String>> texts = new LinkedHashMap<>();
    private Subject subject; // null until a glyph is shown
    private String positionNote = "";
    private String comparisonNote = "";

    /** @param task runs everything that takes time */
    HintDialog(Window owner, LatestTask task) {
        super(owner, "Hinting", Dialog.ModalityType.MODELESS);
        this.task = task;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(
                _ -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        title.putClientProperty("html.disable", Boolean.TRUE); // The name comes from the font.
        title.setFont(Theme.font(Font.BOLD, 1.2f));
        Theme.describe(interpreter, "FreeType interpreter", "Version 40 ignores most horizontal hints in grayscale. "
                + "Version 35 uses traditional grid fitting.");
        interpreter.addActionListener(_ -> {
            if (subject != null) {
                inspect(new Subject(subject.font, subject.glyphId, subject.settings, interpreterVersion()));
            }
        });
        JCheckBox outline = Theme.describe(new JCheckBox("Unhinted outline", true), "Unhinted outline",
                "Draw the outline of the font over every image");
        outline.addActionListener(_ -> comparison.setOutlineVisible(outline.isSelected()));
        JPanel options = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        options.add(outline);
        options.add(new JLabel("FreeType interpreter"));
        options.add(interpreter);
        JPanel header = new JPanel(new BorderLayout(8, 4));
        header.add(title);
        header.add(options, BorderLayout.LINE_END);
        header.add(notes, BorderLayout.PAGE_END);

        addTab("Overview", HintReport::overview);
        addTab("Glyph", HintReport::glyph);
        addTab("prep", HintReport::prep);
        addTab("fpgm", HintReport::fpgm);
        addTab("cvt", HintReport::cvt);
        comparison.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, comparison, tabs);
        split.setBorder(null);
        split.setResizeWeight(0.6);
        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 14, 14, 14));
        content.add(header, BorderLayout.PAGE_START);
        content.add(split);
        content.setPreferredSize(new Dimension(940, 720));
        setContentPane(content);
        setMinimumSize(new Dimension(640, 480));
        pack();
    }

    private void addTab(String name, Function<HintReport, String> text) {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        area.setMargin(new Insets(6, 8, 6, 8));
        area.getAccessibleContext().setAccessibleName(name);
        texts.put(area, text);
        tabs.addTab(name, new JScrollPane(area));
    }

    /**
     * Shows another glyph, or the same one with other settings. This returns immediately.
     *
     * @param isDefaultInstance whether the main window shows the default instance as well
     */
    void show(ViewerFont font, int glyphId, RenderSettings settings, boolean isDefaultInstance) {
        GlyphPosition position = settings.position();
        positionNote = (isDefaultInstance ? "" : "  The axes selected in the main window are not used.")
                + (position.fractionX() == 0 && position.fractionY() == 0 ? ""
                : "  The offset selected in the main window is not used.");
        showNotes();
        // Only the size and the samples matter, so moving the glyph does not repeat anything.
        Subject next = new Subject(font, glyphId, new RenderSettings(
                settings.pixelsPerEm(), settings.samplesPerAxis(), 1, 1, 0, 0), interpreterVersion());
        if (!next.equals(subject)) {
            inspect(next);
        }
    }

    private void inspect(Subject next) {
        if (subject == null || !subject.isSameGlyph(next)) {
            comparison.show(null);
            comparisonNote = "";
            showNotes();
            texts.keySet().forEach(area -> area.setEnabled(false));
        }
        subject = next;
        title.setText("Glyph " + next.glyphId + " of " + next.font.name() + " at "
                + next.settings.pixelsPerEm() + " pixels per em");
        task.submit(
                () -> isDisplayable() && subject == next,
                () -> inspector.inspect(next),
                this::showInspection,
                e -> showText(_ -> "Cannot inspect the glyph: "
                        + (e instanceof OutOfMemoryError ? "there is not enough memory" : e)));
    }

    private int interpreterVersion() {
        return (Integer) interpreter.getSelectedItem();
    }

    private void showInspection(Inspection inspection) {
        comparison.show(inspection.comparison);
        comparisonNote = inspection.comparison.comparison().note();
        showNotes();
        showText(text -> text.apply(inspection.report));
    }

    private void showText(Function<Function<HintReport, String>, String> content) {
        texts.forEach((area, text) -> {
            area.setEnabled(true);
            String value = content.apply(text);
            if (!area.getText().equals(value)) { // Otherwise, keep the position.
                area.setText(value);
                area.setCaretPosition(0);
            }
        });
    }

    private void showNotes() {
        notes.setText("Always the default instance with its origin at a whole pixel, without color layers."
                + positionNote + (comparisonNote.isEmpty() ? "" : "\n" + comparisonNote));
    }
}
