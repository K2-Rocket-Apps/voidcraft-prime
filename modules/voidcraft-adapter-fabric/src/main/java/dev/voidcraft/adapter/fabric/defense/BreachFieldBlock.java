package dev.voidcraft.adapter.fabric.defense;

import dev.voidcraft.model.hullfield.BreachFieldPhase;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * An emergency breach field (Issue #548, ADR-0148): an energised membrane the hull field system places in the cells
 * of a hole it seals.
 *
 * <p><b>It can never be kept.</b> No item exists for it, it drops nothing, pick-block gives nothing, pistons cannot
 * move it, survival players cannot break it, and copying a ship copies it as air. Above all it checks its own owner:
 * every {@link #CHECK_TICKS} it asks {@link BreachFieldAuthority} whether the field system's ledger still holds its
 * cell, and is removed when it does not — through the ship's own field system on a ship, by itself anywhere else. A
 * scheduled tick is saved with its chunk, so a field left behind by a crash, a corrupt save, an unloaded ship or an
 * operator's {@code /setblock} is found and removed the next time its chunk is loaded.
 *
 * <p><b>It is replaceable.</b> A player repairing the hull places plating straight into a field cell; the field
 * system sees the structure change and the field shrinks by that cell.
 *
 * <p><b>It is a force field, not a block to look at.</b> No phase has a model or an outline: the client draws the
 * field itself, a shimmering membrane over the hole, from the field system's own state (the projection reaching the
 * hole, the seal spreading over it, then the rest of the hole). {@code phase=forming} has no collision;
 * {@code stable} and {@code unstable} hold crew back, keep the air in, and can be clicked to place plating back into
 * their cell.
 */
public final class BreachFieldBlock extends Block {

    /** How often a field block asks whether it is still owned: every 5 s. */
    public static final int CHECK_TICKS = 100;

    /** The block-state values of {@code phase}: the three phases a field with blocks can be in. */
    public enum Phase implements StringRepresentable {
        /** Being projected; no collision. */
        FORMING(BreachFieldPhase.FORMING),
        /** Up and sealing. */
        STABLE(BreachFieldPhase.STABLE),
        /** Up, sealing, and visibly failing. */
        UNSTABLE(BreachFieldPhase.UNSTABLE);

        private final BreachFieldPhase phase;

        Phase(BreachFieldPhase phase) {
            this.phase = phase;
        }

        /** @return the domain phase this value names */
        public BreachFieldPhase phase() {
            return phase;
        }

        @Override
        public String getSerializedName() {
            return phase.blockStateValue();
        }

        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The field's phase. */
    public static final EnumProperty<Phase> PHASE = EnumProperty.create("phase", Phase.class);

    /**
     * @param properties the block's properties
     */
    public BreachFieldBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(PHASE, Phase.FORMING));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PHASE);
    }

    @Override
    public VoxelShape getCollisionShape(
            BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(PHASE) == Phase.FORMING ? Shapes.empty() : Shapes.block();
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.getValue(PHASE) == Phase.FORMING ? Shapes.empty() : Shapes.block();
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        // Drawn by the client's hull field renderer as a force field, never as a block.
        return RenderShape.INVISIBLE;
    }

    @Override
    public boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        // A repair: whatever a player places into a field cell takes it over, and the field shrinks.
        return true;
    }

    @Override
    public boolean canBeReplaced(BlockState state, Fluid fluid) {
        return false;
    }

    @Override
    public ItemStack getCloneItemStack(BlockGetter level, BlockPos pos, BlockState state) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    public float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1.0f;
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean skipRendering(BlockState state, BlockState neighbour, net.minecraft.core.Direction direction) {
        // Two field cells side by side draw one membrane, not a wall between them.
        return neighbour.is(this) || super.skipRendering(state, neighbour, direction);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        super.onPlace(state, level, pos, previous, moved);
        if (!level.isClientSide() && !previous.is(this)) {
            level.scheduleTick(pos, this, CHECK_TICKS);
        }
    }

    @Override
    public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        switch (BreachFieldAuthority.check(level, pos)) {
            case NOT_ON_SHIP -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            case UNOWNED_ON_SHIP -> {
                // The ship's field system has queued the removal through the Ship API; ask once more in case the
                // ship unloads before its next commit.
                level.scheduleTick(pos, this, CHECK_TICKS);
            }
            case OWNED, UNKNOWN -> level.scheduleTick(pos, this, CHECK_TICKS);
        }
    }
}
