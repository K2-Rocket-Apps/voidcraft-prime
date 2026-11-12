package dev.voidcraft.adapter.fabric.orientation;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.devcommand.DevUiSettings;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;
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
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.BlockHitResult;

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

    /**
     * Where a level-stored block is in the world right now: for a ship's block, its cell centre carried
     * through the ship's live frame; empty when the position belongs to no ship or the ship's frame is
     * unavailable. Installed by the bootstrap from the Ship API (ADR-0002 D1), so this package names no
     * Valkyrien Skies type.
     */
    @FunctionalInterface
    public interface PlacedBlockLocator {

        /**
         * @param dimension the level's dimension
         * @param placement the level-stored (shipyard) block position
         * @return the block centre's current world position, empty when it is not a loaded ship's block
         */
        Optional<WorldPoint> worldCentreOfShipBlock(DimensionKey dimension, BlockCell placement);
    }

    private static MenuType<OrientationMenu> menuType;
    private static volatile PlacedBlockLocator locator = (dimension, placement) -> Optional.empty();

    private OrientationRegistrations() {
    }

    /** Registers the menu type and the orientation interactions, once at common initialization. */
    public static void registerAll() {
        menuType = Registry.register(BuiltInRegistries.MENU, MENU,
                new ExtendedScreenHandlerType<>(OrientationMenu::client));
        UseBlockCallback.EVENT.register(OrientationRegistrations::use);
    }

    /**
     * Installs the ship-block locator the server menu measures reach with.
     *
     * @param shipBlocks the locator
     */
    public static void installLocator(PlacedBlockLocator shipBlocks) {
        locator = Objects.requireNonNull(shipBlocks, "shipBlocks");
    }

    /**
     * Where a block the dialog opened on is in the world now.
     *
     * @param level the server level
     * @param pos the level-stored position
     * @param onShip whether the block belongs to a ship
     * @return the world centre, empty for a ship block whose frame is unavailable
     */
    static Optional<WorldPoint> worldCentre(ServerLevel level, BlockPos pos, boolean onShip) {
        if (!onShip) {
            return Optional.of(new WorldPoint(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        }
        return locator.worldCentreOfShipBlock(dimensionOf(level), new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
    }

    /** @return the orientation menu type */
    public static MenuType<OrientationMenu> menuType() {
        return menuType;
    }

    private static InteractionResult use(Player player, net.minecraft.world.level.Level level, InteractionHand hand,
            BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        if (player.getItemInHand(hand).getItem() instanceof BlockItem item
                && OrientationChoices.facingOf(item.getBlock().defaultBlockState()).isPresent()
                && DevUiSettings.placementPopupEnabled(player)) {
            BlockPlaceContext context = new BlockPlaceContext(player, hand, player.getItemInHand(hand), hit);
            if (item.getBlock().getStateForPlacement(context) == null) {
                return InteractionResult.PASS;
            }
            if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer
                    && serverPlayer.mayBuild() && serverPlayer.mayInteract(server, hit.getBlockPos())) {
                serverPlayer.openMenu(OrientationMenu.placementFactory(serverPlayer, hand, hit, item));
            }
            return InteractionResult.SUCCESS;
        }
        if (!player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()) {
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
                    buf.writeBoolean(false);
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

    private static DimensionKey dimensionOf(ServerLevel level) {
        var location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }

    static boolean onShip(ServerLevel level, BlockPos pos) {
        DimensionKey dimension = dimensionOf(level);
        BlockCell cell = new BlockCell(pos.getX(), pos.getY(), pos.getZ());
        return BridgeStationBridge.gateway()
                .flatMap(gateway -> gateway.siteOfPlacedBlock(dimension, cell))
                .isPresent();
    }
}
