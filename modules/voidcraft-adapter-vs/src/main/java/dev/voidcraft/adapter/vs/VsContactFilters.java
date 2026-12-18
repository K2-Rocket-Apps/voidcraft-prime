package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.collision.CollisionStepRing.Ownership;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    boolean empty() {
        return active.isEmpty();
    }

    /**
     * Snapshot after all filter transitions for this interval and before ordinary resistance.
     * Missing or rebound IDs invalidate the sample. Publishing an unowned interval in that case
     * could charge a native collision for a force that came from the contact solver.
     */
    Optional<Map<ShipHandle, Ownership>> claims(String dimension, Map<Long, ShipHandle> live) {
        if (live.size() > CollisionStepRing.MAX_BODIES) { return Optional.empty(); }
        var identities = new HashSet<ShipKey>();
        for (var ship : live.values()) {
            if (ship == null || !identities.add(ship.ship())) { return Optional.empty(); }
        }
        var terrain = new HashSet<ShipHandle>();
        var peers = new HashMap<ShipHandle, Set<ShipHandle>>();
        for (Pair pair : active.values()) {
            if (!dimension.equals(pair.dimension())) { continue; }
            if (!pair.first().equals(live.get(pair.firstId()))) { return Optional.empty(); }
            if (pair.second() == null) {
                if (live.containsKey(pair.secondId())) { return Optional.empty(); }
                terrain.add(pair.first());
            } else {
                if (!pair.second().equals(live.get(pair.secondId()))) { return Optional.empty(); }
                peers.computeIfAbsent(pair.first(), ignored -> new HashSet<>()).add(pair.second());
                peers.computeIfAbsent(pair.second(), ignored -> new HashSet<>()).add(pair.first());
            }
        }
        var result = new HashMap<ShipHandle, Ownership>();
        for (var handle : terrain) {
            result.put(handle, new Ownership(true, peers.getOrDefault(handle, Set.of())));
        }
        peers.forEach((handle, others) -> {
            if (!terrain.contains(handle)) { result.put(handle, new Ownership(false, others)); }
        });
        return Optional.of(Map.copyOf(result));
    }

    boolean owns(Pair current) {
        return current.equals(active.get(current.key()));
    }

    // A single pair key does not detect an engine ID rebound on a
    // different pair. Check the dimension before calling the engine.
    // Rebuild only on acquisition, so rejected disables and failed
    // releases cannot leave a second, divergent ownership table.
    private static final class Bindings {
        private final Map<Long, ShipHandle> bodies = new HashMap<>();
        private final Map<ShipKey, Long> ids = new HashMap<>();
        private Long ground;

        boolean add(Pair pair) {
            return bind(pair.firstId(), pair.first()) && bind(pair.secondId(), pair.second());
        }

        private boolean bind(long id, ShipHandle ship) {
            if (ship == null) {
                if (bodies.containsKey(id) || ground != null && ground != id) { return false; }
                ground = id;
                return true;
            }
            if (ground != null && ground == id) { return false; }
            ShipHandle previous = bodies.putIfAbsent(id, ship);
            if (previous != null) { return previous.equals(ship); }
            return bodies.size() <= CollisionStepRing.MAX_BODIES && ids.putIfAbsent(ship.ship(), id) == null;
        }
    }

    private boolean compatible(Pair current) {
        var bindings = new Bindings();
        for (Pair pair : active.values()) {
            if (pair.dimension().equals(current.dimension()) && !bindings.add(pair)) { return false; }
        }
        return bindings.add(current);
    }

    boolean acquire(PhysLevel level, Pair current, double gap) {
        if (!current.dimension().equals(level.getDimension()) || !Double.isFinite(gap) || gap <= 0) {
            return false;
        }
        Filter key = current.key();
        if (active.containsKey(key) || !compatible(current)
                || !level.disableCollisionBetween(current.firstId(), current.secondId())) {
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
