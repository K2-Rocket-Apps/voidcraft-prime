package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Helm console screen. See {@link EngineeringConsoleMenu}: same
 * vanilla {@link ContainerData} sync, same button-click command surface, applied to Helm's
 * discrete maneuver presets instead of reactor commands.
 */
public final class HelmConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public HelmConsoleMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, BridgeStationBlockEntity.statusData(), null);
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu sync id
     * @param inventory the opening player's inventory
     * @param data the live status data
     * @param blockEntity the console
     */
    public HelmConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.helmMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
    }

    /**
     * The live status field at one index.
     *
     * @param index the index, see {@link BridgeStationBlockEntity}'s {@code HELM_IDX_*} constants
     * @return the value
     */
    public int status(int index) {
        return data.get(index);
    }

    /**
     * The console this menu is open on, server-side: what the {@code /helm} chat command submits
     * through, so a command typed at the Helm travels the same seat and lease as a key pressed there.
     *
     * @return the console, empty on the client
     */
    @Override
    public Optional<BridgeStationBlockEntity> console() {
        return Optional.ofNullable(blockEntity);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (blockEntity != null) {
            blockEntity.handleButton(player, id);
        }
        return true;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (blockEntity != null) {
            blockEntity.onMenuClosed(player);
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
