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

    /**
     * The named subsystem is not one this observer may aim at, for any reason.
     *
     * <p>Deliberately one constant where there were three. Separating "you never analysed this
     * target", "that index is outside what your analysis resolved", and "your role does not
     * disclose that subsystem" reads as helpful and is a probe: an observer walking the index space
     * learns how many subsystems the target has and which of them exist but are not theirs.
     * {@code SUBSYSTEM_INVENTORY} is analysis-tier and {@code SENSORS}-gated, so that is a count a
     * Tactical officer is never entitled to — and it arrived through the refusal rather than
     * through the matrix, which is exactly the shape ADR-0031 Decision D14 merged
     * {@code CONTACT_UNAVAILABLE} to prevent.
     */
    SUBSYSTEM_UNAVAILABLE
}
