package dev.voidcraft.model.pointdefense;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * @param heat accumulated heat, non-negative
 * @param cooldownRemainingTicks ticks until another engagement may be requested
 * @param alarmLevel the thermal severity derived from heat by the mount's tuning
 * @param mode whether this mount currently engages automatically, only on manual order, or not at
 *     all
 */
public record PointDefenseState(
        int heat, int cooldownRemainingTicks, ThermalAlarmLevel alarmLevel, PointDefenseMode mode) {

    public PointDefenseState {
        Objects.requireNonNull(alarmLevel, "alarmLevel");
        Objects.requireNonNull(mode, "mode");
        if (heat < 0) {
            throw new IllegalArgumentException("heat must not be negative, got " + heat);
        }
        if (cooldownRemainingTicks < 0) {
            throw new IllegalArgumentException(
                    "cooldownRemainingTicks must not be negative, got " + cooldownRemainingTicks);
        }
    }

    /**
     * A freshly registered point-defense mount: cold, off cooldown.
     *
     * <p>Defaults to {@link PointDefenseMode#AUTO}. Nothing upstream of this task pins a starting
     * mode, and a point-defense mount that silently ignores every incoming threat until a player
     * finds its manual toggle is a worse default for a defensive system than one that engages
     * immediately; a player who wants it off can still switch it there.
     *
     * @return the initial state
     */
    public static PointDefenseState initial() {
        return new PointDefenseState(0, 0, ThermalAlarmLevel.NOMINAL, PointDefenseMode.AUTO);
    }
}
