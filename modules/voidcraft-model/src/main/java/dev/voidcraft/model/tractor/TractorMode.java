package dev.voidcraft.model.tractor;

/**
 * What a crew asks a tractor emitter to do (ADR-0072, ADR-0081).
 *
 * <p>A desired state, not an action: the newest mode for an emitter supersedes an older one that
 * has not drained, exactly as a point-defense mode does. {@link #RELEASE} is the one mode that ends a
 * link rather than shaping it.
 *
 * <p><b>Declaration order is wire order.</b> {@link #TOW} and {@link #DOCK} were appended after
 * {@link #RELEASE} (ADR-0081), so every ordinal a journal, packet or readiness row already carried keeps
 * its meaning.
 */
public enum TractorMode {

    /** Keep the target where it is relative to this ship: the commanded length is fixed. */
    HOLD,

    /** Reel the target in to the tuning's minimum standoff, then hold it there. */
    PULL,

    /** Reel the target out to nine tenths of range, then let go with {@code PUSHED_CLEAR}. */
    PUSH,

    /** Let go. A link released this way ends as {@code RELEASED_BY_CREW}, which is not a fault. */
    RELEASE,

    /**
     * Keep the target on a tether at the crew's tow length (ADR-0081 D2): the beam acts only while the
     * target stands beyond that length, along the beam — pulling it in and damping its motion along it — and
     * leaves its attitude and its swing across the beam free, so a towed hull trails and swings behind a
     * turning ship.
     */
    TOW,

    /**
     * Lead the target to a dock point on this ship, such as a hangar bay's dock cell, turn it to the
     * dock's attitude, and hold it there (ADR-0081 D3).
     */
    DOCK;

    /**
     * Whether this mode asks the emitter to hold something.
     *
     * @return true for every mode but {@link #RELEASE}
     */
    public boolean engages() {
        return this != RELEASE;
    }

    /**
     * Whether a latched link in this mode still breaks when its target leaves the emitter's hold cone.
     * The cone governs acquisition only for a hold, a tow or a dock (ADR-0081 D2): a ship that turns its
     * emitter away from what it holds keeps it. A pull and a push still reel along the emitter's own
     * axis, and keep the cone.
     *
     * @return true for {@link #PULL} and {@link #PUSH}
     */
    public boolean keepsHoldCone() {
        return this == PULL || this == PUSH;
    }
}
