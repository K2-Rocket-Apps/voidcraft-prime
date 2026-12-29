package dev.voidcraft.adapter.fabric.warp;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * A warp scanner block (ADR-0186). What it reads is the component discovery authors from it
 * ({@code WarpScannerTypes}) and the server's scan; the block carries only which way it faces, chosen at placement,
 * and its {@link WarpScannerPhase}, which the server writes from that scan. Neither is gameplay state.
 */
public final class WarpScannerBlock extends ComponentClassBlock {

    /** The way the scanner's face looks: toward the player who placed it. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    /** The scanner's look, projected from the scan (declared here so ship copies classify it, ADR-0144). */
    public static final EnumProperty<WarpScannerPhase> PHASE = WarpScannerPhase.PROPERTY;

    /**
     * @param properties the block's properties
     * @param tooltip its class line and key stats
     */
    public WarpScannerBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties.lightLevel(state -> state.getValue(WarpScannerPhase.PROPERTY).light()), tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(PHASE, WarpScannerPhase.IDLE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, PHASE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }
}
