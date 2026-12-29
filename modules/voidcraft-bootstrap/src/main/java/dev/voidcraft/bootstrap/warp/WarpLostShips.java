package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Which ships at warp are gone from the world for good (deleted), and not only unloaded: a warp is flown by her ship,
 * so one with no ship would never end. Seen live (2026-12-28): a scenario stopped in transit deleted its ship, and her
 * crew were told four times a second, for as long as the server ran, that they were still at warp.
 */
final class WarpLostShips {

    /** How many looks in a row she must be missing, so that a world still settling is never taken for a loss. */
    static final int LOOKS = 10;

    private final Map<ShipKey, Integer> missing = new HashMap<>();

    /**
     * One look, once a tick.
     *
     * @param warping the ships at warp now
     * @param exists whether the world still has a ship, loaded or not
     * @return those that are gone; each is named once
     */
    List<ShipKey> look(Collection<ShipKey> warping, Predicate<ShipKey> exists) {
        missing.keySet().retainAll(warping);
        List<ShipKey> gone = new ArrayList<>();
        for (ShipKey ship : warping) {
            if (exists.test(ship)) {
                missing.remove(ship);
            } else if (missing.merge(ship, 1, Integer::sum) >= LOOKS) {
                missing.remove(ship);
                gone.add(ship);
            }
        }
        return gone;
    }
}
