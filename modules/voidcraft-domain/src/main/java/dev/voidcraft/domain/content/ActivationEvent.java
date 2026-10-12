package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationState;
import java.util.Objects;

/**
 * One change of an object's activation, for diagnostics and the log (ADR-0109 D6): every deferral and every
 * eviction is one of these, with its cause.
 *
 * @param tick when it happened
 * @param key which object
 * @param from the state it left; {@code DISTANT} for an object that had no entry
 * @param to the state it entered; {@code DISTANT} for an object released or no longer wanted
 * @param cause why
 * @param detail what the cause does not say, never null
 * @param failure what was thrown, with its stack, for the one event that tells of a failed build; null for every
 *     other
 */
public record ActivationEvent(long tick, CelestialKey key, ActivationState from, ActivationState to,
        ActivationCause cause, String detail, RuntimeException failure) {

    /** An event that nothing was thrown for. */
    public ActivationEvent(long tick, CelestialKey key, ActivationState from, ActivationState to,
            ActivationCause cause, String detail) {
        this(tick, key, from, to, cause, detail, null);
    }

    public ActivationEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(detail, "detail");
    }

    /** @return whether this is an object being wanted and not admitted */
    public boolean isDeferral() {
        return to == ActivationState.DEFERRED;
    }

    /** @return whether this is a build that has started waiting for a player or a hull to move out of its way */
    public boolean isOccupancyStall() {
        return cause == ActivationCause.OCCUPIED;
    }

    /** @return whether this is an object released to make room */
    public boolean isEviction() {
        return cause == ActivationCause.CAP_EVICTED;
    }
}
