package dev.voidcraft.model.helm;

/**
 * Why an autopilot stopped flying, kept after it has so a pilot who did not turn it off can see
 * what did.
 */
public enum AutopilotRelease {

    /** The Helm's leaseholder commanded it off. */
    COMMANDED_OFF,

    /** A manual maneuver key: the pilot took the stick back. */
    MANUAL_INPUT,

    /** All Stop: a centred stick, taken back from the autopilot like any other key. */
    ALL_STOP,

    /** Emergency Stop. */
    EMERGENCY_STOP,

    /**
     * The control token it was engaged under ended: the pilot stood up, the lease timed out or was
     * taken over. An autopilot flies on the authority of the seat that engaged it and not beyond.
     */
    CONTROL_LOST,

    /** The ship left the active set: unloaded, fenced, or the server restarted. */
    SHIP_UNLOADED,

    /** The warp drive engaged (ADR-0171): a bubble flies no course, and she drops out with the stick centred. */
    WARP
}
