package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.adapter.fabric.content.MachineryBlock;
import dev.voidcraft.model.presentation.EmissiveAppearance;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * A power conduit whose light is a projection of committed network load.
 *
 * <p>{@link #LOAD} is presentation only. The server writes it from the committed load band, and
 * nothing in the power solver reads the property back.
 */
public final class PowerConduitBlock extends MachineryBlock {

    /** Committed load band, 0 idle through 3 saturated. */
    public static final IntegerProperty LOAD = IntegerProperty.create("load", 0, 3);

    /**
     * @param properties placement properties; light is added here
     */
    public PowerConduitBlock(Properties properties) {
        super(properties.lightLevel(PowerConduitBlock::lightOf));
        registerDefaultState(defaultBlockState().setValue(LOAD, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(LOAD);
    }

    private static int lightOf(BlockState state) {
        if (!state.hasProperty(LOAD)) {
            return 0;
        }
        return EmissiveAppearance.lightForBand(state.getValue(LOAD));
    }
}
