package dev.voidcraft.model.power;

/**
 * The dominant condition behind a reactor's alarm, in descending precedence order.
 *
 * <p>One cause is reported per reactor per tick — the first of these that applies — so alarms
 * stay bounded and a diagnostic can still name why the reactor is in its current state.
 */
public enum ReactorAlarmCause {

    /** Heat at or above the damage threshold; the component is losing health. */
    THERMAL_DAMAGE,

    /** Heat at or above the critical threshold. */
    THERMAL_CRITICAL,

    /** Heat at or above the warning threshold. */
    THERMAL_WARNING,

    /** The reactor is scrammed; decay heat may still be arriving. */
    SCRAMMED,

    /** The restart sequence is counting down. */
    RESTARTING,

    /** No coolant remains; only passive removal applies. */
    COOLANT_EXHAUSTED,

    /** Cooling paths are partially damaged; removal is proportionally reduced. */
    COOLING_DEGRADED,

    /** No alarm condition applies. */
    NONE
}
