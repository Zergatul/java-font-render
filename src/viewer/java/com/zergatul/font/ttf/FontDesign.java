package com.zergatul.font.ttf;

import java.util.List;

/**
 * Open font together with the values that are selected for its axes. It does not follow later changes of the controls,
 * so it can be used in the background.
 *
 * @param axisValues value for each of the {@link ViewerFont#axes}, in their order
 */
record FontDesign(ViewerFont font, List<Double> axisValues) {

    FontDesign {
        axisValues = List.copyOf(axisValues);
    }

    static FontDesign ofDefault(ViewerFont font) {
        return new FontDesign(font, font.axes().defaults());
    }

    /** @throws FontFormatException see {@link FontAxes#instance} */
    FontInstance instance() throws FontFormatException {
        return font.axes().instance(axisValues);
    }
}
