package dev.voidcraft.model.bridge;

/**
 * Which subsystem an alert's causal state came from.
 *
 * <p>Only the subsystems Issue #19 has real authoritative state for are named here. Adding
 * Tactical, Science, or any other source without a real system behind it is exactly what the
 * issue's non-goals forbid — an alert source exists only once a system can cause it.
 */
public enum AlertSource {

    /** A reactor's output, mode, or generation ceiling. */
    POWER,

    /** A reactor's heat/coolant state, per {@link dev.voidcraft.model.power.ThermalAlarmLevel}. */
    THERMAL,

    /** A conduit network carrying more load than its rating. */
    NETWORK_OVERLOAD,

    /**
     * A shield region's trip, collapse, or Issue #22 frequency-warfare impact, per
     * {@link dev.voidcraft.model.shield.ShieldAlarmCause} and
     * {@link dev.voidcraft.model.shield.ShieldImpactSeverity}.
     */
    SHIELDS,

    /** An active Issue #30 pressure path or automatic-bulkhead failure. */
    ATMOSPHERE,

    /** A retained Issue #32 localized secondary hazard. */
    HAZARD
}
