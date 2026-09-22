package dev.voidcraft.adapter.fabric.weapon;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * A placed beam or spinal mount: one class, two registered instances, exactly like {@code
 * ThrusterBlock}. Plain block, not a block entity — see {@code ThrusterBlock}'s own note: <b>the
 * block is provenance; the component is authority.</b>
 *
 * <p><b>Unlike {@code ThrusterBlock}, {@link #FACING} is taken un-opposed.</b> A thruster's nozzle
 * points where exhaust leaves, and the force on the hull is the opposite; a weapon mount's facing
 * is literally where it aims — {@code WeaponDiscoveryRules.forwardAxisOf} says so and is the
 * conversion this placement rule has to agree with. On placement it takes {@code
 * context.getNearestLookingDirection()} directly (no {@code .getOpposite()}), so <b>the mount
 * points the way its placer was looking</b>: standing inside a hull and aiming a mount at a gap in
 * the hull plating points the barrel out through that gap, the natural result of "point where you
 * want it to shoot."
 */
public final class WeaponMountBlock extends Block {

    /** Which way the mount aims and fires. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    public WeaponMountBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(FACING, Direction.NORTH));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getNearestLookingDirection());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }
}
