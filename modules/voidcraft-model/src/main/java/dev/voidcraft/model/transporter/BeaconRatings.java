package dev.voidcraft.model.transporter;

/**
 * A transport beacon's cell (plan section 5.9, ADR-0152 Amendment 23; PROPOSED values). Energy is counted in milli
 * watt-ticks so the drain of a beacon transmitting for ten minutes is a whole number a tick.
 */
public final class BeaconRatings {

    /** The cell's capacity, watt-ticks: 4,000. */
    public static final long CELL_WATT_TICKS = 4_000;
    /** The cell's capacity, milli watt-ticks. */
    public static final long CELL_MILLI = CELL_WATT_TICKS * 1_000;
    /** How long a full cell transmits unpowered, ticks: ten minutes. */
    public static final long UNPOWERED_TICKS = 12_000;
    /** The drain while transmitting, milli watt-ticks a tick. */
    public static final long DRAIN_MILLI_PER_TICK = CELL_MILLI / UNPOWERED_TICKS;
    /** What a ship's beacon asks of her power while its cell is below full, watts. */
    public static final int CHARGE_WATTS = 20;
    /** Below this share of its cell a beacon shows LOW CELL. */
    public static final double LOW_SHARE = 0.2;

    private BeaconRatings() {
    }

    /**
     * @param milli a cell's energy
     * @return it clamped to the cell
     */
    public static long clamp(long milli) {
        return Math.max(0, Math.min(CELL_MILLI, milli));
    }

    /**
     * @param milli a cell's energy
     * @return its share of the cell, 0 to 1000
     */
    public static int permille(long milli) {
        return (int) (clamp(milli) * 1000 / CELL_MILLI);
    }
}
