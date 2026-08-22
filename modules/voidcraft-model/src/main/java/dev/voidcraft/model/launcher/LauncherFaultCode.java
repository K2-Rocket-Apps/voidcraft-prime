package dev.voidcraft.model.launcher;

/** Why a launch or charge request was refused. */
public enum LauncherFaultCode {
    /** The named launcher component does not exist on this ship. */
    LAUNCHER_UNKNOWN,
    /** The launcher is neither OPERATIONAL nor DEGRADED (INOPERATIVE or DESTROYED). */
    INOPERATIVE,
    /** The launcher launched too recently. */
    ON_COOLDOWN,
    /** Heat is at or above the tripping threshold. */
    OVERHEATED,
    /** The requested aim direction is outside the launcher's arc tolerance. */
    OUT_OF_ARC,
    /** The magazine has no rounds loaded. */
    MAGAZINE_EMPTY,
    /** The loaded round requires guidance (a lock/target) that is not currently available. */
    NO_TARGET_FOR_GUIDED_ROUND
}
