package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * The server-wide total-work ceiling for damage commits in one tick.
 *
 * <p>Per-ship budgets bound one ship. They say nothing about a hundred ships being shot at once,
 * which is the shape of the {@code damage-burst} fixture, so Issue #23's performance clause also
 * asks for a total-work limit. One instance of this is shared by every ship's pipeline; each
 * admission asks it for room before it accepts a plan, and the first plan of a tick is admitted
 * even when the total is already spent so that no ship can be starved out of forward progress by
 * ships that resolved earlier in the same tick.
 *
 * <p>The reset is driven by the tick stamp rather than by a separate call, and it is idempotent:
 * every ship's {@code beginTick} passes the same stamp, the first one to arrive in a new tick
 * clears the counters, and the rest are no-ops. Requiring a separate server-level call would have
 * meant the budget silently never reset if nobody made it — and a total-work limit that never
 * resets is not a per-tick budget, it is a one-shot that starves every ship after a few ticks.
 *
 * <p>This is game-thread state. It is not synchronised, and it is not meant to be.
 */
public final class DamageWorkBudget {

    private final int unitsPerTick;
    private java.util.Optional<TickStamp> currentTick = java.util.Optional.empty();
    private int unitsUsed;
    private int deferred;

    /**
     * @param config the server configuration whose total this enforces
     */
    public DamageWorkBudget(DamageConfig config) {
        this(Objects.requireNonNull(config, "config").serverUnitsPerTick());
    }

    /**
     * @param unitsPerTick the total mutation units all ships may commit in one tick
     */
    public DamageWorkBudget(int unitsPerTick) {
        if (unitsPerTick < 1) {
            throw new IllegalArgumentException("server units per tick must be positive");
        }
        this.unitsPerTick = unitsPerTick;
    }

    /**
     * Opens a tick, or does nothing if this tick is already open.
     *
     * @param tick the tick every ship's pipeline is entering
     */
    public void beginTick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        if (currentTick.map(tick::equals).orElse(false)) {
            return;
        }
        currentTick = java.util.Optional.of(tick);
        unitsUsed = 0;
        deferred = 0;
    }

    /**
     * The tick this budget is currently counting, empty before the first {@code beginTick}.
     *
     * @return the open tick
     */
    public java.util.Optional<TickStamp> currentTick() {
        return currentTick;
    }

    /**
     * Whether {@code units} still fit the server total.
     *
     * @param units the plan's mutation units
     * @return true when the plan may be admitted
     */
    public boolean fits(int units) {
        return Math.addExact(unitsUsed, units) <= unitsPerTick;
    }

    /**
     * Charge an admitted plan against the server total.
     *
     * @param units the plan's mutation units
     */
    public void charge(int units) {
        unitsUsed = Math.addExact(unitsUsed, units);
    }

    /** Counts one plan refused because the server total was spent. */
    public void countDeferred() {
        deferred++;
    }

    public int unitsPerTick() {
        return unitsPerTick;
    }

    public int unitsUsed() {
        return unitsUsed;
    }

    public int deferred() {
        return deferred;
    }
}
