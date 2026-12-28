package com.zergatul.font.ttf;

/**
 * Global or local subroutines of Type 2 charstrings. Charstrings refer to them by a number from which a bias has been
 * subtracted, which depends on how many there are.
 */
record CffSubrs(CffIndex index) {

    static final CffSubrs NONE = new CffSubrs(CffIndex.EMPTY);

    int count() {
        return index.count();
    }

    int bias() {
        int count = index.count();
        return count < 1240 ? 107 : count < 33900 ? 1131 : 32768;
    }

    /**
     * Returns an independent reader that is bounded to a subroutine.
     *
     * @param number operand of the call as stored in the charstring, without the bias. Any value is accepted.
     * @throws FontFormatException if there is no such subroutine, or if its offsets are malformed
     */
    FontReader get(int number) throws FontFormatException {
        long i = (long) number + bias();
        if (i < 0 || i >= index.count()) {
            throw new FontFormatException(
                    "subroutine " + number + " with bias " + bias() + " does not exist, there are " + index.count());
        }
        return index.get((int) i);
    }
}
