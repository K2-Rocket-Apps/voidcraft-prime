package dev.voidcraft.adapter.fabric.weapon;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import java.util.List;
import java.util.Optional;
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
public class WeaponMountBlock extends Block {

    /** Which way the mount aims and fires. */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /** The class line and key stats this block's item shows; empty for a block that has none. */
    private final Optional<ComponentClassTooltip> componentClass;

    public WeaponMountBlock(Properties properties) {
        this(properties, Optional.empty());
    }

    /**
     * A block of one component class (Issue #271), which shows that class and its key stats on
     * its item tooltip. What it authors is decided by discovery from the block's id alone.
     *
     * @param properties the block's placement properties
     * @param componentClass its class line and key stats
     */
    public WeaponMountBlock(Properties properties, ComponentClassTooltip componentClass) {
        this(properties, Optional.of(componentClass));
    }

    /**
     * For a mount that carries more than the plain block, the flak cannon's turret (Issue #716).
     *
     * @param properties block properties
     * @param componentClass the class tooltip, or empty
     */
    protected WeaponMountBlock(Properties properties, Optional<ComponentClassTooltip> componentClass) {
        super(properties);
        this.componentClass = componentClass;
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
