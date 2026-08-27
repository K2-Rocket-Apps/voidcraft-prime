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
    COMMIT_REFUSED
}
