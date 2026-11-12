package dev.voidcraft.model.launcher;

/** Why a launch or charge request was refused. */
public enum LauncherFaultCode {
    /**
     * The named launcher component does not exist on this ship, no magazine feeds it, or the
     * request's origin was not trusted.
     *
     * <p>All three cases share this one code, the same convention {@code
     * PointDefenseFaultCode.MOUNT_UNKNOWN} and {@code WeaponFaultCode.WEAPON_UNKNOWN} document for
     * themselves: an untrusted origin, a missing mount, and a mount nothing can feed are all "there
     * is nothing here this caller may launch from," distinguished only by the fault's free-text
     * detail, never by control flow.
     */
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
    NO_TARGET_FOR_GUIDED_ROUND,

    /**
     * The launcher's class cannot fire this munition (Issue #271): a light launcher is a missile
     * rack and a capital launcher a heavy torpedo tube. Refused before anything is spent, like
     * every other code here. Appended last so every ordinal a readiness codec already carries
     * keeps its meaning.
     */
    MUNITION_UNSUPPORTED,

    /**
     * The tube was not served its whole launch power by the last committed allocation (Issue #239):
     * its network has no generation, a breaker isolates it, or its plant is destroyed. Refused
     * before anything is spent. Appended last so every ordinal a readiness codec already carries
     * keeps its meaning.
     */
    UNPOWERED,

    /** The ship is under a full cloak (ADR-0148). Refused before anything is spent. Appended. */
    CLOAKED,

    /** A stealth field has just dropped and the hull is settling (ADR-0148). Appended. */
    STEALTH_RECOVERY
}
