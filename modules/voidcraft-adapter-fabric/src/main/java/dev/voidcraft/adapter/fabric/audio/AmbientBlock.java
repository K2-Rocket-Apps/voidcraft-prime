package dev.voidcraft.adapter.fabric.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * An otherwise ordinary machine block that reports its display ticks to {@link ShipAmbience}, so it can be heard
 * where it stands. It has no state and no behaviour of its own.
 */
public final class AmbientBlock extends Block {

    /**
     * @param properties the block's properties
     */
    public AmbientBlock(Properties properties) {
        super(properties);
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        super.animateTick(state, level, pos, random);
        ShipAmbience.displayTick(state, level, pos);
    }
}
