package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/** The synced, read-only menu behind the external-view instrument screen. */
public final class BridgeViewportMenu extends AbstractContainerMenu {

    private final ContainerData data;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public BridgeViewportMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, new SimpleContainerData(BridgeViewportBlockEntity.STATUS_SIZE));
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu sync id
     * @param inventory the opening player's inventory
     * @param data the live status data
     */
    public BridgeViewportMenu(int syncId, Inventory inventory, ContainerData data) {
        super(BridgeRegistrations.viewportMenuType(), syncId);
        this.data = data;
        addDataSlots(data);
    }

    /**
     * The live status field at one index.
     *
     * @param index the index, see {@link BridgeViewportBlockEntity}'s {@code IDX_*} constants
     * @return the value
     */
    public int status(int index) {
        return data.get(index);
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
