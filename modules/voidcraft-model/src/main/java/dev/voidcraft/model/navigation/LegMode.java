package dev.voidcraft.model.navigation;

/**
 * How one leg of a route is flown (ADR-0169 D5). <b>Append-only.</b>
 */
public enum LegMode {

    /** Ordinary flight through {@code voidcraft:space}, inside one system. */
    SUBLIGHT,

    /** A warp transit along a charted lane between two systems. Issue #43 executes it. */
    WARP,

    /** From a body's approach into one of its orbit bands. */
    ORBIT_INSERTION,

    /** From one orbit band of a body to another. */
    ORBIT_CHANGE,

    /** From low orbit down to a surface target, through ADR-0163's capture. */
    DESCENT,

    /** From a body's surface world up to its low orbit, through ADR-0163's release. */
    ASCENT,

    /** From one of a body's orbit bands out to its approach, to fly on elsewhere. */
    ORBIT_DEPARTURE,

    /**
     * A short warp jump inside one system, to one of its bodies (the owner's 2026-11-23 request): no lane, the drive's
     * own field, and a drop-out just ahead of the body, inside its rendezvous range.
     */
    SYSTEM_WARP;

    /** @return whether only a warp drive can fly a leg of this mode */
    public boolean warp() {
        return this == WARP || this == SYSTEM_WARP;
    }
}
