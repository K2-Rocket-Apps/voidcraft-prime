package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The Operations console's menu (ADR-0119): the tractor beams' own console. It carries the same synced status
 * words every console carries; what the beams are doing reaches the seat on its own readiness report, and every
 * key press goes back through {@link BridgeStationBlockEntity#handleButton}.
 */
public final class OperationsConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    /** Screen-local navigation only: keep tractor action IDs unchanged. */
    public static final int BUTTON_NEXT_EMITTERS = 127;
    private final ContainerData data;
    private final ContainerData emitterPage = new SimpleContainerData(1);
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
        addDataSlots(emitterPage);
    }

    /** The authoritative page, synchronized by vanilla container data. */
    public int emitterPage() {
        return emitterPage.get(0);
    }

    /**
     * Page starts at zero and wraps over pairs, never going beyond the reported emitters: all twelve an Operations
     * report carries, so T7 to T12 can be ordered alone too (the cap was six, from before tractor v2).
     */
    static int nextPage(int currentPage, int emitterCount) {
        int pages = Math.max(1, (Math.min(dev.voidcraft.contract.tactical.TacticalReadinessProjection.MAXIMUM_TRACTORS,
                Math.max(0, emitterCount)) + 1) / 2);
        return (Math.max(0, currentPage) + 1) % pages;
    }

    @Override
    public Optional<BridgeStationBlockEntity> console() {
        return Optional.ofNullable(blockEntity);
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (blockEntity == null) {
            return true;
        }
        int count = blockEntity.tractorEmitterCount();
        if (id == BUTTON_NEXT_EMITTERS) {
            emitterPage.set(0, nextPage(emitterPage(), count));
            return true;
        }
        // The same two signed-byte tractor IDs target the pair displayed on this menu's page.
        int pages = Math.max(1, (count + 1) / 2);
        int page = Math.min(emitterPage(), pages - 1);
        blockEntity.handleButton(player, id, page * 2);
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
