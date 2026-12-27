package com.zergatul.font.ttf;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RenderSettingsTest {

    @ParameterizedTest
    @CsvSource({
            // steps, requested, whole and fraction of each axis
            "4, 1,   0.3, -0.4,    0, 0.25,   0, 0",
            "0, 0,   0.3, -0.4,    0, 0.3,   -1, 0.6",
            "0, 4,   0.3, -0.4,    0, 0.3,   -1, 0.5",
            "2, 0,  -0.3, 0.7,    -1, 0.5,    0, 0.7",
            "0, 1,  -0.3, 0.7,    -1, 0.7,    1, 0",
            "1, 0,   0.5, 1,       1, 0,      1, 0",
    })
    void positionsAxesIndependently(
            int stepsX, int stepsY, double originX, double originY,
            int x, double fractionX, int y, double fractionY) {
        GlyphPosition position = new RenderSettings(16, 4, stepsX, stepsY, originX, originY).position();
        assertEquals(x, position.x());
        assertEquals(y, position.baselineY());
        assertEquals(fractionX, position.fractionX(), 1e-12);
        assertEquals(fractionY, position.fractionY(), 1e-12);
    }
}
