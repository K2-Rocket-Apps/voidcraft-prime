package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The transporter emitter (ADR-0152, plan section 5.4): a plate hung from the ceiling with its lens looking down at the
 * pad below. It is always placed facing down; discovery refuses any other facing a command could give it. Its
 * collision is only the 6 px of plate against the surface it hangs from, so it steals no headroom.
 */
public final class TransporterEmitterBlock extends ComponentClassBlock
        implements net.minecraft.world.level.block.EntityBlock {

    /** Its look, written by the server ({@link TransporterCondition}). */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterCondition> CONDITION =
            TransporterCondition.PROPERTY;

    /** How it moves, written by the server ({@link TransporterMotion}). */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<TransporterMotion> MOTION =
            TransporterMotion.PROPERTY;

    /** The way the lens looks: always down when placed by hand. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** The plate's thickness in model pixels. */
    public static final int PLATE_PIXELS = 6;

    private static final Map<Direction, VoxelShape> SHAPES = shapes();

    /**
     * @param properties the block's properties
     * @param tooltip its line and key stats
     */
    public TransporterEmitterBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.DOWN)
                .setValue(TransporterCondition.PROPERTY, TransporterCondition.OFFLINE)
                .setValue(MOTION, TransporterMotion.IDLE));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, TransporterCondition.PROPERTY, MOTION);
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(net.minecraft.core.BlockPos pos,
            BlockState state) {
        return new TransporterEquipmentBlockEntity(pos, state);
    }

    @Override
    public <T extends net.minecraft.world.level.block.entity.BlockEntity>
            net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(net.minecraft.world.level.Level level,
                    BlockState state, net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        return TransporterEquipmentBlockEntity.tickerFor(level, type);
    }


    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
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

    /** The plate sits on the side opposite the lens: against the ceiling when the lens looks down. */
    private static Map<Direction, VoxelShape> shapes() {
        int far = 16 - PLATE_PIXELS;
        Map<Direction, VoxelShape> shapes = new EnumMap<>(Direction.class);
        shapes.put(Direction.DOWN, Block.box(0, far, 0, 16, 16, 16));
        shapes.put(Direction.UP, Block.box(0, 0, 0, 16, PLATE_PIXELS, 16));
        shapes.put(Direction.NORTH, Block.box(0, 0, far, 16, 16, 16));
        shapes.put(Direction.SOUTH, Block.box(0, 0, 0, 16, 16, PLATE_PIXELS));
        shapes.put(Direction.WEST, Block.box(far, 0, 0, 16, 16, 16));
        shapes.put(Direction.EAST, Block.box(0, 0, 0, PLATE_PIXELS, 16, 16));
        return Map.copyOf(shapes);
    }
}
