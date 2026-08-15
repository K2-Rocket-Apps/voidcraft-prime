package dev.voidcraft.model.power;

/**
 * Severity of one reactor's thermal state, ordered so a higher ordinal is always worse.
 *
 * <p>ADR-0017 D4: {@link #CRITICAL} auto-scrams a protected reactor and {@link #DAMAGING} is the
 * only state that damages the component — entered only by ignoring the two earlier stages.
 */
public enum ThermalAlarmLevel {

    /** Below the warning threshold. */
    NOMINAL,

    /** At or above the warning threshold; coolant boils off while here. */
    WARNING,

    /** At or above the critical threshold; a protected reactor scrams. */
    CRITICAL,

    /** At or above the damage threshold; the reactor component loses health each tick. */
    DAMAGING
}
