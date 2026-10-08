package dev.voidcraft.model.crew;

/**
 * Whether an enlisted crew actor can take work (ADR-0112 D6).
 *
 * <p>Suspension is recoverable on purpose. A crew member who dies keeps their assignment and is given work
 * again when they are back; one who disconnects likewise. Only dismissal forgets them.
 */
public enum CrewActorState {
    /** Takes work. */
    ACTIVE,
    /** Dead, or otherwise unable to act until resumed. Holds no task. */
    SUSPENDED,
    /** Gone from the server until they return. Holds no task. */
    DISCONNECTED
}
