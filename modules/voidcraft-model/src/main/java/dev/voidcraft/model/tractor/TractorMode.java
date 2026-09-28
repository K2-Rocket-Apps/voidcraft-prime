package dev.voidcraft.model.tractor;

/**
 * What a crew asks a tractor emitter to do (ADR-0072).
 *
 * <p>A desired state, not an action: the newest mode for an emitter supersedes an older one that
 * has not drained, exactly as a point-defense mode does. {@link #RELEASE} is the one mode that ends a
 * link rather than shaping it.
 */
public enum TractorMode {

    /** Keep the target where it is relative to this ship: the commanded length is fixed. */
    HOLD,

    /** Reel the target in to the tuning's minimum standoff, then hold it there. */
    PULL,

    /** Reel the target out to nine tenths of range, then let go with {@code PUSHED_CLEAR}. */
    PUSH,

    /** Let go. A link released this way ends as {@code RELEASED_BY_CREW}, which is not a fault. */
    RELEASE;

    /**
     * Whether this mode asks the emitter to hold something.
     *
     * @return true for {@link #HOLD}, {@link #PULL} and {@link #PUSH}
     */
    public boolean engages() {
        return this != RELEASE;
    }
}
