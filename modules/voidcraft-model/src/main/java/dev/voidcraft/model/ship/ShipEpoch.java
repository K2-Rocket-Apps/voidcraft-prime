package dev.voidcraft.model.ship;

/**
 * A ship's lifecycle-transition counter.
 *
 * <p>ADR-0002 bumps the epoch on <b>every</b> lifecycle transition, not once per load, so an
 * ordinary unload-and-reload advances it several times. What the contract needs is that it never
 * goes backwards and never repeats — that is what makes a stale reference detectable — rather than
 * that it counts incarnations. Epoch-based rejection is what keeps a late physics frame harmless
 * when Valkyrien Skies publishes no unload event and Voidcraft is forbidden to join the physics
 * thread.
 *
 * @param value the transition number, starting at one and only ever increasing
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
     * The epoch after one lifecycle transition.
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
