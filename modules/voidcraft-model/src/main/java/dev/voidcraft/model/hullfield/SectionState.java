package dev.voidcraft.model.hullfield;

/**
 * What one polarized hull section is doing (ADR-0148). Sections are the six ship-local shield regions.
 *
 * <p>Ordinals are append-only persistence and wire keys.
 */
public enum SectionState {

    /** Polarization is off, or nothing covers this section. */
    OFF,

    /** Energy is spreading over the section from its emitters; it protects as charge arrives. */
    SPREADING,

    /** Energised. */
    ACTIVE,

    /** Energised but empty: every hit reaches the hull until it recovers. */
    DEPLETED,

    /** Losing its field: unpowered, overheated, its emitters lost, or shut down. */
    FAILING;

    /**
     * The state at a wire ordinal.
     *
     * @param ordinal the ordinal
     * @return the state
     * @throws IllegalArgumentException for an ordinal no state has
     */
    public static SectionState ofOrdinal(int ordinal) {
        SectionState[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("no section state " + ordinal);
        }
        return values[ordinal];
    }
}
