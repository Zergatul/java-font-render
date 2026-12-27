package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.JSpinner;
import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SliderSpinnerTest {

    @Test
    void decimalStepsReachExactTiesAndBothLimits() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            SliderSpinner control = SliderSpinner.ofFractions("Offset", "Origin", 1, 0.05, () -> {});
            JSpinner spinner = Arrays.stream(control.getComponents())
                    .filter(JSpinner.class::isInstance).map(JSpinner.class::cast).findFirst().orElseThrow();
            for (int i = 1; i <= 20; i++) {
                spinner.setValue(spinner.getNextValue());
                assertEquals(i / 20.0, control.value());
            }
            assertNull(spinner.getNextValue());
            for (int i = 19; i >= -20; i--) {
                spinner.setValue(spinner.getPreviousValue());
                assertEquals(i / 20.0, control.value());
            }
            assertNull(spinner.getPreviousValue());
        });
    }
}
