package dev.voidcraft.adapter.fabric.tractor;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import org.jetbrains.annotations.Nullable;

/**
 * A placed tractor emitter (ADR-0072, issue #274). <b>The block is provenance; the component is authority</b>,
 * exactly as {@code WeaponMountBlock} says of itself. Since tractor v2 it carries a {@link TractorEmitterBlockEntity}
 * for drawing only (picture plan P1): it holds no data and the simulation never reads it.
 *
 * <p>{@link #FACING} is the beam axis, taken un-opposed as a weapon mount's is
 * ({@code TractorDiscoveryRules.beamAxisOf}): on placement it takes
 * {@code context.getNearestLookingDirection()} directly, so <b>the emitter points the way its placer
 * was looking</b> — stand inside a hull, look out through a gap in the plating, and the beam goes out
 * through it. Turning it with the orientation dialog is a new block state, which discovery notices
 * and re-authors the axis from.
 *
 * <p>Each class (ADR-0081 D1) is its own block of this kind; its item tooltip names the class and quotes
 * that class's force, reach and draw from the model tuning the server runs.
 */
public final class TractorEmitterBlock extends Block implements EntityBlock {

    /** Which way the beam leaves. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** The class line and key stats this block's item shows. */
    private final ComponentClassTooltip componentClass;

    /**
     * @param properties the block's behaviour
     * @param componentClass its class line and key stats
     */
    public TractorEmitterBlock(Properties properties, ComponentClassTooltip componentClass) {
        super(properties);
        this.componentClass = Objects.requireNonNull(componentClass, "componentClass");
        registerDefaultState(getStateDefinition().any().setValue(FACING, Direction.NORTH));
    }

    /** @return the class line and key stats this block's item shows */
    public ComponentClassTooltip componentClass() {
        return componentClass;
    }

    @Override
    public void appendHoverText(
            ItemStack stack, @Nullable BlockGetter level, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, level, lines, flag);
        componentClass.appendTo(lines);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TractorEmitterBlockEntity(pos, state);
    }

    /** The plain block model stays: it is what is drawn beyond the mesh's far level. */
    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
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
