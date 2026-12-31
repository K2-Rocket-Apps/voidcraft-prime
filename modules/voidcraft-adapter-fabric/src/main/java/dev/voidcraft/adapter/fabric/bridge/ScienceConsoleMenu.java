package dev.voidcraft.adapter.fabric.bridge;

import java.util.Optional;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * The synced menu behind the Science console screen. Same shape as {@link HelmConsoleMenu}: a
 * button-click command surface with no inventory slots. Science's live sensor/knowledge detail
 * travels the {@code voidcraft:bridge_readout} and {@code voidcraft:science} channels rather than
 * this {@link ContainerData}; what the data holder does carry is the console's own server-held array
 * selection (Issue #272, ADR-0071: {@code SCI_IDX_*}).
 */
public final class ScienceConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    private final DataSlot focus;
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public ScienceConsoleMenu(int syncId, Inventory inventory) {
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
    public ScienceConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.scienceMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
        // Unlike the shared array selector, this value belongs to the observer opening this exact menu.
        focus = addDataSlot(new DataSlot() {
            private int word;

            @Override
            public int get() {
                if (blockEntity == null) {
                    return word;
                }
                return blockEntity.sessionOf(inventory.player)
                        .flatMap(session -> blockEntity.boundShip().flatMap(ship -> BridgeStationBridge.statusSource()
                                .flatMap(source -> source.scanFocus(session, ship))))
                        .map(ScienceFocusButtons::word).orElse(0);
            }

            @Override
            public void set(int value) {
                word = value;
            }
        });
    }

    /**
     * The live status field at one index.
     *
     * @param index the index, see {@link BridgeStationBlockEntity}'s {@code SCI_IDX_*} constants
     * @return the value
     */
    public int status(int index) {
        return data.get(index);
    }

    /** This seat's feedback, empty when using automatic selection. */
    public Optional<dev.voidcraft.model.sensor.ScanFocusReadout> scanFocus() {
        return ScienceFocusButtons.decode(focus.get());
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
