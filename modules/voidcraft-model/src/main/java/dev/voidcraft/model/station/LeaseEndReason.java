package dev.voidcraft.model.station;

/**
 * Why a control lease stopped being held.
 *
 * <p>Every value is produced by a real path in the protocol, and each one is separately visible
 * to the audit journal: "the stick stopped answering" is not a diagnosis, and an operator who was
 * taken over by the captain deserves a different line from one whose link timed out.
 */
public enum LeaseEndReason {

    /** The holder released it deliberately. */
    RELEASED,

    /** The holder handed it to a named successor. */
    TRANSFERRED,

    /** An entitled actor took it from the holder without the holder's consent. */
    TAKEN_OVER,

    /** No command and no heartbeat within the policy's lease timeout. */
    TIMED_OUT,

    /** The holder's transport session closed. */
    DISCONNECTED,

    /** The holder died; the seat is remembered, the stick is not. */
    OPERATOR_DIED,

    /** A lifecycle fence ran: unload, split, merge, or any departure from {@code ACTIVE}. */
    SHIP_FENCED,

    /** The station itself was unbound — the console was destroyed or rebuilt. */
    STATION_REMOVED,

    /** The holder is no longer the crew of the match ship the station is on (Issue #314, ADR-0123 D3). */
    NOT_CREW
}
