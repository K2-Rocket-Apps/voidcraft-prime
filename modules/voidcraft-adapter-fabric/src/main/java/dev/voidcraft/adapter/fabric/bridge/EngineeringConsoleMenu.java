package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Engineering console screen.
 *
 * <p>Every field is read through {@link ContainerData}, vanilla's own int-array sync mechanism —
 * the same one furnaces and brewing stands use — so this class needs no bespoke networking code.
 * {@link #clickMenuButton} is the command surface: each id maps to one reactor station command,
 * decoded and submitted by {@link BridgeStationBlockEntity#handleButton}.
 */
public final class EngineeringConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public EngineeringConsoleMenu(int syncId, Inventory inventory) {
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
    public EngineeringConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.engineeringMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
    }

    /**
     * The live status field at one index.
     *
     * @param index the index, see {@link BridgeStationBlockEntity}'s {@code ENG_IDX_*} constants
     * @return the value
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
