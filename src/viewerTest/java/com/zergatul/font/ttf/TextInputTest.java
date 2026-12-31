package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import java.awt.Component;
import java.awt.Container;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextInputTest {

    private int changes;
    private final TextInput input = new TextInput(() -> changes++);

    @Test
    void leavesTheHintingShortcutToTheWindow() {
        JTextField field = Arrays.stream(input.getComponents()).filter(JTextField.class::isInstance)
                .map(JTextField.class::cast).findFirst().orElseThrow();
        assertNull(field.getActionForKeyStroke(KeyStroke.getKeyStroke("ctrl H")));
    }

    @Test
    void startsWithTheSample() {
        assertEquals(TextInput.SAMPLE, input.text());
        assertEquals(0, changes);
    }

    @Test
    void reportsChanges() {
        input.setText("");
        assertEquals("", input.text());
        assertTrue(changes > 0);
    }

    @Test
    void splitsTheTextOnlyOnRequest() {
        input.setText("|a||b");
        assertFalse(input.isSplit());
        assertEquals(List.of("|a||b"), input.segments());
        changes = 0;
        button(input, "Split at |").doClick();
        assertEquals(1, changes);
        assertTrue(input.isSplit());
        assertEquals("|a||b", input.text());
        assertEquals(List.of("", "a", "", "b"), input.segments());
        input.setText("a|");
        assertEquals(List.of("a", ""), input.segments());
        input.setText("");
        assertEquals(List.of(""), input.segments());
    }

    @Test
    void samplesDependOnTheSegments() {
        button(input, "Split at |").doClick();
        assertEquals(TextInput.SEGMENT_SAMPLE, input.text());
        input.setText("a");
        button(input, "Sample").doClick();
        assertEquals(TextInput.SEGMENT_SAMPLE, input.text());
        new SegmentedText(input.segments()); // has no invalid boundary
        button(input, "Split at |").doClick();
        assertEquals(TextInput.SAMPLE, input.text());
    }

    private static AbstractButton button(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof AbstractButton button && button.getText().equals(text)) {
                return button;
            }
            if (component instanceof Container child && button(child, text) instanceof AbstractButton button) {
                return button;
            }
        }
        return null;
    }

    @Test
    void turnsLineBreaksIntoSpaces() {
        input.setText("a\nb\r\nc\rd\u2028e\u2029f\u0085g\th");
        assertEquals("a b c d e f g\th", input.text());
        input.setText("\r\n".repeat(TextRender.MAX_LENGTH));
        assertEquals(" ".repeat(TextRender.MAX_LENGTH), input.text());
    }

    @Test
    void cutsOffLongText() {
        input.setText("a".repeat(TextRender.MAX_LENGTH - 2));
        assertFalse(input.isFull());
        input.setText("a".repeat(1_000_000));
        assertEquals(TextRender.MAX_LENGTH, input.text().length());
        assertTrue(input.isFull());
    }

    @Test
    void doesNotSplitSurrogatePairs() {
        input.setText("a" + "\uD83D\uDE00".repeat(TextRender.MAX_LENGTH));
        assertEquals("a" + "\uD83D\uDE00".repeat(TextRender.MAX_LENGTH / 2 - 1), input.text());
        assertTrue(input.isFull());
    }
}
