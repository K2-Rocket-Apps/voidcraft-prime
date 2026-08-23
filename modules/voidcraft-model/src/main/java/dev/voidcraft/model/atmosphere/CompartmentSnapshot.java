package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable copy of one ship's cell grid for an asynchronous topology job.
 *
 * <p>Region states are immutable, so taking a snapshot is a shallow copy of the region map —
 * proportional to occupied regions, never to cells — and a worker holding one shares bytes with
 * the live grid without ever being able to see a later edit.
 *
 * @param ship the ship the grid mirrors
 * @param topologyVersion the grid version at snapshot time
 * @param regions the stored regions; absent regions are vacuum
 */
public record CompartmentSnapshot(
        ShipKey ship, long topologyVersion, Map<RegionKey, RegionState> regions) {

    public CompartmentSnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(regions, "regions");
        if (topologyVersion <= 0L) {
            throw new IllegalArgumentException(
                    "topology version must be positive, got " + topologyVersion);
        }
        regions = Map.copyOf(regions);
    }

    /** Occupied regions in this snapshot: the job-input size ADR-0003 bounds. */
    public int size() {
        return regions.size();
    }
}
