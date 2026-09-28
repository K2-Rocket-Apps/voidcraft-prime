package dev.voidcraft.model.tractor;

/**
 * How an engage finds what to grab (ADR-0072).
 *
 * <p>Neither aim carries a target: a {@link #DESIGNATED} engage reads the submitting seat's own
 * designation and lock on the server, so the command payload never names a ship.
 */
public enum TractorAim {

    /** Grab the first foreign hull straight down the emitter's own axis. No designation needed. */
    BORESIGHT,

    /**
     * Grab the seat's designated contact, aimed at its lock's believed position, within the engage
     * cone of the emitter's axis. Needs a guiding lock.
     */
    DESIGNATED
}
