package dev.voidcraft.domain.targeting;

/**
 * Why a designation produced no solution.
 *
 * <p>The constants are deliberately coarse on the side that could become an oracle.
 * {@link #CONTACT_UNAVAILABLE} covers "no such contact", "not yours", and "dropped", exactly as
 * ADR-0031 Decision D14 merged them for the query channel: a client that could distinguish them
 * could map another observer's contact set by asking.
 *
 * <p>{@link #SUBSYSTEM_NOT_ENTITLED} is separate, and safely so. It is a fact about the asker's own
 * role and their own disclosed knowledge — they can see which cells they hold — so naming it
 * discloses nothing about the target and saves an operator from silently aiming at the hull when
 * they asked for an engine.
 */
public enum TargetRefusal {

    /** The contact does not resolve for this observer, whatever the reason. */
    CONTACT_UNAVAILABLE,

    /** The contact is held but is not currently plotted, so there is nothing to aim at. */
    CONTACT_NOT_PLOTTED,

    /** The observer has not analysed this target, so it has no subsystems to name. */
    SUBSYSTEM_NOT_DISCOVERED,

    /** The observer's role does not disclose a cell for that subsystem, so they cannot aim at it. */
    SUBSYSTEM_NOT_ENTITLED,

    /** The subsystem was discovered but no longer exists on the target. */
    SUBSYSTEM_GONE
}
