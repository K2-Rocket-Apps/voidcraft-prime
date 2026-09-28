package dev.voidcraft.contract.bridge;

/**
 * A Helm seat's own navigation target, as its console shows it (Issue #283, ADR-0077).
 *
 * <p>Per seat, never per hull: the token is the seat's own opaque handle for the contact and means
 * nothing to anyone else, and the range is the seat's own belief about it. It travels on the
 * per-observer bridge readout for exactly that reason, and only inside a Helm projection a
 * FLIGHT-holding seat receives.
 *
 * @param contactToken the seat's own contact token value, positive
 * @param rangeMetres the believed range in whole metres, or {@link #UNRESOLVED} when the seat can no
 *     longer navigate by the contact it selected
 */
public record NavTargetProjection(long contactToken, int rangeMetres) {

    /** The range a selection reads when the seat has lost what it selected. */
    public static final int UNRESOLVED = -1;

    public NavTargetProjection {
        if (contactToken <= 0L) {
            throw new IllegalArgumentException("contact token must be positive, got " + contactToken);
        }
        if (rangeMetres < UNRESOLVED) {
            throw new IllegalArgumentException("range must be non-negative or UNRESOLVED, got " + rangeMetres);
        }
    }

    /**
     * Whether the seat can still navigate by it.
     *
     * @return false once it has been lost
     */
    public boolean resolved() {
        return rangeMetres != UNRESOLVED;
    }
}
