package dev.voidcraft.model.atmosphere;

/**
 * Where one airlock controller is in its cycle.
 *
 * <p>Four states, and the set is deliberately small: every extra state is another thing a restart,
 * a lifecycle fence, or a crew member walking away mid-cycle has to leave the lock in. What a
 * larger machine would express as separate states — "pumping down" against "pumping up", "waiting
 * for the door motor" — is already carried by {@link AirlockSide} and by the door's own
 * {@link BulkheadOutcome}, so duplicating it here would create two places that can disagree about
 * the same fact.
 *
 * <p>The cycle is a loop and not a sequence: {@link #IDLE} is both where a cycle starts and where
 * it ends, and a lock parked in {@link #IDLE} with both doors shut is the only state in which the
 * hull is certainly sealed.
 */
public enum AirlockPhase {

    /** Sealed and parked. Both doors are commanded closed and the pump draws nothing. */
    IDLE,

    /**
     * The pump is moving gas so the target door's two sides come within the interlock threshold.
     *
     * <p>This is the only phase that draws watts, and therefore the only phase power starvation can
     * stall. A stalled cycle stays here and reports why rather than advancing.
     */
    EQUALISING,

    /**
     * The target door is commanded open and crew may pass. The lock is not sealed in this phase.
     *
     * <p>It is left on a timer rather than on a crew signal, because the crew member who opened it
     * is exactly the one who may have disconnected, died, or walked out of the ship; a lock that
     * waits to be told to close is a lock that stays open forever the first time nobody tells it.
     */
    UNLOCKED,

    /**
     * The target door is commanded closed and the cycle is finished once it is shut.
     *
     * <p>It is a phase of its own rather than an immediate return to {@link #IDLE} because closing
     * a door can be refused — obstructed, unpowered, damaged — and "the lock believes it is sealed"
     * must never be a state the lock can reach while a door is still open.
     */
    RESEALING
}
