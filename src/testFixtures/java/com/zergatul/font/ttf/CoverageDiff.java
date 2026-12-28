package com.zergatul.font.ttf;

/**
 * Compares unsigned 8-bit coverage masks on the same pixel grid.
 * Both masks must use the same baseline origin.
 */
public record CoverageDiff(int differingPixels, int maxError, long totalError) {

    /** Compares masks with offsets from the same point. Pixels outside of a mask have no coverage. */
    static CoverageDiff compare(CoverageMask expected, CoverageMask actual) {
        if (expected.left() == actual.left() && expected.top() == actual.top()
                && expected.width() == actual.width() && expected.height() == actual.height()) {
            return compare(expected.coverage(), actual.coverage());
        }
        // Visit only the two masks. Their offsets can be very far apart.
        CoverageDiff first = compareRegion(expected, actual, false);
        CoverageDiff second = compareRegion(actual, expected, true);
        return new CoverageDiff(first.differingPixels + second.differingPixels,
                Math.max(first.maxError, second.maxError), first.totalError + second.totalError);
    }

    private static CoverageDiff compareRegion(CoverageMask mask, CoverageMask other, boolean skipOverlap) {
        int count = 0;
        int max = 0;
        long sum = 0;
        for (int y = 0; y < mask.height(); y++) {
            int row = mask.top() + y - other.top();
            for (int x = 0; x < mask.width(); x++) {
                int col = mask.left() + x - other.left();
                int value = Byte.toUnsignedInt(mask.coverage()[y * mask.width() + x]);
                if (row >= 0 && row < other.height() && col >= 0 && col < other.width()) {
                    if (skipOverlap) {
                        continue;
                    }
                    value = Math.abs(value - Byte.toUnsignedInt(other.coverage()[row * other.width() + col]));
                }
                if (value > 0) {
                    count++;
                    max = Math.max(max, value);
                    sum += value;
                }
            }
        }
        return new CoverageDiff(count, max, sum);
    }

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
