package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * The mutable state of one installed sensor array.
 *
 * <p>Live state, not persisted state. Only the commanded mode survives a restart, on
 * {@link SensorExtension}; heat and the revisit countdown are held in the sweep's own
 * {@code SensorArrayRuntime} and start cold, because persisting a value that changes every tick
 * would mean a component mutation — and a dirty ship — twenty times a second for every dish on
 * every hull. The mode is carried here alongside them so that one value describes what an array is
 * doing without the caller having to hold two.
 *
 * @param mode what the array is currently doing
 * @param heat accumulated heat, non-negative and compared against the tuning's limit
 * @param ticksUntilSweep ticks remaining before this array may observe again, non-negative
 */
public record SensorArrayState(SensorMode mode, int heat, int ticksUntilSweep) {

    public SensorArrayState {
        Objects.requireNonNull(mode, "mode");
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (ticksUntilSweep < 0) {
            throw new IllegalArgumentException(
                    "ticks until sweep must not be negative, got " + ticksUntilSweep);
        }
    }

    /**
     * A cool, ready array in one mode.
     *
     * @param mode the mode
     * @return the state
     */
    public static SensorArrayState idle(SensorMode mode) {
        return new SensorArrayState(mode, 0, 0);
    }

    /**
     * This state in a different mode, keeping heat and the revisit countdown.
     *
     * <p>Switching mode does not shed heat or reset the countdown. Otherwise a crew could run an
     * array indefinitely at {@link SensorMode#FOCUSED} by toggling to {@link SensorMode#PASSIVE}
     * and back every tick, which turns the heat budget into a button-mashing exercise.
     *
     * @param next the new mode
     * @return the updated state
     */
    public SensorArrayState inMode(SensorMode next) {
        Objects.requireNonNull(next, "next");
        return new SensorArrayState(next, heat, ticksUntilSweep);
    }

    /**
     * This state one tick later, with no sweep taken.
     *
     * @param tuning the array's tuning, which owns the cooling rate
     * @return the cooled state
     */
    public SensorArrayState cooled(SensorArrayTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        return new SensorArrayState(
                mode, Math.max(0, heat - tuning.coolingPerTick()), Math.max(0, ticksUntilSweep - 1));
    }

    /**
     * This state after taking one sweep.
     *
     * @param tuning the array's tuning, which owns the heat and the revisit interval
     * @param revisitIntervalTicks the mode-adjusted interval before the next sweep
     * @return the heated state
     */
    public SensorArrayState swept(SensorArrayTuning tuning, int revisitIntervalTicks) {
        Objects.requireNonNull(tuning, "tuning");
        if (revisitIntervalTicks < 1) {
            throw new IllegalArgumentException(
                    "revisit interval must be positive, got " + revisitIntervalTicks);
        }
        int added = (int) ((long) tuning.heatPerSweep() * mode.heatPermille() / 1000L);
        return new SensorArrayState(mode, heat + added, revisitIntervalTicks);
    }
}
