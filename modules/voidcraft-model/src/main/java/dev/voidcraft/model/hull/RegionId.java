package dev.voidcraft.model.hull;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.SectorIndex;
import java.util.Objects;

/** An address that remains the same when a region moves between hosts. */
public record RegionId(String universe, String realm, String system, SectorIndex sector, DimensionKey world) {

    public RegionId {
        Objects.requireNonNull(sector, "sector");
        Objects.requireNonNull(world, "world");
        if (universe.isBlank() || realm.isBlank() || system.isBlank()) {
            throw new IllegalArgumentException("a region needs a universe, realm and system");
        }
    }

    /** The prototype uses one sector of one system. */
    public static RegionId local(DimensionKey world) {
        return new RegionId("local", "default", "sol", new SectorIndex(0, 0, 0), world);
    }
}
