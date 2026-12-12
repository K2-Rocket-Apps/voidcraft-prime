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
    /** The coil's look, projected from committed warp state (declared here so ship copies classify it, ADR-0144). */
    public static final EnumProperty<WarpCoilGlow> GLOW = WarpCoilGlow.PROPERTY;
    /** The field's charge in quarters, projected the same way. */
    public static final net.minecraft.world.level.block.state.properties.IntegerProperty CHARGE = WarpCoilGlow.CHARGE;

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
