package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Captain console screen. {@link #clickMenuButton} forwards to
 * {@link BridgeStationBlockEntity#handleButton}, matching every other console's menu shape. Captain
 * has no ship-system command of its own; the one kind of press its screen sends is the main viewer's
 * ({@link ViewerButtons}, ADR-0078), from its Viewer page. The Captain's operational overview travels
 * the {@code voidcraft:bridge_readout} channel; this {@link ContainerData} carries the viewer's words.
 */
public final class CaptainConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public CaptainConsoleMenu(int syncId, Inventory inventory) {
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
    public CaptainConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.captainMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
    }

    /**
     * @param index a status index declared by {@link BridgeStationBlockEntity}
     * @return its synced value
     */
    public int status(int index) {
        return data.get(index);
    }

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
