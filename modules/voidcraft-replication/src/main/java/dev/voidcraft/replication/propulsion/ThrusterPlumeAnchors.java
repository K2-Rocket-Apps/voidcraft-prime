package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.propulsion.ThrusterPlumeOrigin;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Server-thread-owned, fixed publication origins keyed by ship incarnation and engine identity. */
public final class ThrusterPlumeAnchors {

    private final Map<ShipKey, Entry> anchors = new LinkedHashMap<>();

    public Optional<ModelPoint> existing(ShipHandle ship, long engineId, long tick) {
        Entry entry = anchors.get(ship.ship());
        if (entry == null || !entry.ship().equals(ship) || entry.engineId() != engineId) {
            return Optional.empty();
        }
        anchors.put(ship.ship(), new Entry(ship, engineId, entry.anchor(), tick));
        return Optional.of(entry.anchor());
    }

    public ModelPoint origin(ShipHandle ship, long engineId, ModelPoint currentMassAnchor, long tick) {
        Optional<ModelPoint> known = existing(ship, engineId, tick);
        if (known.isPresent()) {
            return known.orElseThrow();
        }
        ModelPoint snapped = ThrusterPlumeOrigin.snapAnchor(currentMassAnchor);
        if (!ThrusterPlumeOrigin.validAnchor(snapped)) {
            throw new IllegalArgumentException("plume model anchor is outside the shipyard coordinate bound");
        }
        anchors.put(ship.ship(), new Entry(ship, engineId, snapped, tick));
        return snapped;
    }

    public boolean has(ShipKey ship) {
        return anchors.containsKey(ship);
    }

    public void forget(ShipKey ship) {
        anchors.remove(ship);
    }

    public void prune(long tick) {
        anchors.entrySet().removeIf(entry -> tick - entry.getValue().seenTick()
                > ThrusterPlumeCadence.CLIENT_STALE_TICKS || tick < entry.getValue().seenTick());
    }

    private record Entry(ShipHandle ship, long engineId, ModelPoint anchor, long seenTick) {
    }
}
