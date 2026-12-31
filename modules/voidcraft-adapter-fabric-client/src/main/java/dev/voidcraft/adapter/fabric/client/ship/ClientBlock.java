package dev.voidcraft.adapter.fabric.client.ship;

import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/**
 * A block in its storage level. Two ships can occupy identical cells and share a host dimension.
 * Keep the address intact across render passes and queued clicks. Client thread only.
 *
 * @param level the level that stores the block
 * @param pos its position in that level
 */
public record ClientBlock(Level level, BlockPos pos) {

    /** Take a copy even if the ray or renderer reuses a mutable cursor. */
    public ClientBlock {
        Objects.requireNonNull(level, "level");
        pos = pos.immutable();
    }

    /**
     * @param level the level in which the ray started
     * @param hit the block selected by the ray
     * @return the location to read, in the hit ship's level for a ship ray
     */
    public static ClientBlock hit(Level level, BlockHitResult hit) {
        return hit instanceof ShipHitResult aboard ? aboard.block() : new ClientBlock(level, hit.getBlockPos());
    }

    /** @return the permanent ship number, empty for a world block */
    public Optional<Long> owner() {
        return ClientShips.engine().shipOwningPlacedBlock(level, pos);
    }
}
