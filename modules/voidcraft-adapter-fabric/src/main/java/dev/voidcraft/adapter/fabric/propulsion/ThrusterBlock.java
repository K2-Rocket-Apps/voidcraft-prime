package dev.voidcraft.adapter.fabric.propulsion;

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
 * A placed maneuvering thruster or main engine: one class, two registered instances.
 *
 * <p>Plain blocks rather than block entities, matching Issue #36's emitters and Issue #33's
 * conduits. An actuator's whole state — rating, control state, power fraction, committed
 * throttle — lives in the component registry, keyed by the component the discovery pass authored
 * from this block. A block entity would be a second home for state that already has one, and the
 * first thing to disagree with it. <b>The block is provenance; the component is authority.</b>
 * Nothing here applies force: placing one authors a component that the allocator may or may not
 * choose to use.
 *
 * <p><b>{@link #FACING} is the whole reason this class exists.</b> It is the full six-way
 * {@code FACING} rather than the horizontal one a console uses, because a ship needs to push up
 * and down as much as it needs to push forward.
 *
 * <p>On placement it takes {@code getNearestLookingDirection().getOpposite()}, the same
 * front-faces-the-player rule vanilla's own directional blocks use, so <b>the nozzle points back
 * at whoever placed it and the hull is shoved away from them</b>. That is the natural result
 * rather than a coincidence: standing outside a hull and bolting a thruster to its aft face gives
 * you a nozzle exhausting aft and a ship that accelerates forward. The exhaust leaves along
 * {@code FACING}; the force on the hull is the opposite, which is
 * {@code ThrusterDiscoveryRules.thrustAxisOf} and is tested there over all six facings.
 *
 * <p>{@link #rotate} and {@link #mirror} are overridden so a structure block, a Create-style
 * contraption, or any other consumer of Minecraft's own transform hooks moves the nozzle with the
 * hull instead of leaving it pointing at the old heading.
 */
public final class ThrusterBlock extends MachineryBlock {

    /** Which way the nozzle points, and therefore where the exhaust goes. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** The class line and key stats this block's item shows; empty for a block that has none. */
    private final Optional<ComponentClassTooltip> componentClass;

    /**
     * @param properties the block's placement properties
     */
    public ThrusterBlock(Properties properties) {
        this(properties, Optional.empty());
    }

    /**
     * A block of one component class (Issue #271), which shows that class and its key stats on
     * its item tooltip. What it authors is decided by discovery from the block's id alone.
     *
     * @param properties the block's placement properties
     * @param componentClass its class line and key stats
     */
    public ThrusterBlock(Properties properties, ComponentClassTooltip componentClass) {
        this(properties, Optional.of(componentClass));
    }

    private ThrusterBlock(Properties properties, Optional<ComponentClassTooltip> componentClass) {
        super(properties);
        this.componentClass = componentClass;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getNearestLookingDirection().getOpposite());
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
