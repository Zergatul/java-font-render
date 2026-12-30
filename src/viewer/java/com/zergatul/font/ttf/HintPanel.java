package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInspector.Inspection;
import com.zergatul.font.ttf.HintInspector.Pixels;
import com.zergatul.font.ttf.HintInspector.Subject;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Everything in the {@link HintDialog}: the options, the four images of a {@link HintComparison} and the instructions.
 * All work runs in the background. The last images stay until the next ones of the same glyph are ready.
 */
final class HintPanel extends JPanel {

    static final int JAVA_INTERPRETER = 35;
    private static final Integer[] INTERPRETER_VERSIONS = { 40, JAVA_INTERPRETER };
    private static final int BUSY_DELAY = 250; // milliseconds, so that quick changes do not flicker

    private final LatestTask task;
    private final HintInspector inspector; // only used by the tasks
    private final JLabel title = Theme.label(" ", Theme.TEXT);
    private final JLabel busy = Theme.label(" ", Theme.MUTED);
    private final Timer busyTimer = new Timer(BUSY_DELAY, _ -> busy.setText("Rendering…"));
    private final JTextArea notes = ControlPanel.note(2);
    private final SliderSpinner samples = SliderSpinner.ofIntegers("Java samples",
            "Sample rows and columns in each pixel of the Java images, except for the hinted one if it is monochrome."
                    + " 1 is closest to monochrome FreeType, and high numbers to grayscale.",
            1, ReferenceSupersamplingRasterizer.MAX_SAMPLES_PER_AXIS,
            ReferenceSupersamplingRasterizer.MAX_SAMPLES_PER_AXIS, this::optionsChanged);
    private final JCheckBox monochrome = Theme.describe(new JCheckBox("Java monochrome"), "Java monochrome",
            "Draw the hinted Java image with one bit per pixel by the rule of FreeType. "
                    + "The number of samples is kept and still applies to the unhinted image.");
    private final JCheckBox dropOutControl = Theme.describe(new JCheckBox("Drop-out control", true),
            "Drop-out control", "Preserve thin strokes in the monochrome Java image as the font requests with SCANCTRL "
                    + "and SCANTYPE. The text below the image tells which rule applies and how many pixels it adds. "
                    + "This option does not change the FreeType images.");
    private final JComboBox<Integer> interpreter = new JComboBox<>(INTERPRETER_VERSIONS);
    private final ComparisonView comparison = new ComparisonView();
    private final JTabbedPane tabs = new JTabbedPane();
    private final Map<JTextArea, Function<HintReport, String>> texts = new LinkedHashMap<>();
    private Subject subject; // null until a glyph is shown
    private boolean closed;
    private String positionNote = "";
    private String comparisonNote = "";

    /**
     * @param task       runs everything that takes time
     * @param rasterizer finds the renderer to compare with, see {@link HintInspector}
     */
    HintPanel(LatestTask task, Supplier<Optional<HintedRasterizer>> rasterizer) {
        super(new BorderLayout(0, 10));
        this.task = task;
        inspector = new HintInspector(rasterizer);
        busyTimer.setRepeats(false);

        title.putClientProperty("html.disable", Boolean.TRUE); // The name comes from the font.
        title.setFont(Theme.font(Font.BOLD, 1.2f));
        JPanel heading = new JPanel(new BorderLayout(12, 0));
        heading.add(title);
        heading.add(busy, BorderLayout.LINE_END);

        samples.setPreferredSize(new Dimension(190, samples.getPreferredSize().height));
        interpreter.setRenderer(new InterpreterRenderer());
        Theme.describe(interpreter, "FreeType interpreter", "Version 40 ignores most horizontal hints in grayscale. "
                + "Version 35 uses traditional grid fitting, as this library always does.");
        interpreter.addActionListener(_ -> optionsChanged());
        monochrome.addActionListener(_ -> {
            dropOutControl.setEnabled(monochrome.isSelected());
            optionsChanged();
        });
        dropOutControl.setEnabled(false);
        dropOutControl.addActionListener(_ -> optionsChanged());
        JPanel options = new JPanel(new WrapLayout(22, 6));
        options.add(row(new JLabel("Java samples"), samples));
        options.add(monochrome);
        options.add(dropOutControl);
        options.add(outlineOption("Unhinted outline", "Draw the outline of the font over every image",
                ComparisonView.UNHINTED, true, comparison::setUnhintedVisible));
        options.add(outlineOption("Hinted outline",
                "Draw the outline after hinting by this library, with interpreter 35, over every image",
                ComparisonView.HINTED, false, comparison::setHintedVisible));
        options.add(row(new JLabel("FreeType interpreter"), interpreter));

        JPanel header = new JPanel(new StackLayout(8));
        header.add(heading);
        header.add(options);
        header.add(notes);

        addTab("Overview", HintReport::overview);
        addTab("Glyph", HintReport::glyph);
        addTab("prep", HintReport::prep);
        addTab("fpgm", HintReport::fpgm);
        addTab("cvt", HintReport::cvt);
        comparison.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, comparison, tabs);
        split.setBorder(null);
        split.setResizeWeight(0.7);
        setBorder(BorderFactory.createEmptyBorder(12, 14, 14, 14));
        add(header, BorderLayout.PAGE_START);
        add(split);
    }

    private static JPanel row(Component first, Component second) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.add(first, BorderLayout.LINE_START);
        row.add(second);
        return row;
    }

    private static JPanel outlineOption(
            String text, String tooltip, Color color, boolean isDashed, Consumer<Boolean> listener) {
        JCheckBox checkBox = Theme.describe(new JCheckBox(text, true), text, tooltip);
        checkBox.addActionListener(_ -> listener.accept(checkBox.isSelected()));
        return row(new JLabel(ComparisonView.lineSample(color, isDashed)), checkBox);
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
     * @param settings          of the main window. Only the size matters, and at first the samples. The panel has its
     *                          own number of samples from then on.
     * @param isDefaultInstance whether the main window shows the default instance as well
     */
    void show(ViewerFont font, int glyphId, RenderSettings settings, boolean isDefaultInstance) {
        GlyphPosition position = settings.position();
        positionNote = (isDefaultInstance ? "" : "  The axes selected in the main window are not used.")
                + (position.fractionX() == 0 && position.fractionY() == 0 ? ""
                : "  The offset selected in the main window is not used.");
        showNotes();
        if (subject == null) {
            samples.setValue(settings.samplesPerAxis());
        }
        inspect(new Subject(font, glyphId, settings.pixelsPerEm(), samples.intValue(),
                hintedPixels(), interpreterVersion()));
    }

    /** Ignores the result of the current task and does not start another one. */
    void close() {
        closed = true;
        busyTimer.stop();
    }

    private void optionsChanged() {
        if (subject != null) {
            inspect(new Subject(subject.font(), subject.glyphId(), subject.pixelsPerEm(),
                    samples.intValue(), hintedPixels(), interpreterVersion()));
        }
    }

    private void inspect(Subject next) {
        if (closed || next.equals(subject)) {
            return;
        }
        if (subject == null || !subject.isSameGlyph(next)) {
            showComparison(null);
            texts.keySet().forEach(area -> area.setEnabled(false));
        }
        subject = next;
        title.setText("Glyph " + next.glyphId() + " of " + next.font().name() + " at "
                + next.pixelsPerEm() + " pixels per em");
        if (!busyTimer.isRunning()) {
            busyTimer.start(); // Dragging a slider must not postpone it.
        }
        task.submit(
                () -> !closed && subject == next,
                () -> inspector.inspect(next),
                this::showInspection,
                e -> {
                    showComparison(null); // They would belong to other settings.
                    showText(_ -> "Cannot inspect the glyph: "
                            + (e instanceof OutOfMemoryError ? "there is not enough memory" : e));
                });
    }

    private Pixels hintedPixels() {
        return !monochrome.isSelected() ? Pixels.SAMPLES
                : dropOutControl.isSelected() ? Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL : Pixels.MONOCHROME;
    }

    private int interpreterVersion() {
        return (Integer) interpreter.getSelectedItem();
    }

    private void showInspection(Inspection inspection) {
        showComparison(inspection.comparison());
        showText(text -> text.apply(inspection.report()));
    }

    private void showComparison(ComparisonView.Content content) {
        comparison.show(content);
        comparisonNote = content == null ? "" : content.comparison().note();
        showNotes();
    }

    private void showText(Function<Function<HintReport, String>, String> content) {
        busyTimer.stop();
        busy.setText(" ");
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
        notes.setText("Default instance, whole-pixel origin, no color layers. The orange outline shows Java hinting "
                + "even over FreeType images."
                + positionNote + (comparisonNote.isEmpty() ? "" : "\n" + comparisonNote));
    }

    /**
     * Puts components below each other. Each one gets the whole width before it is asked for its height, which depends
     * on the width if the content wraps.
     */
    private record StackLayout(int gap) implements LayoutManager {

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int width = 0;
            int height = 0;
            for (Component component : parent.getComponents()) {
                if (parent.getWidth() > 0) {
                    component.setSize(parent.getWidth(), component.getHeight());
                }
                Dimension size = component.getPreferredSize();
                width = Math.max(width, size.width);
                height += size.height + (height == 0 ? 0 : gap);
            }
            return new Dimension(width, height);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(Container parent) {
            int y = 0;
            for (Component component : parent.getComponents()) {
                component.setSize(parent.getWidth(), component.getHeight());
                int height = component.getPreferredSize().height;
                component.setBounds(0, y, parent.getWidth(), height);
                y += height + gap;
            }
        }

        @Override
        public void addLayoutComponent(String name, Component component) {}

        @Override
        public void removeLayoutComponent(Component component) {}
    }

    private static final class InterpreterRenderer extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focused) {
            String text = value.equals(JAVA_INTERPRETER) ? value + " (same as Java)" : value + " (default)";
            return super.getListCellRendererComponent(list, text, index, selected, focused);
        }
    }
}
