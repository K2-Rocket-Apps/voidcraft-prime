package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * A hull-mounted camera whose facing is the server-synchronized ship-local view axis.
 *
 * <p>Six-way since ADR-0078: a camera may look up or down as well as bow, stern, port or starboard, and
 * the face it looks through names the hull sector the main viewer files it under. A world saved with
 * the old four-way property loads unchanged, because {@code north}, {@code south}, {@code east} and
 * {@code west} are values of both.
 */
public final class HullCameraBlock extends Block {

    /** The camera's ship-local optical axis. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /**
     * @param properties normal physical block properties
     */
    public HullCameraBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(FACING, Direction.NORTH));
    }

    /**
     * A camera placed against a hull looks out through the face it was placed on: click the top of the
     * hull and it looks up, the bow and it looks forward.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getClickedFace());
    }

    @Override
    protected void createBlockStateDefinition(
            StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }
}
