package com.zergatul.font.ttf;

/**
 * Compares unsigned 8-bit coverage masks on the same pixel grid.
 * Both masks must use the same canvas dimensions and baseline origin.
 */
public record CoverageDiff(int differingPixels, int maxError, long totalError) {

    public static CoverageDiff compare(byte[] expected, byte[] actual) {
        if (expected.length != actual.length) {
            throw new IllegalArgumentException("Coverage masks must have the same length");
        }

        int differingPixels = 0;
        int maxError = 0;
        long totalError = 0;
        for (int i = 0; i < expected.length; i++) {
            int error = Math.abs(Byte.toUnsignedInt(expected[i]) - Byte.toUnsignedInt(actual[i]));
            if (error != 0) {
                differingPixels++;
                maxError = Math.max(maxError, error);
                totalError += error;
            }
        }
        return new CoverageDiff(differingPixels, maxError, totalError);
    }
}
