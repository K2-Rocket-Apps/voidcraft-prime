package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The Operations console's menu (ADR-0119): the tractor beams' own console. It carries the same synced status
 * words every console carries; what the beams are doing reaches the seat on its own readiness report, and every
 * key press goes back through {@link BridgeStationBlockEntity#handleButton}.
 */
public final class OperationsConsoleMenu extends AbstractContainerMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public OperationsConsoleMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, BridgeStationBlockEntity.statusData(), null);
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu sync id
     * @param inventory the opening player's inventory
     * @param data the live status data
     * @param blockEntity the console, so closing the screen leaves the seat
     */
    public OperationsConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.operationsMenuType(), syncId);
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

    /**
     * The live status field at one index.
     *
     * @param index the index, see {@link BridgeStationBlockEntity}'s {@code TAC_IDX_*} constants
     * @return the value
     */
    public int status(int index) {
        return data.get(index);
    }

    /**
     * Leaves the seat when the screen closes, exactly as the other consoles do.
     *
     * <p>This is not housekeeping: an open station session is what makes this player a sensor
     * observer, so a session left open would keep the server publishing this seat's locks to a
     * player who has walked away from the console.
     */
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
