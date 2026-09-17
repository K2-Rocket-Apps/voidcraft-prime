package dev.voidcraft.model.ewar;

/**
 * How badly a crew's own returns are being interfered with, coarsely, as the crew may be told it.
 *
 * <p>This is the one honest thing a jammed ship learns about being jammed, and the bands are what
 * make it honest. A real electronic-warfare suite knows its noise floor has risen; it does not know
 * who raised it, from where, with what, or how many of them there are. A permille number would
 * carry all of that by inference — interference falls off with range, so a metre-accurate strength
 * is a range-finder on the emitter, which is precisely what the target's own {@code RANGE_BAND}
 * disclosure exists to withhold, arriving through the back door.
 *
 * <p>Four bands, and the cut points are deliberately wide. The band answers "is it worth doing
 * something about", which is the decision a crew actually makes, and nothing finer.
 */
public enum InterferenceBand {

    /** Nothing measurable. */
    NONE,

    /** Measurable, and not yet costing anything a crew would notice. */
    LIGHT,

    /** Costing depth and lock quality. */
    MODERATE,

    /** Costing locks outright. */
    SEVERE;

    /** How many bands there are, for a projection that has to declare its own resolution. */
    public static final int BAND_COUNT = 4;

    private static final int LIGHT_FLOOR_PERMILLE = 100;
    private static final int MODERATE_FLOOR_PERMILLE = 350;
    private static final int SEVERE_FLOOR_PERMILLE = 700;

    /**
     * The band a measured interference strength falls in.
     *
     * @param permille the interference strength, 0 to 1000
     * @return the band
     */
    public static InterferenceBand of(int permille) {
        if (permille < 0 || permille > 1000) {
            throw new IllegalArgumentException("permille must be 0..1000, got " + permille);
        }
        if (permille >= SEVERE_FLOOR_PERMILLE) {
            return SEVERE;
        }
        if (permille >= MODERATE_FLOOR_PERMILLE) {
            return MODERATE;
        }
        if (permille >= LIGHT_FLOOR_PERMILLE) {
            return LIGHT;
        }
        return NONE;
    }
}
