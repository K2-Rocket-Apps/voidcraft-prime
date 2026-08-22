package dev.voidcraft.model.sensor;

/**
 * Why a contact changed state.
 *
 * <p>Every transition names one of these. It is what a diagnostic answers when an operator asks
 * why a track vanished, and it is the difference between "the sensor lost it" and "the server
 * dropped it because the observer's role changed" — two events that look identical on a display
 * and have nothing else in common.
 */
public enum ContactCause {

    /** A first observation of a target the observer did not hold. */
    DETECTION,

    /** An observation of a target the observer already holds. */
    REFRESH,

    /** Time passed without an observation. */
    DECAY,

    /** Line of sight was broken by geometry or by the environment. */
    OCCLUSION,

    /** The target left the observer's sensor envelope. */
    RANGE_LOSS,

    /** An observation of a target the observer had degraded, stale, or lost. */
    REACQUISITION,

    /** Another observer contributed the contact under the sharing policy. */
    SHARED,

    /** The target ship left the world. */
    TARGET_UNLOADED,

    /** The target ship ceased to exist. */
    TARGET_DESTROYED,

    /** The observer moved to another ship, station, or seat. */
    OBSERVER_TRANSFER,

    /** The observer's role, alliance, or crew membership changed. */
    PERMISSION_CHANGE,

    /** The observer's contact budget was full and this contact was the least valuable. */
    EVICTED,

    /** A lost contact outlived its retention window. */
    EXPIRED
}
