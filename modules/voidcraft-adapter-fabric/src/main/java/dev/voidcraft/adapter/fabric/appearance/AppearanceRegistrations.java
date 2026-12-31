package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
import dev.voidcraft.contract.appearance.AppearanceEdit;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the appearance tool, its chunk attachment, its channels and the interactions that drive it.
 *
 * <p>The interactions run on both sides. The client opens the panel and marks corners, which are its own business;
 * the server decides every change. Both reach the same branch because both read the same held items and the same
 * sneak state.
 */
public final class AppearanceRegistrations {

    /** The tool. */
    public static final AppearanceToolItem APPEARANCE_TOOL = new AppearanceToolItem(new FabricItemSettings()
            .stacksTo(1));

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/appearance");
    private static final AppearanceWorlds WORLDS = new AppearanceWorlds();

    /** What the client does when the tool is used: installed by the client entry point, inert on a server. */
    public interface ClientHooks {

        /**
         * @param level the level in which the ray started
         * @param hit the selected block
         * @return the storage level, including when the ray started outside a hull
         */
        default Level storage(Level level, BlockHitResult hit) {
            return level;
        }

        /**
         * Opens the panel on a block.
         *
         * @param level where the block is stored
         * @param hit where the block was clicked
         */
        void openFor(Level level, BlockHitResult hit);

        /** Opens the panel on the area between the marked corners, if both are marked. */
        void openArea();

        /**
         * Marks a corner.
         *
         * @param level where the block is stored
         * @param pos the block
         * @param second whether it is the second corner (sneak) rather than the first
         */
        void markCorner(Level level, BlockPos pos, boolean second);
    }

    private static volatile ClientHooks clientHooks = new ClientHooks() {
        @Override
        public void openFor(Level level, BlockHitResult hit) {
        }

        @Override
        public void openArea() {
        }

        @Override
        public void markCorner(Level level, BlockPos pos, boolean second) {
        }
    };

    private AppearanceRegistrations() {
    }

    /** Registers the tool and everything it needs, once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.ITEM, AppearanceIds.APPEARANCE_TOOL, APPEARANCE_TOOL);
        // Touching the attachment type registers it before any chunk is read.
        Objects.requireNonNull(AppearanceService.ATTACHMENT, "attachment");
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> entries.accept(APPEARANCE_TOOL));
        UseBlockCallback.EVENT.register(AppearanceRegistrations::use);
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> attack(player, level, pos));
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) ->
                AppearanceService.onPlayerBroke(level, pos));
        ProfileCallbacks.end(TickWork.SILHOUETTES, AppearanceService::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> entered(handler.getPlayer()));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, from, to) -> entered(player));
        ServerPlayerEvents.AFTER_RESPAWN.register((before, after, alive) -> entered(after));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            WORLDS.leave(handler.getPlayer().getUUID());
            AppearanceService.cancel(handler.getPlayer().getUUID());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            WORLDS.clear();
            AppearanceService.reset();
        });
        ServerPlayNetworking.registerGlobalReceiver(AppearanceChannels.REQUEST,
                (server, player, handler, buf, sender) -> {
                    byte[] bytes;
                    try {
                        bytes = buf.readByteArray(AppearanceEdit.MAX_BYTES);
                        if (buf.isReadable()) {
                            return;
                        }
                    } catch (RuntimeException oversized) {
                        bytes = null;
                    }
                    Optional<AppearanceEdit> request = AppearanceEdit.decode(bytes);
                    if (request.isEmpty()) {
                        LOG.debug("dropped a malformed appearance request from {}",
                                player.getGameProfile().getName());
                        return;
                    }
                    java.util.UUID id = player.getUUID();
                    WORLDS.capture(id, request.get()).ifPresent(click -> server.execute(() -> {
                        ServerPlayer current = server.getPlayerList().getPlayer(id);
                        if (current == player && WORLDS.current(id, click)) {
                            AppearanceService.handle(current, click.block(), request.get().request());
                        }
                    }));
                });
    }

    private static void entered(ServerPlayer player) {
        var world = player.serverLevel().dimension().location();
        AppearanceService.stopSweep(player.getUUID());
        long visit = WORLDS.enter(player.getUUID(), new DimensionKey(world.getNamespace(), world.getPath()));
        var message = PacketByteBufs.create();
        message.writeLong(visit);
        ServerPlayNetworking.send(player, AppearanceChannels.VISIT, message);
    }

    /**
     * Installs the client's half. Called once by the client entry point.
     *
     * @param hooks the client's hooks
     */
    public static void installClientHooks(ClientHooks hooks) {
        clientHooks = Objects.requireNonNull(hooks, "hooks");
    }

    /** @return the installed client hooks, inert on a dedicated server */
    public static ClientHooks clientHooks() {
        return clientHooks;
    }

    private static InteractionResult use(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (player.isSpectator() || !(player.getMainHandItem().getItem() instanceof AppearanceToolItem)) {
            return InteractionResult.PASS;
        }
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        BlockPos pos = hit.getBlockPos();
        Level storage = level.isClientSide() ? clientHooks.storage(level, hit) : level;
        if (storage != level || level instanceof PlacedBlocks.Aboard || player.level() instanceof PlacedBlocks.Aboard
                || ShipBand.contains(pos.getX(), pos.getY(), pos.getZ())) {
            // FAIL cancels the client interaction before the server can send a reason.
            player.displayClientMessage(Component.translatable("voidcraft.appearance.private_level"), true);
            return InteractionResult.FAIL;
        }
        if (player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer server) {
                AppearanceService.restoreSingle(server, pos);
            }
            return InteractionResult.SUCCESS;
        }
        if (player.getOffhandItem().getItem() instanceof BlockItem block
                && AppearanceStates.canWear(block.getBlock().defaultBlockState())) {
            if (player instanceof ServerPlayer server) {
                AppearanceService.applySingle(server, pos, block.getBlock());
            }
            return InteractionResult.SUCCESS;
        }
        if (level.isClientSide()) {
            clientHooks.openFor(level, hit);
        }
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult attack(Player player, Level level, BlockPos pos) {
        if (player.isSpectator() || !(player.getMainHandItem().getItem() instanceof AppearanceToolItem)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            clientHooks.markCorner(level, pos, player.isShiftKeyDown());
        }
        // FAIL on both sides: no break, no swing, and nothing sent to the server for it.
        return InteractionResult.FAIL;
    }
}
