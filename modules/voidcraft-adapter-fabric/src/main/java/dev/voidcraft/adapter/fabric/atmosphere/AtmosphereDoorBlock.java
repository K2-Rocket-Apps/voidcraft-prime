package dev.voidcraft.adapter.fabric.atmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A one-cell atmosphere aperture whose visible {@code OPEN} property is a projection only.
 *
 * <p>The domain's {@code DoorExtension} remains authoritative. A client or a block-state edit cannot open
 * it: the bootstrap projection mirrors committed component state into this property after discovery,
 * command, reload, automatic bulkhead transitions and crew walking up to it.
 *
 * <p>A hand on it (a right-click with the main hand) decides nothing here either. On the server it is
 * handed to the {@link UseHandler} the bootstrap installed, which queues it for the next tick's P3 and
 * puts it through the same door intake Damage Control's station key reaches, with the pressure interlock
 * in front of it and the server's own record of where the player is standing (Issue #279, ADR-0049 D8).
 * The client only answers that it used the block, so the arm swings.
 */
public final class AtmosphereDoorBlock extends Block {

    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    /** Where a hand on a door goes on the server: the bootstrap's crew door path. */
    @FunctionalInterface
    public interface UseHandler {
        /**
         * A player's hand on a door block, on the server thread.
         *
         * @param player who
         * @param level the level storing the block
         * @param pos where the level stores it
         * @param sneaking whether they asked for automatic rather than a toggle
         */
        void use(ServerPlayer player, ServerLevel level, BlockPos pos, boolean sneaking);
    }

    private static volatile UseHandler useHandler;

    public AtmosphereDoorBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(OPEN, false));
    }

    /**
     * Installs, or with {@code null} removes, the server's crew door path.
     *
     * @param handler the handler, or {@code null} between server runs
     */
    public static void installUseHandler(UseHandler handler) {
        useHandler = handler;
    }

    /**
     * Tells a player what became of their hand on a door, or why a door they walked up to stays shut, on
     * their action bar.
     *
     * @param player who
     * @param translationKey the line's key
     * @param argument the line's one argument (a pressure in kPa, for the lines that name one)
     */
    public static void tell(ServerPlayer player, String translationKey, String argument) {
        player.displayClientMessage(Component.translatable(translationKey, argument), true);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(OPEN);
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        UseHandler handler = useHandler;
        if (handler == null || !(level instanceof ServerLevel server) || !(player instanceof ServerPlayer crew)) {
            return InteractionResult.PASS;
        }
        handler.use(crew, server, pos.immutable(), player.isShiftKeyDown());
        return InteractionResult.CONSUME;
    }

    /** An open door is traversable; the component remains present so topology can name the aperture. */
    @SuppressWarnings("deprecation")
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos position, CollisionContext context) {
        return shapeFor(state);
    }

    @SuppressWarnings("deprecation")
    @Override
    public VoxelShape getCollisionShape(
            BlockState state, BlockGetter level, BlockPos position, CollisionContext context) {
        return shapeFor(state);
    }

    private static VoxelShape shapeFor(BlockState state) {
        return state.getValue(OPEN) ? Shapes.empty() : Shapes.block();
    }
}
