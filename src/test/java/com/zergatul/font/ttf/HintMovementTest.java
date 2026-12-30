package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class HintMovementTest {

    /** The projection vector is the x axis, so the cosine is the x coordinate of the freedom vector. */
    @ParameterizedTest
    @CsvSource({
            "16384, 0, 65536, 0",
            "-16384, 0, 65536, 0", // The opposite direction with a negative distance
            "9830, 13107, 65536, 87383", // 4/3
            "-9830, 13107, 65536, -87383",
            "0, 16384, 0, 0", // perpendicular
            "1023, 16352, 0, 0", "-1023, 16352, 0, 0", // almost
            "1024, 16352, 65536, 1046528", "-1024, 16352, 65536, -1046528", // up to about 16 times as far
            "16384, 200, 65536, 0", // rounded to the axis
            "16382, 256, 65528, 1024", // counts as parallel, so nothing is divided
            "16381, 313, 65536, 1252",
    })
    void dependsOnTheAngle(int freedomX, int freedomY, int x, int y) {
        HintVector freedom = new HintVector(freedomX, freedomY);
        assertMovement(x, y, HintMovement.of(HintVector.X_AXIS, freedom));
        // The same with exchanged axes
        assertMovement(y, x, HintMovement.of(HintVector.Y_AXIS, new HintVector(freedomY, freedomX)));
    }

    /** Only shifts follow a vector that is rounded to an axis. */
    @ParameterizedTest
    @CsvSource({
            "16384, 200, 65536, 800", "16384, -200, 65536, -800", "16384, 0, 65536, 0",
            "9830, 13107, 65536, 87383", "1023, 16352, 0, 0",
    })
    void shiftsFollowTheVectorItself(int freedomX, int freedomY, int x, int y) {
        HintMovement movement = HintMovement.of(HintVector.X_AXIS, new HintVector(freedomX, freedomY));
        assertEquals(x + " " + y, movement.shiftX() + " " + movement.shiftY());
        movement = HintMovement.of(HintVector.Y_AXIS, new HintVector(freedomY, freedomX));
        assertEquals(y + " " + x, movement.shiftX() + " " + movement.shiftY());
    }

    @Test
    void parallelVectorsNeedNoAxis() {
        HintVector diagonal = HintVector.normalize(1, 1);
        assertMovement(46340, 46340, HintMovement.of(diagonal, diagonal));
    }

    @Test
    void touchesPointsInTheirDirectionsOfMovement() {
        HintZone zone = HintZone.of(10, 20, 30, 40, 50, 60);
        HintMovement.of(HintVector.X_AXIS, HintVector.X_AXIS).move(zone, 0, 0); // also by 0
        HintMovement.of(HintVector.X_AXIS, new HintVector(9830, 13107)).move(zone, 1, -30);
        HintMovement.of(HintVector.X_AXIS, HintVector.Y_AXIS).move(zone, 2, 1000);
        assertArrayEquals(new int[] { 10, 20, 0, 0, 50, 60 }, zone.current());
        assertArrayEquals(new int[] { 10, 20, 30, 40, 50, 60 }, zone.original());
        assertArrayEquals(new byte[] { HintZone.TOUCHED_X, HintZone.TOUCHED_X | HintZone.TOUCHED_Y, 0 }, zone.touched);
    }

    @Test
    void overflowsKeepTheLowestBits() {
        HintZone zone = HintZone.of(Integer.MAX_VALUE, 0);
        HintMovement.of(HintVector.X_AXIS, HintVector.X_AXIS).move(zone, 0, 1);
        assertEquals(Integer.MIN_VALUE, zone.currentX[0]);
    }

    private static void assertMovement(int x, int y, HintMovement movement) {
        assertEquals(x, movement.x());
        assertEquals(y, movement.y());
    }
}
