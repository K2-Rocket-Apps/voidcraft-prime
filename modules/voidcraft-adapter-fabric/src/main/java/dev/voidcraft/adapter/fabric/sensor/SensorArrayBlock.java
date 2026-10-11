package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import java.util.List;
import java.util.Optional;
import dev.voidcraft.adapter.fabric.content.MachineryBlock;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import org.jetbrains.annotations.Nullable;

/**
 * A placed directional sensor dish.
 *
 * <p>The block-facing is the authoritative provenance {@code SensorDiscoveryRules} turns into a
 * ship-local boresight. The server sweep then applies that boresight to its arc and occlusion
 * calculations; neither this block nor a client makes a sensing decision.
 */
public final class SensorArrayBlock extends MachineryBlock {

    /** The direction the dish looks, across all six ship-local axes. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** The class line and key stats this block's item shows; empty for a block that has none. */
    private final Optional<ComponentClassTooltip> componentClass;

    public SensorArrayBlock(Properties properties) {
        this(properties, Optional.empty());
    }

    /**
     * A block of one component class (Issue #271), which shows that class and its key stats on
     * its item tooltip. What it authors is decided by discovery from the block's id alone.
     *
     * @param properties the block's placement properties
     * @param componentClass its class line and key stats
     */
    public SensorArrayBlock(Properties properties, ComponentClassTooltip componentClass) {
        this(properties, Optional.of(componentClass));
    }

    private SensorArrayBlock(Properties properties, Optional<ComponentClassTooltip> componentClass) {
        super(properties);
        this.componentClass = componentClass;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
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
        super.createBlockStateDefinition(builder);
        builder.add(FACING);
    }

    /** @return the class line and key stats this block's item shows, if it has a class */
    public Optional<ComponentClassTooltip> componentClass() {
        return componentClass;
    }

    @Override
    public void appendHoverText(
            ItemStack stack, @Nullable BlockGetter level, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, level, lines, flag);
        componentClass.ifPresent(tooltip -> tooltip.appendTo(lines));
    }
}
