package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Tactical console screen.
 *
 * <p>It carries almost nothing, and that is the design rather than an unfinished state: what
 * Tactical reads is <b>per observer</b>, not per hull. This seat's own locks — with their state,
 * quality, acquisition progress, committed cause, and the interference against its own suite —
 * already reach this player on {@code voidcraft:science_report}, filtered by the server to what
 * this observer is entitled to know (Issue #36). A {@link ContainerData} is a per-hull channel
 * open to whoever has the block in front of them, so republishing any of that here would be a
 * second, wider path to facts the narrow one already delivers correctly.
 *
 * <p>What does belong here is the one fact that is the hull's rather than the observer's: the
 * ship's alert level, which draws this console's border the same way it draws Helm's and
 * Engineering's.
 *
 * <p>There is no command surface yet. Designating a target is {@code TARGETING_SELECT}, which
 * needs a target to name — the contact list this console does not yet draw (Issue #162). Adding a
 * button with nothing to point it at would be inventing a command path rather than building one.
 */
public final class TacticalConsoleMenu extends AbstractContainerMenu {

    private final ContainerData data;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public TacticalConsoleMenu(int syncId, Inventory inventory) {
        this(syncId, inventory, new SimpleContainerData(BridgeStationBlockEntity.STATUS_SIZE), null);
    }

    /**
     * Server-side constructor.
     *
     * @param syncId the menu sync id
     * @param inventory the opening player's inventory
     * @param data the live status data
     * @param blockEntity the console, so closing the screen leaves the seat
     */
    public TacticalConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.tacticalMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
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
