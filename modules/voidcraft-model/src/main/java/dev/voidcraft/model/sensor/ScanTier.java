package dev.voidcraft.model.sensor;

/**
 * How deeply one observer has scanned one target.
 *
 * <p>The tiers are ordered and a contact only ever holds one of them. Depth is earned by
 * observation: a tier is never granted by proximity, by owning a better sensor, or by asking for
 * it. {@link DisclosureMatrix} maps each tier to the exact fields it discloses and at what
 * precision, so "better scan" means a defined set of new fields rather than "more detail".
 *
 * <p>{@link #NONE} is a real tier rather than a null: a contact whose depth has decayed away is
 * still a contact — the observer knows something is there and has stopped knowing what — and the
 * difference between that and never having seen it is what makes reacquisition cheaper than
 * acquisition.
 */
public enum ScanTier {

    /** Nothing has been earned. A contact at this tier discloses no field at all. */
    NONE,

    /** A detection: something is there, roughly where, roughly how big. */
    BASIC,

    /** A classification: estimated kinematics, and which major systems exist. */
    BETTER,

    /** An analysis: exact frequency, subsystem inventory and health, cargo, internal weakness. */
    DEEP;

    /**
     * Whether this tier is at least as deep as another.
     *
     * @param other the tier to compare against
     * @return true when this tier discloses everything {@code other} does
     */
    public boolean atLeast(ScanTier other) {
        return ordinal() >= other.ordinal();
    }

    /**
     * The next tier up, saturating at {@link #DEEP}.
     *
     * @return the deeper tier, or this one when already deepest
     */
    public ScanTier deeper() {
        return this == DEEP ? DEEP : values()[ordinal() + 1];
    }

    /**
     * The next tier down, saturating at {@link #NONE}.
     *
     * <p>Decay steps down one tier at a time rather than dropping to {@link #NONE}: a contact
     * whose deep analysis has gone stale still has a valid classification, and pretending
     * otherwise would make a single missed observation as expensive as losing the contact.
     *
     * @return the shallower tier, or this one when already shallowest
     */
    public ScanTier shallower() {
        return this == NONE ? NONE : values()[ordinal() - 1];
    }
}
