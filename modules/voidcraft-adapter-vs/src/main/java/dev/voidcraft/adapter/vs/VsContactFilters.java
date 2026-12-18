package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.valkyrienskies.core.api.world.PhysLevel;

/**
 * ADR-0182. One physics-thread owner per simulation. Track only filters confirmed
 * by the engine, never requests or predicted collisions. The caller supplies
 * current bindings and is responsible for the coverage, defense and journal
 * checks before acquisition, and native shape and mass checks before release.
 * No engine object survives a callback.
 */
final class VsContactFilters {
    /** A null second handle denotes the dimension's ground body, never a missing ship. */
    record Pair(String dimension, long firstId, ShipHandle first, long secondId, ShipHandle second) {
        Pair {
            Objects.requireNonNull(dimension);
            Objects.requireNonNull(first);
            if (firstId == secondId || second != null && first.ship().equals(second.ship())) {
                throw new IllegalArgumentException("self contact");
            }
            if (second != null && firstId > secondId) {
                long id = firstId;
                firstId = secondId;
                secondId = id;
                ShipHandle handle = first;
                first = second;
                second = handle;
            }
        }

        private Filter key() {
            return new Filter(dimension, Math.min(firstId, secondId), Math.max(firstId, secondId));
        }
    }

    private record Filter(String dimension, long low, long high) { }

    private final Map<Filter, Pair> active = new HashMap<>();

    boolean owns(Pair current) {
        return current.equals(active.get(current.key()));
    }

    boolean acquire(PhysLevel level, Pair current, double gap) {
        if (!current.dimension().equals(level.getDimension()) || !Double.isFinite(gap) || gap <= 0) {
            return false;
        }
        Filter key = current.key();
        if (active.containsKey(key) || !level.disableCollisionBetween(current.firstId(), current.secondId())) {
            return false;
        }
        active.put(key, current);
        return true;
    }

    boolean release(PhysLevel level, Pair current, double clearance, boolean settled) {
        if (!settled || !Double.isFinite(clearance) || clearance <= 0
                || !current.dimension().equals(level.getDimension()) || !owns(current)
                || !level.enableCollisionBetween(current.firstId(), current.secondId())) {
            return false;
        }
        active.remove(current.key());
        return true;
    }
}
