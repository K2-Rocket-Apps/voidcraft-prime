package dev.voidcraft.model.tractor;

/**
 * Where a visible tractor beam is in its life, as a watching client is told it (ADR-0073).
 *
 * <p>Only what is visible from outside rides the wire: a beam that holds, one that snapped, and one
 * that was let go. <em>Why</em> it snapped — overload, a shield, power, heat — is a fault only the
 * source's own crew is told, through {@code inspect tractor} and the {@code TRACTOR_LOST} alert.
 */
public enum TractorBeamPhase {

    /** The beam holds its target. */
    HELD,

    /** The beam broke on a fault. A watching client plays the snap and lets the beam fade. */
    BROKEN,

    /** The crew let go, or a push carried the target clear. The beam fades without a sound. */
    RELEASED;

    /**
     * The phase an ended link is shown with.
     *
     * @param code why it ended
     * @return {@link #BROKEN} for a fault, {@link #RELEASED} for the two deliberate ends
     */
    public static TractorBeamPhase endedBy(TractorFaultCode code) {
        return code.isFault() ? BROKEN : RELEASED;
    }

    /** @return whether the beam is gone and only fading */
    public boolean ended() {
        return this != HELD;
    }
}
