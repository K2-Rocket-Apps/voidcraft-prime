package dev.voidcraft.model.ship;

/**
 * A ship's incarnation counter.
 *
 * <p>ADR-0002 bumps the epoch on every lifecycle transition, and epoch-based rejection is what
 * makes a late physics frame harmless when Valkyrien Skies publishes no unload event and Voidcraft
 * is forbidden to join the physics thread. A stale reference therefore fails loudly rather than
 * operating on a ship that has been reloaded underneath it.
 *
 * @param value the incarnation number, starting at one and only ever increasing
 */
public record ShipEpoch(long value) {

    /** The epoch a ship is first tracked at. */
    public static final ShipEpoch INITIAL = new ShipEpoch(1L);

    public ShipEpoch {
        if (value <= 0L) {
            throw new IllegalArgumentException("ship epoch must be positive, got " + value);
        }
    }

    /**
     * The next incarnation.
     *
     * @return this epoch plus one
     */
    public ShipEpoch next() {
        return new ShipEpoch(Math.addExact(value, 1L));
    }

    /**
     * Whether this epoch is strictly later than another.
     *
     * @param other the epoch to compare against
     * @return true when this epoch supersedes {@code other}
     */
    public boolean isAfter(ShipEpoch other) {
        return value > other.value;
    }

    @Override
    public String toString() {
        return "epoch " + value;
    }
}
