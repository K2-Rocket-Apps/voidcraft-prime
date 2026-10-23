package dev.voidcraft.adapter.fabric.devcommand;

import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * Developer-only settings menu. Button 0 updates the server-owned placement dialog preference;
 * the client-only accessibility switches are saved by the client settings screen itself.
 */
public final class DevSettingsMenu extends AbstractContainerMenu {

    private static final ResourceLocation ID = new ResourceLocation("voidcraft", "dev_settings");
    private static MenuType<DevSettingsMenu> menuType;
    private final boolean initialPlacementPopup;

    private DevSettingsMenu(int syncId, boolean initialPlacementPopup) {
        super(menuType, syncId);
        this.initialPlacementPopup = initialPlacementPopup;
    }

    public static void registerAll() {
        menuType = Registry.register(BuiltInRegistries.MENU, ID,
                new ExtendedScreenHandlerType<>(DevSettingsMenu::client));
    }

    public static MenuType<DevSettingsMenu> menuType() {
        return menuType;
    }

    public static ExtendedScreenHandlerFactory factory(ServerPlayer player) {
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                buf.writeBoolean(DevUiSettings.placementPopupEnabled(target));
            }

            @Override
            public Component getDisplayName() {
                return Component.literal("VOIDCRAFT // DEVELOPER SETTINGS");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new DevSettingsMenu(syncId, DevUiSettings.placementPopupEnabled(player));
            }
        };
    }

    private static DevSettingsMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        boolean enabled = buf.readBoolean();
        DevUiSettings.setClientPopupEnabled(enabled);
        return new DevSettingsMenu(syncId, enabled);
    }

    public boolean initialPlacementPopup() {
        return initialPlacementPopup;
    }

    /** The menu may only mutate the setting while the server's developer gate is active. */
    static boolean canToggle(boolean developerMode, boolean operator) {
        return developerMode && operator;
    }

    /** One authoritative decision point, including the correction sent for every refused click. */
    static boolean applyButton(int id, boolean allowed, Runnable accepted, Runnable rejectedSync) {
        if (id != 0 || !allowed) {
            rejectedSync.run();
            return false;
        }
        accepted.run();
        return true;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer server)) {
            // The client only dispatches the button to the server.
            return id == 0;
        }
        return applyButton(id, canToggle(DevUiSettings.developerCommandsEnabled(), server.hasPermissions(4)),
                () -> DevUiSettings.togglePlacementPopup(server), () -> DevUiSettings.sync(server));
    }

    @Override
    public boolean stillValid(Player player) {
        if (!(player instanceof ServerPlayer server)) {
            return true;
        }
        boolean valid = canToggle(DevUiSettings.developerCommandsEnabled(), server.hasPermissions(4));
        if (!valid) {
            DevUiSettings.sync(server);
        }
        return valid;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
