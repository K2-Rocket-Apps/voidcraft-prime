package dev.voidcraft.model.space;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A coordinate and the identity of the level that supplied it. Keep them together across a queue.
 *
 * @param world the host dimension
 * @param ship the ship incarnation for a private level, empty for ordinary world storage
 * @param cell the position in the supplying level
 */
public record PlacedBlock(DimensionKey world, Optional<ShipHandle> ship, BlockCell cell) {

    public PlacedBlock {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
    }

    /**
     * A block in the host level, including engines that partition its coordinates by ship.
     *
     * @param world the host dimension
     * @param cell the stored position
     * @return the complete address
     */
    public static PlacedBlock host(DimensionKey world, BlockCell cell) {
        return new PlacedBlock(world, Optional.empty(), cell);
    }

    /**
     * An adjacent block in the very same level.
     *
     * @param adjacent the new coordinates
     * @return an address with the same owner
     */
    public PlacedBlock at(BlockCell adjacent) {
        return new PlacedBlock(world, ship, adjacent);
    }
}
