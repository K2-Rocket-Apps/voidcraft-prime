package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * The complete server-owned state of one reactor between ticks.
 *
 * <p>Everything here is an exact integer stock or a mode: derived quantities — requested watts,
 * alarms, per-tick heat flows — live on {@link ReactorTick} and are never persisted. Copy-with
 * methods keep the record immutable so a snapshot handed to persistence or a test cannot change
 * under its reader.
 *
 * @param mode the operating mode
 * @param ceilingWatts ramped output ceiling; zero outside RUNNING and SHUTTING_DOWN
 * @param targetWatts commanded output target, or {@link #TARGET_AUTO} to follow load
 * @param heat stored heat units
 * @param coolant stored coolant units
 * @param coolingDamagePermille injected cooling-path damage, 0 intact through 1000 severed
 * @param decayHeatPerTick heat still arriving each tick after a scram
 * @param restartTicksRemaining restart countdown; zero outside RESTARTING
 */
public record ReactorState(
        ReactorMode mode,
        int ceilingWatts,
        int targetWatts,
        int heat,
        int coolant,
        int coolingDamagePermille,
        int decayHeatPerTick,
        int restartTicksRemaining) {

    /** Sentinel target: follow utilized load plus the profile's headroom. */
    public static final int TARGET_AUTO = -1;

    public ReactorState {
        Objects.requireNonNull(mode, "mode");
        if (ceilingWatts < 0) {
            throw new IllegalArgumentException("ceiling must not be negative, got " + ceilingWatts);
        }
        if (targetWatts < TARGET_AUTO) {
            throw new IllegalArgumentException(
                    "target must be AUTO or non-negative, got " + targetWatts);
        }
        if (heat < 0 || coolant < 0 || decayHeatPerTick < 0 || restartTicksRemaining < 0) {
            throw new IllegalArgumentException("reactor stocks must not be negative");
        }
        if (coolingDamagePermille < 0 || coolingDamagePermille > 1000) {
            throw new IllegalArgumentException(
                    "cooling damage must be in [0, 1000], got " + coolingDamagePermille);
        }
    }

    /**
     * The as-built state a newly discovered generator adopts: running at declared capacity with
     * full coolant, no heat, and an automatic target.
     *
     * @param declaredCapacityWatts the node's declared capacity
     * @param profile the node's tuning profile
     * @return a running reactor
     */
    public static ReactorState initialRunning(int declaredCapacityWatts, ReactorProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return new ReactorState(
                ReactorMode.RUNNING, declaredCapacityWatts, TARGET_AUTO,
                0, profile.coolantMax(), 0, 0, 0);
    }

    /** A copy with a different mode. */
    public ReactorState withMode(ReactorMode nextMode) {
        return new ReactorState(nextMode, ceilingWatts, targetWatts, heat, coolant,
                coolingDamagePermille, decayHeatPerTick, restartTicksRemaining);
    }

    /** A copy with a different output ceiling. */
    public ReactorState withCeiling(int nextCeiling) {
        return new ReactorState(mode, nextCeiling, targetWatts, heat, coolant,
                coolingDamagePermille, decayHeatPerTick, restartTicksRemaining);
    }

    /** A copy with a different commanded target. */
    public ReactorState withTarget(int nextTarget) {
        return new ReactorState(mode, ceilingWatts, nextTarget, heat, coolant,
                coolingDamagePermille, decayHeatPerTick, restartTicksRemaining);
    }

    /** A copy with a different heat stock. */
    public ReactorState withHeat(int nextHeat) {
        return new ReactorState(mode, ceilingWatts, targetWatts, nextHeat, coolant,
                coolingDamagePermille, decayHeatPerTick, restartTicksRemaining);
    }

    /** A copy with a different coolant stock. */
    public ReactorState withCoolant(int nextCoolant) {
        return new ReactorState(mode, ceilingWatts, targetWatts, heat, nextCoolant,
                coolingDamagePermille, decayHeatPerTick, restartTicksRemaining);
    }

    /** A copy with a different cooling-damage per-mille. */
    public ReactorState withCoolingDamage(int nextPermille) {
        return new ReactorState(mode, ceilingWatts, targetWatts, heat, coolant,
                nextPermille, decayHeatPerTick, restartTicksRemaining);
    }
}
