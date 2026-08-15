package dev.voidcraft.model.station;

/**
 * Whether a command kind may be superseded by a newer one of the same kind.
 *
 * <p>ADR-0002 Decision D5: "Losing one of two weapon-fire requests is not the same as losing one
 * of two throttle settings." Coalescing is therefore a property of the kind, declared once at
 * registration, and never a runtime decision about how full a queue happens to be.
 */
public enum CommandDisposition {

    /**
     * An idempotent desired state — throttle, heading, power priority, shield allocation. A newer
     * envelope of the same kind from the same session replaces an undrained older one, and the
     * older one is acknowledged {@code SUPERSEDED} in the same tick.
     */
    DESIRED_STATE,

    /**
     * A discrete action — fire, lock, door, repair, scan, warp, breaker throw. Never coalesces; a
     * full action queue refuses new work rather than dropping queued work.
     */
    ACTION
}
