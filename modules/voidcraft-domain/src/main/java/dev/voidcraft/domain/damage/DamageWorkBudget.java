package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageConfig;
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
 * <p>This is game-thread state. It is not synchronised, and it is not meant to be.
 */
public final class DamageWorkBudget {

    private final int unitsPerTick;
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

    /** Opens a new tick. */
    public void beginTick() {
        unitsUsed = 0;
        deferred = 0;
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
