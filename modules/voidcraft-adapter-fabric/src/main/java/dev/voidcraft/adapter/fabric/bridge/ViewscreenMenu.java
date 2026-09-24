package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/** The read-only, vanilla-synchronized menu behind the full-screen viewscreen view. */
public final class ViewscreenMenu extends AbstractContainerMenu {

    private final ContainerData data;

    /** Client-side constructor: vanilla fills the initial empty status holder. */
    public ViewscreenMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, new SimpleContainerData(ViewscreenBlockEntity.STATUS_SIZE));
    }

    /**
     * @param syncId vanilla menu synchronization id
     * @param inventory viewing player's inventory
     * @param data server-owned status words
     */
    public ViewscreenMenu(int syncId, Inventory inventory, ContainerData data) {
        super(BridgeRegistrations.viewscreenMenuType(), syncId);
        this.data = data;
        addDataSlots(data);
    }

    /**
     * @param index status index declared by {@link ViewscreenBlockEntity}
     * @return current server-synchronized value
     */
    public int status(int index) {
        return data.get(index);
    }

    /**
     * The server-selected component key reconstructed from vanilla's integer data slots.
     *
     * <p>The key is display routing data only: the server has already validated it against the
     * screen's placed-block owner before it reaches this menu.
     *
     * @return selected camera key, or zero while the screen has no bound camera
     */
    public long cameraKey() {
        return ViewscreenStatusWords.readLong(data, ViewscreenBlockEntity.IDX_CAMERA_KEY_WORD_0);
    }

    /** @return server-synchronized ship-local camera x coordinate */
    public int cameraX() {
        return ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_X_LOW);
    }

    /** @return server-synchronized ship-local camera y coordinate */
    public int cameraY() {
        return ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_Y_LOW);
    }

    /** @return server-synchronized ship-local camera z coordinate */
    public int cameraZ() {
        return ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_Z_LOW);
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
