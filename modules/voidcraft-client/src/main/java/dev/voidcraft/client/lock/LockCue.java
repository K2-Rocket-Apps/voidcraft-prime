package dev.voidcraft.client.lock;

/**
 * The two moments in a lock's life a crew should hear, defined here so the sound that answers them
 * can be supplied later without deciding what they mean.
 *
 * <p>Each is raised by {@link LockTracker} on a <em>published transition</em>: two consecutive
 * reports for the same contact that disagree in the way the lock lifecycle says is an acquisition or
 * a loss. Neither is raised from a client-side prediction, and neither is raised the first time a
 * lock is seen, so joining a game with a lock already held is silent. Volume is not decided here: a
 * sink that plays a sample scales it through {@code AccessibilityConfig#scaleVolume}, the one
 * accessibility volume path.
 *
 * <p>There is deliberately no {@code CombatCue} member behind either. A {@code CombatCue} is
 * registered with a sound event, a subtitle, and a real sample, and the asset gate fails until all
 * three exist; the sample belongs to the combat audio pass, not to this change. When that pass
 * lands it implements a {@link LockCueSink} and adds the two members in the same change.
 */
public enum LockCue {

    /**
     * A lock converted from an acquisition: a published {@code ACQUIRING} followed by a published
     * {@code LOCKED} for the same contact. A degraded lock recovering is not an acquisition, and a
     * lock reacquired after a loss is, because it converts through {@code ACQUIRING} again.
     */
    LOCK_ACQUIRED,

    /**
     * A lock that was guiding stopped: a published {@code LOCKED} or {@code DEGRADED} followed by a
     * published {@code BROKEN}. An acquisition dying is not a lost lock, and a lock that simply
     * vanishes from the report is silent.
     *
     * <p><b>Not raised for a deliberate release.</b> Clearing or changing a designation also
     * retains and breaks the lock, but the server reports it with its own cause,
     * {@link dev.voidcraft.model.lock.LockCause#UNDESIGNATED}, distinct from a real signal loss
     * (Issue #182), and {@link LockTracker} does not raise this cue for it: a crew that let go on
     * purpose did not lose anything.
     */
    LOCK_LOST
}
