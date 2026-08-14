package dev.voidcraft.model.shield;

/**
 * What to do with an impact whose normalised offset is outside the field box but inside the
 * far-field bound.
 */
public enum ShieldOutsidePolicy {

    /** Still pick the dominant-axis region (the side of the ship the point is on). */
    CLASSIFY,

    /** Refuse with {@code INVALID_IMPACT}. */
    REFUSE
}
