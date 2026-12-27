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
        int sliderLimit = (int) Math.round(limit * 100);
        SpinnerNumberModel model = new SpinnerNumberModel(0.0, -limit, limit, step) {
            @Override
            public void setValue(Object value) {
                // Keep the six decimals shown by the editor. Accumulating 0.05 in binary can
                // otherwise leave a displayed 0.5 just below the rounding threshold.
                if (value instanceof Double d) {
                    value = Math.round(d * 1_000_000) / 1_000_000.0;
                }
                super.setValue(value);
            }
        };
        return new SliderSpinner(name, tooltip, model, "0.######", -sliderLimit, sliderLimit, 100, onChange);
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
            if (!synchronizing) {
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
        slider.setValue((int) Math.round(value() * sliderScale));
        synchronizing = false;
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
}
