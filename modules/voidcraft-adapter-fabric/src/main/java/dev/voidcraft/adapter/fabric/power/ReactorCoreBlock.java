package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.adapter.fabric.content.MachineryClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.presentation.EmissiveAppearance;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * A reactor core whose light is a projection of committed heat.
 *
 * <p>{@link #HEAT} is not gameplay state. Nothing reads it back as an input. The server writes it
 * from {@link dev.voidcraft.model.presentation.BlockAppearancePlan}, and a client has no ticker
 * and no packet with which to choose the band.
 */
public final class ReactorCoreBlock extends MachineryClassBlock {

    /** Committed heat band, 0 cold through 3 critical. */
    public static final IntegerProperty HEAT = IntegerProperty.create("heat", 0, 3);

    /**
     * @param properties placement properties; light is added here
     * @param tooltip the class line this block's item shows
     */
    public ReactorCoreBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties.lightLevel(ReactorCoreBlock::lightOf), tooltip);
        registerDefaultState(defaultBlockState().setValue(HEAT, 0));
    }

    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HEAT);
    }

    private static int lightOf(BlockState state) {
        if (!state.hasProperty(HEAT)) {
            return 0;
        }
        return EmissiveAppearance.lightForBand(state.getValue(HEAT));
    }
}
