package com.zergatul.font.ttf;

import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.Dimension;

/**
 * Number that can be dragged or typed. The spinner holds the value. The slider can cover a smaller range and have
 * coarser steps.
 */
final class SliderSpinner extends JPanel {

    private final JSpinner spinner;
    private final JSlider slider;
    private final int sliderScale; // slider steps per unit
    private boolean synchronizing;

    static SliderSpinner ofIntegers(String name, String tooltip, int min, int max, int sliderMax, Runnable onChange) {
        return new SliderSpinner(
                name, tooltip, new SpinnerNumberModel(min, min, max, 1), "0", min, sliderMax, 1, onChange);
    }

    /** Creates a control for a symmetric range around 0. The slider moves in hundredths. */
    static SliderSpinner ofFractions(String name, String tooltip, double limit, double step, Runnable onChange) {
        return ofFractions(name, tooltip, limit, limit, step, onChange);
    }

    /** Creates the same control with a slider that only covers the middle of the range. */
    static SliderSpinner ofFractions(
            String name, String tooltip, double limit, double sliderLimit, double step, Runnable onChange) {
        int end = (int) Math.round(sliderLimit * 100);
        return new SliderSpinner(name, tooltip, new DecimalModel(0, -limit, limit, step), DecimalModel.PATTERN,
                -end, end, 100, onChange);
    }

    /**
     * Creates a control for any range within that of 16.16 numbers. Both limits can be equal. The slider has at least
     * 100 steps, unless the range is tiny, and stops at multiples of a power of ten and at both limits. Values have up
     * to six decimals.
     */
    static SliderSpinner ofRange(String name, String tooltip, double min, double max, Runnable onChange) {
        // The editor rejects values out of range, so the limits have to be the same as they are shown.
        double first = DecimalModel.round(min);
        double last = DecimalModel.round(max);
        int scale = 1;
        while ((last - first) * scale < 100 && scale < 10_000) {
            scale *= 10;
        }
        return new SliderSpinner(name, tooltip, new DecimalModel(first, first, last, 1.0 / scale),
                DecimalModel.PATTERN, (int) Math.floor(first * scale), (int) Math.ceil(last * scale), scale, onChange);
    }

    private SliderSpinner(
            String name, String tooltip, SpinnerNumberModel model, String pattern,
            int sliderMin, int sliderMax, int sliderScale, Runnable onChange) {
        super(new BorderLayout(8, 0));
        this.sliderScale = sliderScale;
        spinner = Theme.describe(new JSpinner(model), name, tooltip);
        JSpinner.NumberEditor editor = new JSpinner.NumberEditor(spinner, pattern);
        Theme.describe(editor.getTextField(), name, tooltip);
        spinner.setEditor(editor);
        spinner.setPreferredSize(new Dimension(76, spinner.getPreferredSize().height));
        slider = Theme.describe(new JSlider(sliderMin, sliderMax), name + " slider", tooltip);
        slider.setOpaque(false);
        slider.setPreferredSize(new Dimension(60, slider.getPreferredSize().height));
        setOpaque(false);
        add(slider);
        add(spinner, BorderLayout.LINE_END);

        updateSlider();
        spinner.addChangeListener(_ -> {
            updateSlider();
            onChange.run();
        });
        slider.addChangeListener(_ -> {
            // Starting or ending a drag also fires a change event. Keep the precise value until the thumb moves.
            if (!synchronizing && slider.getValue() != sliderPosition()) {
                // The model must keep its number type, which differs between integers and fractions.
                if (model.getNumber() instanceof Integer) {
                    spinner.setValue(slider.getValue());
                } else {
                    spinner.setValue((double) slider.getValue() / sliderScale);
                }
            }
        });
    }

    private void updateSlider() {
        synchronizing = true;
        slider.setValue(sliderPosition());
        synchronizing = false;
    }

    /** The limits do not have to be multiples of a step, but the slider reaches its ends there. */
    private int sliderPosition() {
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        if (value() <= ((Number) model.getMinimum()).doubleValue()) {
            return slider.getMinimum();
        }
        if (value() >= ((Number) model.getMaximum()).doubleValue()) {
            return slider.getMaximum();
        }
        return Math.clamp(Math.round(value() * sliderScale), slider.getMinimum(), slider.getMaximum());
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        spinner.setEnabled(enabled);
        slider.setEnabled(enabled);
    }

    double value() {
        return ((Number) spinner.getValue()).doubleValue();
    }

    int intValue() {
        return ((Number) spinner.getValue()).intValue();
    }

    void setValue(int value) {
        spinner.setValue(value);
    }

    void setValue(double value) {
        spinner.setValue(value);
    }

    /** Limits numbers to the range, and to the six decimals that the editor shows. */
    private static final class DecimalModel extends SpinnerNumberModel {

        static final String PATTERN = "0.######";

        private final double min;
        private final double max;

        DecimalModel(double value, double min, double max, double step) {
            super(value, min, max, step);
            this.min = min;
            this.max = max;
        }

        /**
         * Rounds to six decimals. Accumulating 0.05 in binary can otherwise leave a displayed 0.5 just below the
         * rounding threshold.
         */
        static double round(double value) {
            return Math.round(value * 1_000_000) / 1_000_000.0;
        }

        @Override
        public void setValue(Object value) {
            super.setValue(value instanceof Double d ? Math.clamp(round(d), min, max) : value);
        }
    }
}
