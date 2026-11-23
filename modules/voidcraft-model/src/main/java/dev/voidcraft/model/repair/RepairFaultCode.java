package dev.voidcraft.model.repair;

/** Named refusal or interruption reasons for a repair action. */
public enum RepairFaultCode {
    UNKNOWN_TASK,
    TASK_TARGET_MISMATCH,
    TASK_BUSY,
    ACTOR_UNAUTHORIZED,
    CONTEXT_REFUSED,
    OUT_OF_RANGE,
    TOOL_MISSING,
    MATERIAL_MISSING,
    PROTECTION_DENIED,
    HAZARD_UNSAFE,
    INTERRUPTED,
    STALE_TARGET,
    TARGET_NOT_REPAIRABLE,
    SHIP_UNAVAILABLE,
    COMMIT_REFUSED,
    /** A match holds the drone's ship: drones are disabled in Fleet Battle (spec section 13). */
    DRONE_FLEET_BATTLE_DISABLED,
    /** The work needs a higher equipment grade than the actor may repair (spec section 6). */
    GRADE_TOO_LOW
}
