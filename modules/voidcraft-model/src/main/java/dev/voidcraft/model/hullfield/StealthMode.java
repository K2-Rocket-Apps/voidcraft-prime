package dev.voidcraft.model.hullfield;

/**
 * What a ship's cloaking devices are asked to do (ADR-0148). Camouflage and the full cloak are exclusive.
 *
 * <p>Ordinals are append-only persistence and wire keys.
 */
public enum StealthMode {

    /** No stealth field. */
    OFF,

    /**
     * Partial concealment: the hull is drawn to outsiders as a distorted, translucent ghost, sensor returns are
     * weakened, shields are down, polarization is held at half strength, and weapons may fire with exposure.
     */
    CAMOUFLAGE,

    /**
     * Full cloak: outsiders see nothing, sensor returns are weakened much further, shields and polarization are
     * down, and weapons cannot fire.
     */
    CLOAK;

    /**
     * The mode at a wire ordinal.
     *
     * @param ordinal the ordinal
     * @return the mode
     * @throws IllegalArgumentException for an ordinal no mode has
     */
    public static StealthMode ofOrdinal(int ordinal) {
        StealthMode[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("no stealth mode " + ordinal);
        }
        return values[ordinal];
    }
}
