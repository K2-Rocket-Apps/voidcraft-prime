package dev.voidcraft.model.sensor;

/**
 * Where one contact sits in its lifecycle for one observer.
 *
 * <p>The states exist so that "the observer stopped seeing it" is a sequence of decisions with
 * names rather than a boolean that flips. A track that misses an observation is not lost; it is
 * degraded, then stale, then lost, then eventually forgotten — and each step is what a client is
 * told, so a stale marker on a display is authoritative rather than a rendering guess.
 *
 * <p>{@link #UNDETECTED} and {@link #DROPPED} are the two states that never reach a client.
 * The first has nothing to say and the second no longer exists.
 */
public enum ContactState {

    /** No contact. The state a target occupies before the first detection and after eviction. */
    UNDETECTED,

    /** Detected this tick, not yet held long enough to be a track. */
    ACQUIRING,

    /** Held, refreshed within the expected interval. */
    TRACKED,

    /** Missed refreshes; still plotted, with falling confidence and shedding scan depth. */
    DEGRADED,

    /** Long past refresh. Plotted as a memory, explicitly marked stale. */
    STALE,

    /** No longer plotted as a position. Retained only so reacquisition is cheaper than acquisition. */
    LOST,

    /** Evicted from the observer's set. Terminal. */
    DROPPED;

    /**
     * Whether a contact in this state is disclosed to its observer at all.
     *
     * @return true for the four states a client may be told about
     */
    public boolean projectable() {
        return this == ACQUIRING || this == TRACKED || this == DEGRADED || this == STALE
                || this == LOST;
    }

    /**
     * Whether a contact in this state still carries a plotted estimate.
     *
     * @return true when position and velocity are meaningful
     */
    public boolean plotted() {
        return this == ACQUIRING || this == TRACKED || this == DEGRADED || this == STALE;
    }
}
