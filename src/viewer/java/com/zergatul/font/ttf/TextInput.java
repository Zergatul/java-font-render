package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.PlainDocument;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.Insets;
import java.util.List;
import java.util.Locale;

/**
 * Field for the line of text. The text stays the same until the user edits it. It can be divided into segments by a
 * separator, which is not a part of the text then.
 */
final class TextInput extends JPanel {

    /** Has overhangs on both sides in most fonts, an accent and several descenders. */
    static final String SAMPLE = "jazzy Ångström golf";

    /** Has the same ligatures with and without boundaries within them, and the same kerning pair. */
    static final String SEGMENT_SAMPLE = "fi f|i  office of|fice  AV A|V";

    static final char SEPARATOR = '|';

    private final JTextField field = new JTextField(new LimitedDocument(), SAMPLE, 10);
    private final JCheckBox split = new JCheckBox("Split at " + SEPARATOR);
    private final JLabel limit = Theme.label(
            String.format(Locale.US, "Limited to %,d characters", TextRender.MAX_LENGTH), Theme.WARNING);

    TextInput(Runnable onChange) {
        super(new BorderLayout(10, 0));
        setBackground(Theme.PAPER);
        Theme.describe(field, "Text", "Line of text to lay out. Line breaks become spaces.");
        // Swing binds Ctrl+H to Backspace. Let the window handle it even while the user is typing.
        field.getInputMap().put(KeyStroke.getKeyStroke("ctrl H"), "none");
        field.setFont(Theme.font(Font.PLAIN, 1.25f));
        field.setMargin(new Insets(3, 5, 3, 5));
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // Attributes do not affect plain text.
            }

            private void changed() {
                limit.setVisible(isFull());
                onChange.run();
            }
        });
        limit.setVisible(false);

        JButton sample = Theme.describe(new JButton("Sample"), "Sample text", "Go back to the initial text");
        sample.setMargin(new Insets(2, 8, 2, 8));
        sample.addActionListener(_ -> {
            field.setText(sample());
            focus();
        });
        Theme.describe(split, "Split into segments", "Divide the text at each " + SEPARATOR + ", which is not shown"
                + " then. Every segment has its own color, and no ligature crosses a boundary");
        split.setOpaque(false);
        split.setForeground(Theme.TEXT);
        split.addActionListener(_ -> {
            if (text().equals(split.isSelected() ? SAMPLE : SEGMENT_SAMPLE)) {
                field.setText(sample());
            }
            onChange.run();
        });
        JPanel buttons = new JPanel(new BorderLayout(10, 0));
        buttons.setOpaque(false);
        buttons.add(split);
        buttons.add(sample, BorderLayout.LINE_END);
        JPanel trailing = new JPanel(new BorderLayout(10, 0));
        trailing.setOpaque(false);
        trailing.add(limit);
        trailing.add(buttons, BorderLayout.LINE_END);

        JLabel label = Theme.label("Text", Theme.TEXT);
        label.setLabelFor(field);
        add(label, BorderLayout.LINE_START);
        add(field);
        add(trailing, BorderLayout.LINE_END);
        setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 12));
    }

    /** Returns the text of the field, including any separators. */
    String text() {
        return field.getText();
    }

    /** Tells whether the separator divides the text. Otherwise, it is a character like any other. */
    boolean isSplit() {
        return split.isSelected();
    }

    /** Returns the parts between the separators, some of which can be empty, or the whole text if it is not split. */
    List<String> segments() {
        return isSplit() ? List.of(text().split("\\" + SEPARATOR, -1)) : List.of(text());
    }

    private String sample() {
        return isSplit() ? SEGMENT_SAMPLE : SAMPLE;
    }

    void setText(String text) {
        field.setText(text);
    }

    void focus() {
        field.requestFocusInWindow();
    }

    /** Tells whether the text has reached the limit, or stops just before it to keep a surrogate pair together. */
    boolean isFull() {
        return field.getDocument().getLength() >= TextRender.MAX_LENGTH - 1;
    }

    /** Cuts off inserted text that would exceed the limit. A huge document would freeze the field itself. */
    private static final class LimitedDocument extends PlainDocument {

        @Override
        public void insertString(int offset, String text, AttributeSet attributes) throws BadLocationException {
            if (text == null) {
                return;
            }
            int remaining = TextRender.MAX_LENGTH - getLength();
            // A pasted CRLF takes two code units per resulting space. Bound the work before normalizing it.
            text = text.substring(0, Math.min(text.length(), 2 * remaining)).replaceAll("\\R", " ");
            int end = Math.min(text.length(), remaining);
            if (end > 0 && end < text.length()
                    && Character.isHighSurrogate(text.charAt(end - 1)) && Character.isLowSurrogate(text.charAt(end))) {
                end--;
            }
            super.insertString(offset, text.substring(0, end), attributes);
        }
    }
}
