package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.bootstrap.engine.DistantShips.DormantHull;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.persistence.hull.ShipHeader;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The catalog of unloaded hulls is built from headers only. It cannot mint a live handle or publish a
 * body to gameplay. Reject an ambiguous directory as a whole before the first identity lookup.
 */
final class StoredFleet implements ShipDirectory {
    private final Map<ShipKey, ShipHeader> keys = new HashMap<>();
    private final Map<Long, ShipHeader> numbers = new TreeMap<>();
    private final List<DormantHull> distant;
    private final Set<Long> known;

    StoredFleet(List<ShipHeader> headers) throws IOException {
        var seen = new HashSet<ShipId>();
        for (var h : headers) {
            var region = h.pose().region();
            if (!region.equals(RegionId.local(region.world()))) {
                throw new IOException("Cannot project a ship from a different region " + h.id());
            }
            if (h.transfer().isPresent()) {
                throw new IOException("Ship transfer recovery is required for " + h.id());
            }
            if (!seen.add(h.id()) || keys.putIfAbsent(h.key(), h) != null
                    || numbers.putIfAbsent(h.number(), h) != null) {
                throw new IOException("Conflicting stored ship identity " + h.id());
            }
        }
        known = Collections.unmodifiableSet(numbers.keySet());
        distant = numbers.values().stream().map(StoredFleet::dormant).toList();
    }

    private static DormantHull dormant(ShipHeader h) {
        var e = h.extent();
        var bounds = BlockRegion.between(new BlockCell(e.minX(), e.minY(), e.minZ()),
                new BlockCell(e.maxX(), e.maxY(), e.maxZ()));
        var pose = h.pose();
        return new DormantHull(h.number(), Optional.empty(), pose.region().world(), pose.pivot(),
                ShipBand.PIVOT, pose.rotation(), bounds);
    }

    List<DormantHull> distant() {
        return distant;
    }

    Optional<ShipHeader> byKey(ShipKey key) {
        return Optional.ofNullable(keys.get(key));
    }

    Optional<ShipKey> key(long number) {
        return Optional.ofNullable(numbers.get(number)).map(ShipHeader::key);
    }

    Set<Long> numbers() {
        return known;
    }

    List<Long> named(String prefix) {
        return numbers.values().stream().filter(h -> h.name().startsWith(prefix)).map(ShipHeader::number).toList();
    }

    List<ShipKey> labelled(String label) {
        return numbers.values().stream().filter(h -> h.vessel().equals(label)).map(ShipHeader::key).toList();
    }

    @Override
    public ShipResult<ShipHandle> resolve(ShipKey ship) {
        return ShipResult.unavailable(keys.containsKey(ship) ? FaultCode.SHIP_NOT_LOADED : FaultCode.SHIP_UNKNOWN);
    }

    @Override
    public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
        return keys.containsKey(ship) ? ShipResult.of(ShipLifecycleState.SUSPENDED)
                : ShipResult.unavailable(FaultCode.SHIP_UNKNOWN);
    }

    @Override
    public Set<ShipHandle> activeShips() {
        return Set.of();
    }
}
