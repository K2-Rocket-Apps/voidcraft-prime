package dev.voidcraft.model.hullfield;

/**
 * Where a ship's stealth field is in its cycle (ADR-0148).
 *
 * <pre>
 * OFF ──request──► SHIELDS_DROPPING ──shields down──► ENGAGING ──engageTicks──► ACTIVE
 *  ▲                                                                              │
 *  └── RECOVERY ◄──recoveryTicks── DISENGAGING ◄──request, break, power, heat ────┘
 * </pre>
 *
 * <p>Ordinals are append-only persistence and wire keys.
 */
public enum StealthPhase {

    /** No field. */
    OFF,

    /** A field was asked for; waiting for every shield region to stand down. */
    SHIELDS_DROPPING,

    /** The field is coming up: visibly shimmering, not yet concealing. */
    ENGAGING,

    /** The field is up. */
    ACTIVE,

    /** The field is dropping. */
    DISENGAGING,

    /** The field is down; weapons and shields are still locked out while the hull settles. */
    RECOVERY;

    /**
     * Whether shields must stay down in this phase.
     *
     * @return true from the request until recovery ends
     */
    public boolean holdsShieldsDown() {
        return this != OFF;
    }

    /**
     * Whether a field is drawing power in this phase.
     *
     * @return true while it is coming up, up, or dropping
     */
    public boolean drawsPower() {
        return this == ENGAGING || this == ACTIVE || this == DISENGAGING;
    }

    /**
     * The phase at a wire ordinal.
     *
     * @param ordinal the ordinal
     * @return the phase
     * @throws IllegalArgumentException for an ordinal no phase has
     */
    public static StealthPhase ofOrdinal(int ordinal) {
        StealthPhase[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("no stealth phase " + ordinal);
        }
        return values[ordinal];
    }
}
