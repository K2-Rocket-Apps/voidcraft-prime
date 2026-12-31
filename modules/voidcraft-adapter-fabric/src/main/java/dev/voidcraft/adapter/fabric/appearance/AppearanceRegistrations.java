package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.contract.appearance.AppearanceRequestCodec;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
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
 * Registers the appearance tool, its chunk attachment, its two channels and the interactions that drive it.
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
    private static final AppearanceRequestCodec CODEC = new AppearanceRequestCodec();

    /** What the client does when the tool is used: installed by the client entry point, inert on a server. */
    public interface ClientHooks {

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
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                AppearanceService.cancel(handler.getPlayer().getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> AppearanceService.reset());
        ServerPlayNetworking.registerGlobalReceiver(AppearanceChannels.REQUEST,
                (server, player, handler, buf, sender) -> {
                    byte[] bytes;
                    try {
                        bytes = buf.readByteArray(AppearanceRequestCodec.MAX_BYTES);
                    } catch (RuntimeException oversized) {
                        bytes = null;
                    }
                    Optional<AppearanceRequest> request = CODEC.decode(bytes);
                    if (request.isEmpty()) {
                        LOG.debug("dropped a malformed appearance request from {}",
                                player.getGameProfile().getName());
                        return;
                    }
                    // Decoded on the network thread; decided only on the server thread, for the player as they are
                    // then (a respawn replaces the ServerPlayer object).
                    java.util.UUID id = player.getUUID();
                    server.execute(() -> {
                        ServerPlayer current = server.getPlayerList().getPlayer(id);
                        if (current != null) {
                            AppearanceService.handle(current, request.get());
                        }
                    });
                });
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
