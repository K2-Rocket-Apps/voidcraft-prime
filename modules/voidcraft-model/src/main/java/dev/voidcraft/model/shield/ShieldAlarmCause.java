package dev.voidcraft.model.shield;

/** The dominant condition behind a shield region's alarm level. */
public enum ShieldAlarmCause {

    /** No alarm condition. */
    NONE,

    /** Stored heat crossed a threshold. */
    HEAT,

    /** Accumulated overcharge stress crossed a threshold. */
    OVERCHARGE_STRESS,

    /** The region has no operational emitter and cannot operate. */
    NO_EMITTERS
}
