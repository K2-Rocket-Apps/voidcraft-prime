package dev.voidcraft.model.tractor;

/**
 * Where one tractor emitter is in its cycle (tractor v2): the eleven states the spec's table names.
 *
 * <p>The server's {@code TractorEmitterMachine} owns the transitions; a client is told the phase and how far
 * through a timed phase the emitter is, and draws the emitter from that alone. The wire carries the
 * {@link #ordinal()} in four bits, so the order of the constants is part of the protocol: add new ones at the
 * end and bump the packet's version.
 */
public enum TractorEmitterPhase {
    /** No power line, switched off, disabled or destroyed: nothing works and nothing is drawn. */
    OFFLINE(false),
    /** Folded and asleep, drawing only its standby trickle. */
    COLD(false),
    /** Opening and warming up: the arms deploy over the boot time. */
    BOOTING(true),
    /** Open and idle, ready to charge on the next engage. */
    READY(false),
    /** Building the field for a fire: full draw, heat rising. */
    CHARGING(true),
    /** Fired: the beam is reaching its hull and the force ramps in. */
    LATCHING(true),
    /** Holding a hull in one of the modes. */
    HOLDING(false),
    /** The beam just ended; the field is still up and can grab the same hull again at once. */
    WARM(true),
    /** Folding back to cold. */
    CLOSING(true),
    /** Overheated: locked out until it cools. */
    TRIPPED(false),
    /** Power fell below a quarter and stayed there; waiting for power to come back. */
    NO_POWER(false);

    private final boolean timed;

    TractorEmitterPhase(boolean timed) {
        this.timed = timed;
    }

    /** @return whether the phase runs for a known number of ticks, so a client can draw its progress */
    public boolean timed() {
        return timed;
    }

    /** @return whether a beam leaves the emitter in this phase */
    public boolean beamOut() {
        return this == LATCHING || this == HOLDING;
    }

    /** @return whether the emitter is open (arms deployed) in this phase */
    public boolean open() {
        return this == READY || this == CHARGING || this == LATCHING || this == HOLDING || this == WARM;
    }

    /**
     * The phase with this ordinal, as read off the wire.
     *
     * @param ordinal the wire value
     * @return the phase, or {@code null} when the value names none
     */
    public static TractorEmitterPhase ofOrdinal(int ordinal) {
        TractorEmitterPhase[] all = values();
        return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
    }
}
