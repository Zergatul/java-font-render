package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class SliderSpinnerTest {

    @Test
    void pressingTheThumbDoesNotRoundAFinerValue() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            SliderSpinner control = SliderSpinner.ofRange("Weight", "Weight", 200, 900, () -> {});
            control.setValue(543.03125);
            JSlider slider = component(control, JSlider.class);
            slider.setValueIsAdjusting(true);
            slider.setValueIsAdjusting(false);
            assertEquals(543.03125, control.value());
            slider.setValue(700);
            assertEquals(700.0, control.value());
        });
    }

    @Test
    void slidersOfAnyRangeReachBothLimits() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            // The limits do not have to be multiples of the step, which depends on the range.
            assertRange(100, 900, 1);
            assertRange(8, 60, 0.1);
            assertRange(-9.4, 0, 0.01);
            assertRange(-10, 0, 0.1);
            assertRange(0.25, 1.33333, 0.01);
            assertRange(-32768, 32767.99998, 1);
            assertRange(0, 0.00002, 0.0001);
            assertRange(7.5, 7.5, 0.0001);
        });
    }

    private static void assertRange(double min, double max, double step) {
        List<Double> values = new ArrayList<>();
        SliderSpinner[] control = new SliderSpinner[1];
        control[0] = SliderSpinner.ofRange("Axis", "Axis", min, max, () -> values.add(control[0].value()));
        assertEquals(min, control[0].value());
        JSlider slider = component(control[0], JSlider.class);
        JSpinner spinner = component(control[0], JSpinner.class);
        assertEquals(step, ((SpinnerNumberModel) spinner.getModel()).getStepSize());
        slider.setValue(slider.getMaximum());
        assertEquals(max, control[0].value());
        assertEquals(slider.getMaximum(), slider.getValue());
        slider.setValue(slider.getMinimum());
        assertEquals(min, control[0].value());
        assertEquals(slider.getMinimum(), slider.getValue());
        assertEquals(min < max ? List.of(max, min) : List.of(), values); // one change for each movement
        control[0].setValue(max + 1000);
        assertEquals(max, control[0].value());
        control[0].setEnabled(false);
        assertFalse(slider.isEnabled() || spinner.isEnabled());
    }

    @Test
    void valuesCanBeBeyondTheSlider() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            SliderSpinner control = SliderSpinner.ofFractions("Spacing", "Spacing", 100, 5, 0.05, () -> {});
            JSlider slider = component(control, JSlider.class);
            for (double value : new double[] { 37.5, -100, -5.25, 4.99, 0 }) {
                control.setValue(value);
                assertEquals(value, control.value());
                assertEquals(Math.clamp(Math.round(value * 100), -500, 500), slider.getValue());
            }
            slider.setValue(-500);
            assertEquals(-5.0, control.value());
        });
    }

    private static <T> T component(SliderSpinner control, Class<T> type) {
        return Arrays.stream(control.getComponents())
                .filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    @Test
    void decimalStepsReachExactTiesAndBothLimits() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            SliderSpinner control = SliderSpinner.ofFractions("Offset", "Origin", 1, 0.05, () -> {});
            JSpinner spinner = component(control, JSpinner.class);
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
