package dev.voidcraft.model.launcher;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * @param heat accumulated heat, non-negative
 * @param cooldownRemainingTicks ticks until another launch may be requested
 * @param alarmLevel the thermal severity derived from heat by {@code LauncherPowerHeatMath}
 * @param powered whether the last committed allocation served this tube its whole launch power
 *     (Issue #239): a tube is charged to launch only by power actually delivered, and spends that
 *     charge when it launches
 */
public record LauncherState(int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel, boolean powered) {

    public LauncherState {
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (cooldownRemainingTicks < 0) {
            throw new IllegalArgumentException(
                    "cooldownRemainingTicks must not be negative, got " + cooldownRemainingTicks);
        }
    }

    /**
     * A tube that has not been served its launch power: the state of every tube on the tick it is
     * registered, on the tick it launches, and for as long as it is cycling.
     *
     * @param heat accumulated heat
     * @param cooldownRemainingTicks ticks until another launch may be requested
     * @param alarmLevel the thermal severity
     */
    public LauncherState(int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel) {
        this(heat, cooldownRemainingTicks, alarmLevel, false);
    }

    /**
     * A freshly registered launcher: cold, off cooldown, and not yet served its launch power.
     *
     * <p>Unlike {@code WeaponState.initial()}, there is no capacitor charge to start empty — a
     * launcher does not store shot energy across ticks; see the design note on {@link
     * LauncherPowerHeatMath#demand}. It is not {@link #powered()} until an allocation has served it.
     */
    public static LauncherState initial() {
        return new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL);
    }
}
