package dev.voidcraft.client.hud;

/**
 * The lock-on overlay's range ladder (ADR-0078 D5): a vertical scale down one edge of the view on which
 * every contact with a believed position has a tick at its range, and the designated one a caret.
 *
 * <p>The scale is logarithmic from {@link #NEAR_METRES} at the bottom to {@link #FAR_METRES} at the top,
 * so the difference between 200 m and 400 m is as visible as the difference between 2 km and 4 km:
 * the ladder is a depth cue, read at a glance, and the number itself is on the target card. A contact
 * with only a range band has no tick — a band is not a number, and a tick would be one.
 */
public final class RangeLadder {

    /** The bottom of the ladder, in metres. */
    public static final double NEAR_METRES = 50.0;

    /** The top of the ladder, in metres; anything farther sits at the top. */
    public static final double FAR_METRES = 10_000.0;

    /** The labelled graduations, in metres. */
    private static final int[] GRADUATIONS = {100, 300, 1_000, 3_000, 10_000};

    private RangeLadder() {
    }

    /**
     * Where a range sits on the ladder.
     *
     * @param metres the range to a believed position
     * @return 0 at the bottom (near) to 1 at the top (far), clamped
     */
    public static double fraction(double metres) {
        if (!(metres > NEAR_METRES)) {
            return 0.0;
        }
        if (metres >= FAR_METRES) {
            return 1.0;
        }
        return Math.log(metres / NEAR_METRES) / Math.log(FAR_METRES / NEAR_METRES);
    }

    /**
     * How many labelled graduations the ladder has.
     *
     * @return the count
     */
    public static int graduations() {
        return GRADUATIONS.length;
    }

    /**
     * One graduation's range.
     *
     * @param index 0 to {@link #graduations()} − 1, nearest first
     * @return metres
     */
    public static int graduationMetres(int index) {
        return GRADUATIONS[index];
    }

    /**
     * The translation key a graduation is labelled with: metres under a kilometre, kilometres above.
     *
     * @param index 0 to {@link #graduations()} − 1
     * @return the key, whose one argument is {@link #graduationValue}
     */
    public static String graduationKey(int index) {
        return GRADUATIONS[index] >= 1_000 ? OverlayKeys.LADDER_KILOMETRES : OverlayKeys.LADDER_METRES;
    }

    /**
     * The number a graduation's key is given: its metres, or its whole kilometres.
     *
     * @param index 0 to {@link #graduations()} − 1
     * @return the value
     */
    public static int graduationValue(int index) {
        int metres = GRADUATIONS[index];
        return metres >= 1_000 ? metres / 1_000 : metres;
    }

    /**
     * One graduation's label: {@code 100}, {@code 300}, {@code 1k}, {@code 3k}, {@code 10k}.
     *
     * @param index 0 to {@link #graduations()} − 1
     * @return the label
     */
    public static String graduationLabel(int index) {
        int metres = GRADUATIONS[index];
        return metres >= 1_000 ? (metres / 1_000) + "k" : String.valueOf(metres);
    }
}
