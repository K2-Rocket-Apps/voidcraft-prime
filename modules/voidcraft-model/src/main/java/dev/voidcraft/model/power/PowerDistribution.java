package dev.voidcraft.model.power;

import java.util.Objects;

/**
 * How a ship's Helm divides her power between engines, shields and weapons, in pips (task #35, ADR-0098).
 *
 * <p>There are always {@link #TOTAL} pips, and each family holds between {@link #MIN_PIPS} and {@link #MAX_PIPS}.
 * {@link #BALANCED}, four each, is exactly how a ship ran before there was a distribution: every family's
 * {@link #factor} is then 1. A family's factor is its pips over four, so moving a pip from one family to another
 * gives the one a quarter more and the other a quarter less.
 *
 * <p>It is a lever, like the throttle: the ship's Helm keeps it between pilots, and only a retired ship forgets it.
 *
 * @param engines the engines' pips
 * @param shields the shields' pips
 * @param weapons the weapons' pips
 */
public record PowerDistribution(int engines, int shields, int weapons) {

    /** Pips in all. */
    public static final int TOTAL = 12;

    /** The fewest pips a family may hold: half its balanced share. */
    public static final int MIN_PIPS = 2;

    /** The most pips a family may hold: twice its balanced share. */
    public static final int MAX_PIPS = 8;

    /** A family's balanced share. */
    public static final int BALANCED_PIPS = TOTAL / 3;

    /** Four each: every factor 1, which is how every ship starts. */
    public static final PowerDistribution BALANCED =
            new PowerDistribution(BALANCED_PIPS, BALANCED_PIPS, BALANCED_PIPS);

    public PowerDistribution {
        check(engines, "engines");
        check(shields, "shields");
        check(weapons, "weapons");
        if (engines + shields + weapons != TOTAL) {
            throw new IllegalArgumentException("a distribution holds " + TOTAL + " pips, got "
                    + engines + "/" + shields + "/" + weapons);
        }
    }

    private static void check(int pips, String family) {
        if (pips < MIN_PIPS || pips > MAX_PIPS) {
            throw new IllegalArgumentException(family + " must hold " + MIN_PIPS + " to " + MAX_PIPS + " pips, got "
                    + pips);
        }
    }

    /**
     * @param family a family
     * @return its pips
     */
    public int pips(PowerFamily family) {
        return switch (Objects.requireNonNull(family, "family")) {
            case ENGINES -> engines;
            case SHIELDS -> shields;
            case WEAPONS -> weapons;
        };
    }

    /**
     * A family's multiplier on what it does with power: its pips over its balanced share.
     *
     * @param family a family
     * @return {@code 0.5} to {@code 2.0}; exactly 1 when balanced
     */
    public double factor(PowerFamily family) {
        return pips(family) / (double) BALANCED_PIPS;
    }

    /**
     * This distribution with one family set to a number of pips, the other two giving or taking the difference
     * in proportion to what they hold, each kept within its bounds.
     *
     * @param family the family the pilot moved
     * @param pips what they moved it to; pinned to {@link #MIN_PIPS}..{@link #MAX_PIPS}
     * @return the new distribution
     */
    public PowerDistribution with(PowerFamily family, int pips) {
        Objects.requireNonNull(family, "family");
        int set = Math.max(MIN_PIPS, Math.min(MAX_PIPS, pips));
        PowerFamily[] others = otherThan(family);
        int a = pips(others[0]);
        int b = pips(others[1]);
        int rest = TOTAL - set;
        // In proportion to what they held, rounded, then kept in bounds: rest is 4..10, so a split with both
        // in 2..8 always exists.
        int first = (int) Math.round(rest * (a / (double) (a + b)));
        first = Math.max(MIN_PIPS, Math.min(MAX_PIPS, first));
        int second = rest - first;
        if (second < MIN_PIPS) {
            second = MIN_PIPS;
            first = rest - second;
        } else if (second > MAX_PIPS) {
            second = MAX_PIPS;
            first = rest - second;
        }
        int[] next = new int[PowerFamily.values().length];
        next[family.ordinal()] = set;
        next[others[0].ordinal()] = first;
        next[others[1].ordinal()] = second;
        return new PowerDistribution(next[0], next[1], next[2]);
    }

    private static PowerFamily[] otherThan(PowerFamily family) {
        PowerFamily[] others = new PowerFamily[2];
        int index = 0;
        for (PowerFamily each : PowerFamily.values()) {
            if (each != family) {
                others[index++] = each;
            }
        }
        return others;
    }

    /** @return whether every family holds its balanced share */
    public boolean balanced() {
        return equals(BALANCED);
    }

    @Override
    public String toString() {
        return "E" + engines + " S" + shields + " W" + weapons;
    }
}
