package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.adapter.fabric.drone.DroneConsoleSeat;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** Open Damage Control seat, including the repair-drone controls and scoped telemetry. */
public final class DamageControlConsoleMenu extends AbstractContainerMenu implements DroneConsoleSeat {

    private final State drones = new State();

    @Override
    public State drones() {
        return drones;
    }

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public DamageControlConsoleMenu(int syncId, Inventory inventory) {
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
    public DamageControlConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.damageControlMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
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
