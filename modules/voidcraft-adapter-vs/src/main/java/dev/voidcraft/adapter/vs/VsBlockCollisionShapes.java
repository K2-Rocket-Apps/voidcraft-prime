package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.block.BlockCollisionBox;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;

/** Translates the native shipyard block's collision, without changing occupancy or seal semantics. */
public final class VsBlockCollisionShapes {

    private VsBlockCollisionShapes() {
    }

    /** Caller owns the resident-chunk check; this reads no ship transforms. */
    public static List<BlockCollisionBox> at(BlockGetter blocks, BlockPos pos) {
        return blocks.getBlockState(pos).getCollisionShape(blocks, pos).toAabbs().stream()
                .map(box -> new BlockCollisionBox(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ))
                .toList();
    }
}
