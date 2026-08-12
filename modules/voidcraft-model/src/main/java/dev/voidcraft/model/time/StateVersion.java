package dev.voidcraft.model.time;

/**
 * A monotonic version over one aggregate of authoritative state.
 *
 * <p>ADR-0002 Decision D6 requires every presentation, audio, and alert event to carry "the exact
 * aggregate versions immediately before and after that individual committed mutation", captured at
 * mutation time. This is that number.
 *
 * <p>It is explicitly <i>not</i> the token a client echoes for command freshness. A solver rewrites
 * derived values every tick, so a client with any latency at all could never match an aggregate
 * version; ADR-0002 rejected exactly that design. {@link ControlVersion} is the token that moves
 * slowly enough to be matched.
 *
 * @param value the version, non-negative and only ever increasing for a given aggregate
 */
public record StateVersion(long value) {

    /** The version an aggregate has before it has ever been mutated. */
    public static final StateVersion INITIAL = new StateVersion(0L);

    public StateVersion {
        if (value < 0L) {
            throw new IllegalArgumentException("state version must not be negative, got " + value);
        }
    }

    /**
     * The next version.
     *
     * @return this version plus one
     */
    public StateVersion next() {
        return new StateVersion(Math.addExact(value, 1L));
    }

    /**
     * Whether this version is strictly later than another.
     *
     * @param other the version to compare against
     * @return true when this version is newer
     */
    public boolean isNewerThan(StateVersion other) {
        return value > other.value;
    }
}
