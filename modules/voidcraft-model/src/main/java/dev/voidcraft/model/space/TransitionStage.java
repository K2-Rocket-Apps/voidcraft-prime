package dev.voidcraft.model.space;

import java.util.Set;

/**
 * The stages of a sector transition (ADR-0025 D7).
 *
 * <p>A transition is a transaction because the two halves of a move — leaving a sector's activity
 * budget and arriving in another's — cannot be made atomic against an engine that may unload the
 * ship, drop the connection, or shut the server down between them. Naming the stages, persisting
 * them, and defining recovery for each is what makes an interruption recoverable instead of a
 * ship in two sectors or in none.
 *
 * <p>The successor sets are declared here rather than checked at each call site, so a stage
 * machine that a new caller gets wrong fails at the transition rather than one stage later.
 */
public enum TransitionStage {

    /**
     * The destination has been reserved and the source still owns the ship.
     *
     * <p>Recovery from a crash here: roll back. The reservation is released and nothing moved.
     */
    PREPARED,

    /**
     * The relocation has been performed and the ship is at the destination.
     *
     * <p>Recovery from a crash here: settle. The move already happened; what is outstanding is
     * releasing the source's reservation, which is idempotent.
     *
     * <p><b>There is deliberately no way back from here.</b> Undoing a committed move would need
     * a second relocation through the same port that may be unavailable — ADR-0001 records that
     * Valkyrien Skies 2.4.11 publishes no approved teleport contract at all — so a rollback that
     * failed halfway would leave the ship somewhere neither sector had reserved. After commit the
     * only direction is forward.
     */
    COMMITTED,

    /** Terminal. The source reservation is released and the record may be pruned. */
    SETTLED,

    /** Terminal. Nothing moved, and both reservations are released. */
    ROLLED_BACK;

    /**
     * The stages this one may advance to.
     *
     * @return the permitted successors, empty for a terminal stage
     */
    public Set<TransitionStage> successors() {
        return switch (this) {
            case PREPARED -> Set.of(COMMITTED, ROLLED_BACK);
            case COMMITTED -> Set.of(SETTLED);
            case SETTLED, ROLLED_BACK -> Set.of();
        };
    }

    /**
     * Whether this stage may advance to another.
     *
     * @param next the proposed stage
     * @return true when the move is permitted
     */
    public boolean canAdvanceTo(TransitionStage next) {
        return successors().contains(next);
    }

    /** @return true when no further stage is possible */
    public boolean isTerminal() {
        return successors().isEmpty();
    }
}
