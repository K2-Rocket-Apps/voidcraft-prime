package dev.voidcraft.bootstrap.shield;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where each shield region of each ship was last struck, so a region-level transition with no
 * impact point of its own — a collapse from overcharge stress, a strain edge, a recovery — is shown
 * where the fighting actually was rather than at the face centre.
 *
 * <p>The anchors are ship-local and already committed: remembering one discloses nothing the
 * impact broadcast did not. Bounded at six anchors a ship and {@link #capacity} ships, least
 * recently struck ship forgotten first, so a long-running server holding thousands of ships that
 * were ever hit holds only the recent ones. Server-thread confined, like the hook that owns it.
 */
final class ShieldStrikeMemory {

    private final int capacity;
    private final Map<ShipKey, EnumMap<ShieldRegion, ShieldSurfaceAnchor>> struck;

    /**
     * @param capacity how many ships to remember, positive
     */
    ShieldStrikeMemory(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive, got " + capacity);
        }
        this.capacity = capacity;
        this.struck = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(
                    Map.Entry<ShipKey, EnumMap<ShieldRegion, ShieldSurfaceAnchor>> eldest) {
                return size() > ShieldStrikeMemory.this.capacity;
            }
        };
    }

    /**
     * Records a committed impact's anchor as its region's latest.
     *
     * @param ship the struck ship
     * @param region the struck region
     * @param anchor where it was struck
     */
    void remember(ShipKey ship, ShieldRegion region, ShieldSurfaceAnchor anchor) {
        Objects.requireNonNull(anchor, "anchor");
        struck.computeIfAbsent(Objects.requireNonNull(ship, "ship"), key -> new EnumMap<>(ShieldRegion.class))
                .put(Objects.requireNonNull(region, "region"), anchor);
    }

    /**
     * @param ship the ship
     * @param region the region
     * @return where that region was last struck, empty when it never was or has been forgotten
     */
    Optional<ShieldSurfaceAnchor> lastStruck(ShipKey ship, ShieldRegion region) {
        EnumMap<ShieldRegion, ShieldSurfaceAnchor> regions = struck.get(ship);
        return regions == null ? Optional.empty() : Optional.ofNullable(regions.get(region));
    }

    /** @return how many ships are remembered */
    int ships() {
        return struck.size();
    }
}
