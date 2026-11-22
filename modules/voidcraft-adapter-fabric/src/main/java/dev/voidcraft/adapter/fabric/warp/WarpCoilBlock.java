package dev.voidcraft.adapter.fabric.warp;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * A warp coil block (Issue #43, ADR-0171 D2). What it does is the component discovery authors from it; the block
 * carries only how it lies (its {@code axis}, the direction its rings run, chosen at placement like a log) and how it
 * glows ({@link WarpCoilGlow}), which the server writes from committed warp state. Neither is gameplay state.
 */
public final class WarpCoilBlock extends ComponentClassBlock {

    /** The direction the coil's rings run along. */
    public static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.AXIS;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public WarpCoilBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties.lightLevel(state -> state.getValue(WarpCoilGlow.PROPERTY).light()), tooltip);
        registerDefaultState(stateDefinition.any().setValue(AXIS, Direction.Axis.Z)
                .setValue(WarpCoilGlow.PROPERTY, WarpCoilGlow.IDLE).setValue(WarpCoilGlow.CHARGE, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(AXIS, WarpCoilGlow.PROPERTY, WarpCoilGlow.CHARGE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(AXIS, context.getClickedFace().getAxis());
    }
}
