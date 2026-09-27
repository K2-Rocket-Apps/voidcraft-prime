package dev.voidcraft.adapter.fabric.orientation;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;

/**
 * The orientation dialog: sneak and right-click a Voidcraft block that faces a way, with an empty
 * hand, and choose which way it faces.
 *
 * <p>A player building a ship by hand could only set a mount's or a nozzle's facing by where they
 * stood when they placed it — the side of the hull they were looking at — and had no way to see
 * which way that was or to change it without breaking the block. The dialog names every side the
 * block allows by the ship's own sides, says what the facing does for that block, and turns it.
 */
public final class OrientationRegistrations {

    public static final ResourceLocation MENU = new ResourceLocation("voidcraft", "orientation");

    private static MenuType<OrientationMenu> menuType;

    private OrientationRegistrations() {
    }

    /** Registers the menu type and the sneak-use interaction, once at common initialization. */
    public static void registerAll() {
        menuType = Registry.register(BuiltInRegistries.MENU, MENU,
                new ExtendedScreenHandlerType<>(OrientationMenu::client));
        UseBlockCallback.EVENT.register(OrientationRegistrations::use);
    }

    /** @return the orientation menu type */
    public static MenuType<OrientationMenu> menuType() {
        return menuType;
    }

    private static InteractionResult use(Player player, net.minecraft.world.level.Level level, InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()
                || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        BlockPos pos = hit.getBlockPos();
        if (OrientationChoices.facingOf(level.getBlockState(pos)).isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer) {
            if (!serverPlayer.mayBuild() || !serverPlayer.mayInteract(server, pos)) {
                serverPlayer.displayClientMessage(Component.translatable("voidcraft.orientation.refused"), true);
                return InteractionResult.FAIL;
            }
            boolean onShip = onShip(server, pos);
            serverPlayer.openMenu(new ExtendedScreenHandlerFactory() {
                @Override
                public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                    buf.writeBlockPos(pos);
                    buf.writeBoolean(onShip);
                }

                @Override
                public Component getDisplayName() {
                    return Component.translatable("screen.voidcraft.orientation.title");
                }

                @Override
                public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                    return OrientationMenu.server(syncId, opener, pos, onShip).orElse(null);
                }
            });
        }
        return InteractionResult.SUCCESS;
    }

    private static boolean onShip(ServerLevel level, BlockPos pos) {
        var location = level.dimension().location();
        DimensionKey dimension = new DimensionKey(location.getNamespace(), location.getPath());
        BlockCell cell = new BlockCell(pos.getX(), pos.getY(), pos.getZ());
        return BridgeStationBridge.gateway()
                .flatMap(gateway -> gateway.siteOfPlacedBlock(dimension, cell))
                .isPresent();
    }
}
