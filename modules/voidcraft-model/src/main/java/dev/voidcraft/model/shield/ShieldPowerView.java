package dev.voidcraft.model.shield;

import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authoritative per-ship shield power picture for one tick: six independent quadrant statuses.
 *
 * <p>Shipwide numbers are derived views a consumer may sum; nothing here is a single health
 * pool.
 *
 * @param ship the ship
 * @param revision the bank revision the statuses were computed against
 * @param regions all six statuses, keyed by region
 */
public record ShieldPowerView(
        ShipKey ship,
        long revision,
        Map<ShieldRegion, ShieldQuadrantStatus> regions) {

    public ShieldPowerView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(regions, "regions");
        if (revision < 0L) {
            throw new IllegalArgumentException(
                    "revision must not be negative, got " + revision);
        }
        EnumMap<ShieldRegion, ShieldQuadrantStatus> copy = new EnumMap<>(ShieldRegion.class);
        for (Map.Entry<ShieldRegion, ShieldQuadrantStatus> entry : regions.entrySet()) {
            if (entry.getValue().region() != entry.getKey()) {
                throw new IllegalArgumentException(
                        "region " + entry.getKey() + " carries status for "
                                + entry.getValue().region());
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        regions = Map.copyOf(copy);
    }

    /**
     * The status of one region, when this view carries it.
     *
     * @param region the face
     * @return the status
     */
    public Optional<ShieldQuadrantStatus> region(ShieldRegion region) {
        return Optional.ofNullable(regions.get(Objects.requireNonNull(region, "region")));
    }
}
