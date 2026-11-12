package dev.voidcraft.adapter.fabric.hull;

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
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A 45 degree wedge: the sculpted hull's bevel and the raked canopy's pane.
 *
 * <p>{@link #FACING} is the way its slope looks, the low edge's side: a wedge facing north rises from its north edge
 * to its full height at the south. An inverted wedge hangs the same shape from the cell's top. Its outline and
 * collision are four steps of the slope; its look is the mesh model's true slope.
 *
 * <p>It is a hull cell like any other: it seals (ProductionSealCatalog), it takes damage as plating or glass does
 * (ProductionMaterialCatalog), and Valkyrien Skies weighs it as one block.
 */
public class HullSlopeBlock extends Block {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    private final Map<Direction, VoxelShape> shapes = new EnumMap<>(Direction.class);
    private final boolean glass;
    private final boolean inverted;

    /**
     * @param properties the block's properties
     * @param inverted whether the wedge hangs from the cell's top
     * @param glass whether it is a canopy pane, letting light and sight through
     */
    public HullSlopeBlock(Properties properties, boolean inverted, boolean glass) {
        super(properties);
        this.glass = glass;
        this.inverted = inverted;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            VoxelShape shape = Shapes.empty();
            for (int step = 0; step < 4; step++) {
                // Drawn facing north: step n starts n quarters back from the north edge and is n + 1 quarters high.
                double from = step * 4.0;
                double low = inverted ? 16.0 - (step + 1) * 4.0 : step * 4.0;
                double high = inverted ? 16.0 - step * 4.0 : (step + 1) * 4.0;
                shape = Shapes.or(shape, box(facing, 0, inverted ? low : 0, from, 16,
                        inverted ? 16 : high, 16));
            }
            shapes.put(facing, shape.optimize());
        }
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // The low edge toward whoever placed it, as a stair's step is.
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state.getValue(FACING));
    }

    @Override
    public boolean useShapeForLightOcclusion(BlockState state) {
        return true;
    }

    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return glass;
    }

    @Override
    public float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return glass ? 1.0f : super.getShadeBrightness(state, level, pos);
    }

    /** Whether this wedge's face on that side covers the whole of the cell's side: its base and its back. */
    public boolean fullFace(BlockState state, Direction side) {
        return side == (inverted ? Direction.UP : Direction.DOWN) || side == state.getValue(FACING).getOpposite();
    }

    /** Whether it is a canopy pane. */
    public boolean glass() {
        return glass;
    }

    /**
     * A glass wedge draws no face where it meets more canopy: a pane's face covers its own full faces and side
     * triangles, and a wedge beside a wedge of the same lie shares its side triangle. Two translucent layers in one
     * plane would show as a darker seam.
     */
    @Override
    public boolean skipRendering(BlockState state, BlockState adjacent, Direction direction) {
        if (glass) {
            if (adjacent.getBlock() instanceof CanopyGlassBlock) {
                return true;
            }
            if (adjacent.getBlock() instanceof HullSlopeBlock other && other.glass) {
                boolean sameLie = other.inverted == inverted
                        && adjacent.getValue(FACING) == state.getValue(FACING)
                        && direction.getAxis().isHorizontal()
                        && direction.getAxis() != state.getValue(FACING).getAxis();
                if (sameLie || (fullFace(state, direction) && other.fullFace(adjacent, direction.getOpposite()))) {
                    return true;
                }
            }
        }
        return super.skipRendering(state, adjacent, direction);
    }

    @Override
    public VoxelShape getVisualShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return glass ? Shapes.empty() : super.getVisualShape(state, level, pos, context);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    /** A box drawn facing north, turned to {@code facing} about the cell's vertical centre line. */
    private static VoxelShape box(Direction facing, double x0, double y0, double z0, double x1, double y1, double z1) {
        double[] a = turn(facing, x0, z0);
        double[] b = turn(facing, x1, z1);
        return Block.box(Math.min(a[0], b[0]), y0, Math.min(a[1], b[1]), Math.max(a[0], b[0]), y1,
                Math.max(a[1], b[1]));
    }

    private static double[] turn(Direction facing, double x, double z) {
        return switch (facing) {
            case SOUTH -> new double[] {16 - x, 16 - z};
            case WEST -> new double[] {z, 16 - x};
            case EAST -> new double[] {16 - z, x};
            default -> new double[] {x, z};
        };
    }
}
