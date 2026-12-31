package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Captures the level which supplied a stored position, before the player or ship can move. */
public final class PlacedBlocks {

    private PlacedBlocks() {
    }

    /** Implemented by a level that belongs to exactly one ship. */
    public interface Aboard {
        /** @return the incarnation that owns this level */
        ShipHandle owner();
    }

    /**
     * @param level the level that supplied the position
     * @param pos the stored position
     * @return the immutable address, including the owning ship for a private level
     */
    public static PlacedBlock at(Level level, BlockPos pos) {
        var id = level.dimension().location();
        return new PlacedBlock(new DimensionKey(id.getNamespace(), id.getPath()),
                level instanceof Aboard aboard ? Optional.of(aboard.owner()) : Optional.empty(),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
    }
}
