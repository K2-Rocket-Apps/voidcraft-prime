package dev.voidcraft.model.sensor;

/**
 * How much an observer's knowledge of a contact is worth, in permille.
 *
 * <p>Permille rather than a float because confidence is compared, decayed, and persisted, and
 * every one of those is exact on an integer and approximate on a double. The repository already
 * carries shield bypass and absorption in permille for the same reason.
 *
 * <p>Confidence is not a probability of the contact existing. It is how far the observer's
 * believed values may have drifted from what a fresh observation would report — which is why it
 * falls with age even when nothing about the target changed.
 *
 * @param permille the confidence, 0 to 1000 inclusive
 */
public record Confidence(int permille) {

    /** No confidence: the observer remembers a contact and trusts none of its detail. */
    public static final Confidence NONE = new Confidence(0);

    /** Full confidence: this tick's own observation. */
    public static final Confidence FULL = new Confidence(1000);

    public Confidence {
        if (permille < 0 || permille > 1000) {
            throw new IllegalArgumentException("confidence must be 0..1000 permille, got " + permille);
        }
    }

    /**
     * This confidence reduced by an amount, saturating at zero.
     *
     * @param amountPermille how much to remove, non-negative
     * @return the reduced confidence
     */
    public Confidence decayedBy(int amountPermille) {
        if (amountPermille < 0) {
            throw new IllegalArgumentException("decay must not be negative, got " + amountPermille);
        }
        return new Confidence(Math.max(0, permille - amountPermille));
    }

    /**
     * The higher of this confidence and another. A fresh observation raises confidence; it never
     * lowers one the observer already earned in the same tick.
     *
     * @param other the other confidence
     * @return the higher of the two
     */
    public Confidence raisedTo(Confidence other) {
        return other.permille > permille ? other : this;
    }

    /**
     * Whether this confidence is at least a threshold.
     *
     * @param threshold the threshold
     * @return true when this confidence is no lower
     */
    public boolean atLeast(Confidence threshold) {
        return permille >= threshold.permille;
    }
}
