package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * How long a ship's computer may be out before what it holds is given up (ADR-0141 D2): a moment's power dip to her
 * core, a tick of shortfall in the allocator, must not end every course and beam she was flying for her crew. The
 * computer refuses new orders the moment it is out; only the consoles it already holds and its seat wait out the grace.
 *
 * <p>Server thread only. One entry per ship that is out now: removed when she works again, or half a minute on, when
 * nothing holds anything of hers any more and nothing asks.
 */
final class OutageGrace {

    /** Two seconds. */
    static final long GRACE_TICKS = 40;
    private static final long FORGET_TICKS = 600;

    private final Predicate<ShipKey> operational;
    private final Map<ShipKey, Long> outSince = new HashMap<>();
    private long now = Long.MIN_VALUE;

    /**
     * @param operational whether a ship's computer works this tick
     */
    OutageGrace(Predicate<ShipKey> operational) {
        this.operational = Objects.requireNonNull(operational, "operational");
    }

    /**
     * @param tick the tick the next answers are for
     */
    void advance(long tick) {
        now = tick;
        outSince.values().removeIf(since -> tick - since > FORGET_TICKS);
    }

    /**
     * @param ship the ship
     * @return true while her computer works, or has been out for less than {@link #GRACE_TICKS}
     */
    boolean holds(ShipKey ship) {
        if (operational.test(ship)) {
            outSince.remove(ship);
            return true;
        }
        if (now == Long.MIN_VALUE) {
            // Before the first tick there is no clock to measure an outage by: out is out.
            return false;
        }
        long since = outSince.computeIfAbsent(ship, out -> now);
        return now - since < GRACE_TICKS;
    }

    /** @return how many ships are within their grace, for boundedness checks */
    int size() {
        return outSince.size();
    }
}
