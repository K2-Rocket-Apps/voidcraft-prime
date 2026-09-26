package dev.voidcraft.domain.ship;

import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;

/**
 * A locator for a test world that holds one ship and nothing else.
 *
 * <p>It answers "ordinary world" everywhere. That is exact for a single-ship fixture rather than a
 * stand-in: {@code WeaponSystem} walks a shot's own hull ship-locally and only asks the locator for
 * <em>other</em> hulls on the path (Issue #226), of which such a world has none. A test about a
 * second hull builds one with the fake adapter, whose locator is real.
 */
public final class NoForeignShips implements ShipLocatorPort {

    public static final NoForeignShips INSTANCE = new NoForeignShips();

    private NoForeignShips() {
    }

    @Override
    public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
        return Optional.empty();
    }

    @Override
    public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
        return Optional.empty();
    }

    @Override
    public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
        return ShipResult.of(List.of());
    }

    @Override
    public double maxIntersectionEdgeMetres() {
        return 256.0;
    }
}
