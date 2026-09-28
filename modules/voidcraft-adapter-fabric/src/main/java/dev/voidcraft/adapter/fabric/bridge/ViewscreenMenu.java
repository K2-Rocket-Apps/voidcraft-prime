package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * The read-only, vanilla-synchronized menu behind the full-screen viewscreen view.
 *
 * <p>It carries the view, not a component key: the picture it shows is identified by the view and the
 * camera cell and facing it is taken from ({@link ViewscreenBlockEntity#viewKey}). Opening it seats
 * nobody, so it changes nothing; the viewer is changed from a console (ADR-0078 D3).
 */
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

    /** @return the view's camera cell, empty for the chase view or no camera */
    public Optional<BlockCell> cameraCell() {
        if ((data.get(ViewscreenBlockEntity.IDX_CAMERA_FACING) & ViewscreenBlockEntity.HAS_CAMERA) == 0) {
            return Optional.empty();
        }
        return Optional.of(new BlockCell(
                ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_X_LOW),
                ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_Y_LOW),
                ViewscreenStatusWords.readInt(data, ViewscreenBlockEntity.IDX_CAMERA_Z_LOW)));
    }

    /** @return the view's camera facing */
    public BlockFacing cameraFacing() {
        return ViewscreenPersistedState.facingOf(data.get(ViewscreenBlockEntity.IDX_CAMERA_FACING) & 0xFF);
    }

    /** @return the ship's viewer as the screen last resolved it, empty before the first sync */
    public Optional<ViewerStatus> viewer() {
        return ViewerStatus.read(data.get(ViewscreenBlockEntity.IDX_VIEWER),
                data.get(ViewscreenBlockEntity.IDX_VIEWER + 1), data.get(ViewscreenBlockEntity.IDX_VIEWER + 2));
    }

    /**
     * The identity of the picture this screen shows, as its tiles compute it.
     *
     * @return the view key, zero before the first sync
     */
    public long viewKey() {
        return viewer().map(status -> ViewscreenBlockEntity.viewKey(status.view(), cameraCell(), cameraFacing()))
                .orElse(0L);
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
