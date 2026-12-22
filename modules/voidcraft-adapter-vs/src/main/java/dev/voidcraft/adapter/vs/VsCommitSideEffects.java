package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What Minecraft itself takes away or puts down while one Ship API commit writes its plan: a door falls off when the
 * plan breaks its floor, a torch when it breaks the wall behind. The commit reports its own cells; nobody named these,
 * so they are kept here until it is over and then reported like any change of the world's.
 */
final class VsCommitSideEffects {

    private final Map<BlockCell, VsShipRecord> cells = new LinkedHashMap<>();
    private BlockPos writing;

    /** Writes one block of the plan, or puts one back. The cell is the commit's own from here on. */
    void write(ServerLevel level, BlockPos pos, BlockState state) {
        cells.remove(cellOf(pos));
        writing = pos;
        try {
            level.setBlock(pos, state, Block.UPDATE_ALL);
        } finally {
            writing = null;
        }
    }

    /** One block of a ship became another block while the commit ran. */
    void changed(VsShipRecord record, BlockPos pos) {
        if (!pos.equals(writing)) {
            cells.put(cellOf(pos), record);
        }
    }

    /** Hands on every cell that changed and that the commit did not write afterwards. */
    void report(BiConsumer<VsShipRecord, BlockCell> to) {
        cells.forEach((cell, record) -> to.accept(record, cell));
    }

    private static BlockCell cellOf(BlockPos pos) {
        return new BlockCell(pos.getX(), pos.getY(), pos.getZ());
    }
}
