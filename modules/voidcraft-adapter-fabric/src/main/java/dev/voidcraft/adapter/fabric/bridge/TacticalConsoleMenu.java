package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Tactical console screen. Same shape as {@link HelmConsoleMenu}: a
 * button-click command surface with no inventory slots. Unlike Helm and Engineering, Tactical's
 * live shield/weapon detail travels the {@code voidcraft:bridge_readout} channel rather than this
 * {@link ContainerData}, so {@link #status(int)} is not used by the screen; the data holder exists
 * only so this menu shares {@link BridgeStationBlockEntity}'s one synced-data lifecycle.
 */
public final class TacticalConsoleMenu extends AbstractContainerMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public TacticalConsoleMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, new SimpleContainerData(BridgeStationBlockEntity.HELM_STATUS_SIZE), null);
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu sync id
     * @param inventory the opening player's inventory
     * @param data the live status data
     * @param blockEntity the console
     */
    public TacticalConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.tacticalMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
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
