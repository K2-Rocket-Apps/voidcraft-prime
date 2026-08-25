package dev.voidcraft.model.launcher;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * @param heat accumulated heat, non-negative
 * @param cooldownRemainingTicks ticks until another launch may be requested
 * @param alarmLevel the thermal severity derived from heat by {@code LauncherPowerHeatMath}
 */
public record LauncherState(int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel) {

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
     * A freshly registered launcher: cold, off cooldown.
     *
     * <p>Unlike {@code WeaponState.initial()}, there is no capacitor charge to start empty — a
     * launcher does not store shot energy across ticks; see the design note on {@link
     * LauncherPowerHeatMath#demand}.
     */
    public static LauncherState initial() {
        return new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL);
    }
}
