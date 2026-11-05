package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * The Transporter Operations console's menu (ADR-0152). Its keys (source and destination pad, lock, energize,
 * energize self, abort, standby) are menu buttons decided by the station pipeline under the session this menu holds
 * open; the installation's view travels {@code voidcraft:transporter_view} to the seat. Closing it releases the
 * seat, as every console's menu does; an operation in flight carries on, because it is the installation's.
 */
public final class TransporterConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /**
     * Client-side constructor: no block entity, a zeroed status array.
     *
     * @param syncId the menu's sync id
     * @param inventory the player's inventory
     */
    public TransporterConsoleMenu(int syncId, Inventory inventory) {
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
    public TransporterConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.transporterConsoleMenuType(), syncId);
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
            blockEntity.handleButton(player, buttonOnWire(id));
        }
        return true;
    }

    /**
     * Vanilla carries a menu button's id as a signed byte ({@code ServerboundContainerButtonClickPacket}), so on a
     * dedicated server 140 arrives as -116; a single-player world passes the packet unserialised and never shows it.
     * The transporter's keys are 140 to 255, so the byte is read back unsigned.
     *
     * @param id the id as the packet delivered it
     * @return the console's button id
     */
    public static int buttonOnWire(int id) {
        return id & 0xFF;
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
