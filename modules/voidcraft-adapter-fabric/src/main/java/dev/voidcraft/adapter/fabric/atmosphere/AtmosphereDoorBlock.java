package dev.voidcraft.adapter.fabric.atmosphere;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A one-cell atmosphere aperture whose visible {@code OPEN} property is a projection only.
 *
 * <p>The domain's {@code DoorExtension} remains authoritative. This block deliberately has no
 * interaction handler: a client or a block-state edit cannot open it. The bootstrap projection
 * mirrors committed component state into this property after discovery, command, reload, or
 * automatic bulkhead transitions.
 */
public final class AtmosphereDoorBlock extends Block {

    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    public AtmosphereDoorBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(OPEN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN);
    }

    /** An open door is traversable; the component remains present so topology can name the aperture. */
    @SuppressWarnings("deprecation")
    @Override
    public VoxelShape getShape(
            BlockState state, BlockGetter level, net.minecraft.core.BlockPos position,
            CollisionContext context) {
        return shapeFor(state);
    }

    @SuppressWarnings("deprecation")
    @Override
    public VoxelShape getCollisionShape(
            BlockState state, BlockGetter level, net.minecraft.core.BlockPos position,
            CollisionContext context) {
        return shapeFor(state);
    }

    private static VoxelShape shapeFor(BlockState state) {
        return state.getValue(OPEN) ? Shapes.empty() : Shapes.block();
    }
}
