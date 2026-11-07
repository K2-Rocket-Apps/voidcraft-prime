package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.transporter.BeaconRatings;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The transport beacon (plan section 5.9, ADR-0152 Amendment 23): a knee-high tripod with a turning antenna head. On a
 * ship, discovery makes it her component; off one, placing it registers a world beacon owned by the placer's ship.
 * Its {@link BeaconSignal} is written by the server. Broken by a player off a ship, it drops an item that carries
 * what was left in its cell.
 */
public final class TransportBeaconBlock extends ComponentClassBlock
        implements net.minecraft.world.level.block.EntityBlock {

    /** Its look, written by the server. */
    public static final net.minecraft.world.level.block.state.properties.EnumProperty<BeaconSignal> SIGNAL =
            BeaconSignal.PROPERTY;

    /** The way its status face looks. */
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    private static final VoxelShape SHAPE = Block.box(2, 0, 2, 14, 12, 14);

    /**
     * What a removed world beacon's cell held, by its dimension and position, until the player who broke it is handed
     * its item. Bounded: cleared when it passes 64.
     */
    private static final Map<Removed, Long> LAST_REMOVED = new HashMap<>();

    private record Removed(net.minecraft.resources.ResourceKey<Level> dimension, BlockPos pos) {
    }

    /**
     * @param properties the block's properties
     * @param tooltip its line
     */
    public TransportBeaconBlock(Properties properties, ComponentClassTooltip tooltip) {
        super(properties, tooltip);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(SIGNAL, BeaconSignal.OFFLINE));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // Plan section 5.9: it needs the two cells over it free, where the person it is for stands.
        BlockPos pos = context.getClickedPos();
        for (int up = 1; up <= 2; up++) {
            if (!context.getLevel().getBlockState(pos.above(up)).canBeReplaced()) {
                return null;
            }
        }
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SIGNAL);
    }

    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel server) {
            TransportBeaconAuthority.placed(server, pos, placer instanceof ServerPlayer player
                    ? java.util.Optional.of(player) : java.util.Optional.empty(), TransportBeaconItem.cellOf(stack));
            // Its chirp on placement (plan section 5.9), the console's own, pitched up.
            level.playSound(null, pos, CombatSounds.event(CombatCue.TRANSPORTER_CONSOLE_ACTIVATE),
                    SoundSource.BLOCKS, 0.6f, 1.4f);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel server) {
            OptionalLong left = TransportBeaconAuthority.removed(server, pos);
            if (left.isPresent()) {
                if (LAST_REMOVED.size() > 64) {
                    LAST_REMOVED.clear();
                }
                LAST_REMOVED.put(new Removed(level.dimension(), pos.immutable()), left.getAsLong());
            }
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state, BlockEntity entity,
            ItemStack tool) {
        // Survival only: a creative break never calls this. The item carries the cell as it was.
        Long left = LAST_REMOVED.remove(new Removed(level.dimension(), pos.immutable()));
        ItemStack drop = new ItemStack(this);
        TransportBeaconItem.setCell(drop, left == null ? BeaconRatings.CELL_MILLI : left);
        Block.popResource(level, pos, drop);
        super.playerDestroy(level, player, pos, state, entity, tool);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TransporterEquipmentBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(Level level,
            BlockState state, net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        return TransporterEquipmentBlockEntity.tickerFor(level, type);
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
}
