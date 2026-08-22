package dev.voidcraft.model.sensor;

/**
 * How exactly one field is disclosed at one tier.
 *
 * <p>Precision is part of the disclosure decision, not a rendering choice. A client that receives
 * a bucket index cannot recover the value behind it, which is the difference between "the UI shows
 * a bar" and "the payload carries the number and the UI shows a bar".
 *
 * <p>The order is significant: {@link DisclosureMatrix} refuses a field whose precision falls as
 * the tier deepens, because a deeper scan that discloses less is a table error rather than a
 * design.
 */
public enum DisclosurePrecision {

    /** Not disclosed. No entry reaches the payload — not a null, not a zero, not a sentinel. */
    ABSENT,

    /** A boolean: the thing exists. Nothing about its magnitude. */
    EXISTENCE,

    /** A wide bucket index. Enough to sort contacts, not enough to aim. */
    COARSE,

    /** A narrow bucket index. Enough to make a tactical call, not enough to reconstruct. */
    BANDED,

    /** The value itself, as the server holds it. */
    EXACT;

    /**
     * Whether this precision discloses at least as much as another.
     *
     * @param other the precision to compare against
     * @return true when this precision is no coarser
     */
    public boolean atLeast(DisclosurePrecision other) {
        return ordinal() >= other.ordinal();
    }
}
