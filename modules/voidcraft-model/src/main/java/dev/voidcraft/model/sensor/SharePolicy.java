package dev.voidcraft.model.sensor;

/**
 * How far one observer's contact may travel to other observers.
 *
 * <p>Sharing is a policy on the knowledge, not a property of the network. Widening it never
 * back-fills: an observer who joins the crew after a contact was acquired receives it from the
 * next share step, and an observer who leaves stops receiving it and keeps what they already had
 * as an ageing memory rather than losing it instantly, because knowledge a person already saw
 * cannot be unseen by a permission change.
 */
public enum SharePolicy {

    /** Only the acquiring observer. */
    PRIVATE,

    /** Every observer crewing the same ship. */
    CREW,

    /** Every observer crewing an allied ship. */
    ALLIANCE;

    /**
     * Whether this policy is at least as wide as another.
     *
     * @param other the policy to compare against
     * @return true when this policy reaches everyone {@code other} does
     */
    public boolean atLeast(SharePolicy other) {
        return ordinal() >= other.ordinal();
    }
}
