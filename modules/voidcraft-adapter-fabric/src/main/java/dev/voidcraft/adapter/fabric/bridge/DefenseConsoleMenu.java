package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * The Defense Console's menu (ADR-0148). Its keys (polarization on and off, power level 1 to 4, stealth off,
 * camouflage, cloak) are menu buttons decided by the station pipeline under the session this menu
 * holds open; the ship's hull field report travels {@code voidcraft:defense_view} to the seat. Closing it releases the
 * seat, as every console's menu does.
 */
public final class DefenseConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /**
     * Client-side constructor: no block entity, a zeroed status array.
     *
     * @param syncId the menu's sync id
     * @param inventory the player's inventory
     */
    public DefenseConsoleMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, BridgeStationBlockEntity.statusData(), null);
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu's sync id
     * @param inventory the player's inventory
     * @param data the console's status words
     * @param blockEntity the console
     */
    public DefenseConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.defenseConsoleMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
    }

    /**
     * One status word.
     *
     * @param index the word
     * @return its value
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
