package dev.voidcraft.contract.tactical;

/**
 * Why the mounts of one weapon bank that cannot fire now cannot, in one word a Tactical seat acts on
 * (Issue #272, ADR-0071): the reason most of them share.
 *
 * <p>Ordinals ride the readiness wire, so constants are appended, never inserted.
 */
public enum BankHold {
    /** Every mount in the bank would fire now. */
    NONE,
    /** Cycling from its last shot, or its capacitor still charging with power reaching it. */
    COOLING,
    /** A tube whose magazine is empty or missing. */
    RELOADING,
    /** A capacitor with no power reaching it at all. */
    NO_POWER,
    /** Tripped on heat. */
    OVERHEATED,
    /** Damaged, destroyed, switched off, or unable to fire what it holds. */
    OFFLINE
}
