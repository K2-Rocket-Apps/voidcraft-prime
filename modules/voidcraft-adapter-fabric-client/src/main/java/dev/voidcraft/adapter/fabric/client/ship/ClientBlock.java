package dev.voidcraft.adapter.fabric.client.ship;

import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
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

    /** A client ship level identifies its current host and stops accepting queued work when unloaded. */
    public interface Aboard extends PlacedBlocks.Aboard {

        /** @return the containing client world, whose dimension key the ship shares */
        Level host();

        /** @return whether this is still the loaded incarnation of that ship */
        boolean current();
    }

    /** @return the containing world for rendering and budgets */
    public Level host() {
        return level instanceof Aboard aboard ? aboard.host() : level;
    }

    /**
     * @param world the current host world
     * @return whether the address can still be used in this world
     */
    public boolean current(Level world) {
        return world != null && host() == world && (!(level instanceof Aboard aboard) || aboard.current());
    }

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
