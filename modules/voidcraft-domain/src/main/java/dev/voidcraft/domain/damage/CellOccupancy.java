package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.space.BlockCell;

/**
 * Whether one named ship-local cell holds a solid block.
 *
 * <p>The split observation asks this rather than the hull directly, so that it sees the same
 * tick-local view the resolve saw — including the removals plans admitted earlier in this tick
 * will make. Reading raw committed occupancy would report a hull as intact because the plan that
 * cut it has not reached P8 yet.
 */
@FunctionalInterface
public interface CellOccupancy {

    /**
     * @param cell the ship-local cell
     * @return occupied, empty, or a hull fault when the cell cannot be read
     */
    DamageResult<Boolean> occupied(BlockCell cell);
}
