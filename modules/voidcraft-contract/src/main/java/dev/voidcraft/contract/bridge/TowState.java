package dev.voidcraft.contract.bridge;

/**
 * Whether a hull is towing or being towed (Issue #276, tractor T4; ADR-0072 D10), as its Helm is
 * shown it on the bridge readout.
 *
 * <p>Towing is this hull's own beam holding another; held is another hull's beam holding this one.
 * Neither names the other hull, the emitter, the mode or the strain: a pilot needs to know the ship
 * is carrying or carried before flying her, and Tactical's Tractor page and the alert band say the
 * rest to the seats entitled to it. One byte on the wire, by ordinal.
 */
public enum TowState {
    /** No beam holds or is held by this hull. */
    NONE,
    /** One of this hull's emitters holds another hull. */
    TOWING,
    /** Another hull's beam holds this one. */
    HELD,
    /** Both at once. */
    TOWING_AND_HELD;

    /**
     * The state for two facts.
     *
     * @param towing whether one of the hull's own emitters holds another hull
     * @param held whether another hull's beam holds this one
     * @return the state
     */
    public static TowState of(boolean towing, boolean held) {
        if (towing) {
            return held ? TOWING_AND_HELD : TOWING;
        }
        return held ? HELD : NONE;
    }

    /** @return whether one of the hull's own emitters holds another hull */
    public boolean towing() {
        return this == TOWING || this == TOWING_AND_HELD;
    }

    /** @return whether another hull's beam holds this one */
    public boolean held() {
        return this == HELD || this == TOWING_AND_HELD;
    }
}
