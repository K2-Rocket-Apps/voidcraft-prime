package dev.voidcraft.model.shield;

/**
 * What to do with an impact whose normalised offset is strictly inside the field box.
 *
 * <p>Configurable geometry, not a hidden default. {@link #CLASSIFY_BY_INCOMING} is the production
 * choice: a shot already inside still names the face it is travelling toward.
 */
public enum ShieldInteriorPolicy {

    /** Use {@code -incoming} when a non-zero incoming vector is present; otherwise the offset. */
    CLASSIFY_BY_INCOMING,

    /** Always use the half-extent-normalised offset, even at the origin. */
    CLASSIFY_BY_OFFSET,

    /** Refuse with {@code INVALID_IMPACT}. */
    REFUSE
}
