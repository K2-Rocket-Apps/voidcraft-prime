package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ADR-0194: a developer's shortened trip, for looking only. {@code /voidcraftdev warp <ship> trip <percent>} scales the
 * charge and the transit the drive reckons for one ship, so the {@code galaxy-crossing} scenario's forty light years
 * can be watched in about a minute. It changes how long things take and nothing else: her route, her refusals, her
 * heat and her recovery are the drive's own.
 *
 * <p>Nothing of it is saved. A restart flies her at the real length again, except that a transit already begun keeps
 * the length her record was given when she engaged ({@code WarpRecord.transitTicks}), as every transit does.
 */
public final class WarpTripScale {

    /** The real length. */
    public static final int FULL = 100;

    private final Map<ShipKey, Integer> percent = new ConcurrentHashMap<>();

    /**
     * @param ship a ship
     * @param percent how much of the real length she is flown, 1 to 100; 100 is the real length again
     * @return what the developer is told
     * @throws IllegalArgumentException outside 1 to 100
     */
    public String set(ShipKey ship, int percent) {
        Objects.requireNonNull(ship, "ship");
        if (percent < 1 || percent > FULL) {
            throw new IllegalArgumentException("a trip is 1 to 100 percent of its real length, not " + percent);
        }
        if (percent == FULL) {
            this.percent.remove(ship);
            return "ship " + ship.value() + " is flown at the real length again";
        }
        this.percent.put(ship, percent);
        return "ship " + ship.value() + "'s charge and transit are " + percent + "% of their real length, for looking"
                + " only; not saved, so a restart flies her at the real length again";
    }

    /**
     * @param ship a ship
     * @return how much of the real length she is flown, 100 unless it was shortened
     */
    public int percent(ShipKey ship) {
        return percent.getOrDefault(ship, FULL);
    }

    /**
     * @param ship a ship
     * @param ticks her transit at the real length
     * @return her transit as she is flown: never shortened to nothing, and none stays none
     */
    public long transit(ShipKey ship, long ticks) {
        return scaled(ticks, percent(ship));
    }

    /**
     * @param ship a ship
     * @param wattTicks the charge her field needs at the real length
     * @return the charge as she is flown
     */
    public long charge(ShipKey ship, long wattTicks) {
        return scaled(wattTicks, percent(ship));
    }

    /** @param ship a ship that is gone */
    public void forget(ShipKey ship) {
        percent.remove(ship);
    }

    /** Rounded up, so that a shortened trip is never shorter than its scale gives, and without overflow. */
    private static long scaled(long value, int percent) {
        if (value <= 0 || percent >= FULL) {
            return value;
        }
        long whole = value / FULL * percent;
        long part = (value % FULL * percent + FULL - 1) / FULL;
        return Math.max(1, whole + part);
    }
}
