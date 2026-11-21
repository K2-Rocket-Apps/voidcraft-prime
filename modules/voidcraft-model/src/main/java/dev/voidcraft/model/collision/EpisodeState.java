package dev.voidcraft.model.collision;

import java.util.EnumSet;
import java.util.Set;

/**
 * The life of one contact episode (Issue #647, A4; master plan Appendix B.1, whose names these are verbatim).
 *
 * <table>
 * <caption>States</caption>
 * <tr><th>State</th><th>Meaning</th></tr>
 * <tr><td>OBSERVED</td><td>the pair is touching; no validated impact yet; no work</td></tr>
 * <tr><td>VALIDATED</td><td>an impact was validated; its work is fixed in the ledger</td></tr>
 * <tr><td>PLANNED</td><td>a slice of the work is reserved for a P8 commit</td></tr>
 * <tr><td>PARTIALLY_PENDING</td><td>a slice committed and work is still pending</td></tr>
 * <tr><td>COMMITTED</td><td>every slice reserved so far committed and nothing is pending</td></tr>
 * <tr><td>DEFERRED</td><td>residency, budget or revision prevents progress; the work is held</td></tr>
 * <tr><td>CANCELLED</td><td>a participant retired or its identity is no longer valid (terminal)</td></tr>
 * <tr><td>CLOSED</td><td>the bodies separated and every joule is accounted for (terminal)</td></tr>
 * </table>
 */
public enum EpisodeState {
    OBSERVED, VALIDATED, PLANNED, PARTIALLY_PENDING, COMMITTED, DEFERRED, CANCELLED, CLOSED;

    /** @return whether nothing can happen to the episode any more */
    public boolean terminal() {
        return this == CANCELLED || this == CLOSED;
    }

    /**
     * The transitions the machine allows. Every non-terminal state may be cancelled; a terminal state moves nowhere.
     *
     * @param next the proposed state
     * @return whether {@code this -> next} is a legal transition
     */
    public boolean canMoveTo(EpisodeState next) {
        return next != this && allowed().contains(next);
    }

    private Set<EpisodeState> allowed() {
        return switch (this) {
            case OBSERVED -> EnumSet.of(VALIDATED, DEFERRED, CANCELLED, CLOSED);
            // Straight to PARTIALLY_PENDING or COMMITTED: a commit the ledger never saw, credited at boot (ADR-0169).
            case VALIDATED -> EnumSet.of(PLANNED, PARTIALLY_PENDING, COMMITTED, DEFERRED, CANCELLED, CLOSED);
            case PLANNED -> EnumSet.of(PARTIALLY_PENDING, COMMITTED, VALIDATED, DEFERRED, CANCELLED);
            case PARTIALLY_PENDING -> EnumSet.of(PLANNED, COMMITTED, DEFERRED, CANCELLED, CLOSED, VALIDATED);
            case COMMITTED -> EnumSet.of(PLANNED, DEFERRED, CANCELLED, CLOSED, VALIDATED);
            case DEFERRED -> EnumSet.of(OBSERVED, VALIDATED, PLANNED, PARTIALLY_PENDING, COMMITTED, CANCELLED, CLOSED);
            case CANCELLED, CLOSED -> EnumSet.noneOf(EpisodeState.class);
        };
    }
}
