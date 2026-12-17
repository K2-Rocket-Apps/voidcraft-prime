package dev.voidcraft.model.environment;

/**
 * How radiation hurts a person aboard, once the band is past a warning.
 *
 * <p>The cadence matches vacuum: the first hit waits one second, then one hit a second. The
 * amounts are lighter than vacuum's four hearts, so a ship can leave the star. Notice and clear
 * do not hurt. A suit does not stop this; specialised shielding is a later phase.
 */
public final class CrewRadiationHarm {

    /** Ticks between hits, and the wait before the first one. */
    public static final int INTERVAL_TICKS = 20;

    private CrewRadiationHarm() {
    }

    /**
     * Hit points for one interval. Half a heart at strain, one at harm, two at acute.
     *
     * @param band the crew band
     * @return the hurt, or zero when the band does not hurt
     */
    public static float amount(RadiationBand band) {
        return switch (band) {
            case STRAIN -> 1.0f;
            case HARM -> 2.0f;
            case ACUTE -> 4.0f;
            case CLEAR, NOTICE -> 0.0f;
        };
    }
}
