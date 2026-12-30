package dev.voidcraft.model.targeting;

/**
 * One sixth of a hull's box (plan 3.2): her longer horizontal axis in thirds, from its negative end, each split into a
 * lower and an upper half at her middle height. It is ADR-0155's partition for {@code LIFE_SIGN_REGIONS}, so the crew
 * read one vocabulary for where a thing is on a hull, and its ordinal is {@code third * 2 + (upper ? 1 : 0)}.
 *
 * <p>The ordinal travels (a console key, a Lumen choice), so the order is a wire format: never reordered.
 */
public enum HullArea {

    /** The bow third, lower half. */
    BOW_LOWER(0, false),

    /** The bow third, upper half. */
    BOW_UPPER(0, true),

    /** The middle third, lower half. */
    MIDSHIPS_LOWER(1, false),

    /** The middle third, upper half. */
    MIDSHIPS_UPPER(1, true),

    /** The stern third, lower half. */
    STERN_LOWER(2, false),

    /** The stern third, upper half. */
    STERN_UPPER(2, true);

    private final int third;
    private final boolean upper;

    HullArea(int third, boolean upper) {
        this.third = third;
        this.upper = upper;
    }

    /** @return which third of her length, 0 at the negative end */
    public int third() {
        return third;
    }

    /** @return whether it is the upper half */
    public boolean upper() {
        return upper;
    }

    /**
     * @param third which third, 0 to 2
     * @param upper whether the upper half
     * @return that area
     */
    public static HullArea of(int third, boolean upper) {
        if (third < 0 || third > 2) {
            throw new IllegalArgumentException("a hull has three thirds, not " + third);
        }
        return values()[third * 2 + (upper ? 1 : 0)];
    }
}
