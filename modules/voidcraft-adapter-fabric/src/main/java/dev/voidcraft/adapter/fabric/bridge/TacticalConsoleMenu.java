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
 * The synced menu behind the Tactical console screen.
 *
 * <p>The menu carries the crew's own vessel name at opening, the ship's alert level ({@code
 * TAC_IDX_SHIP_ALERT}), which draws this console's border the same way it draws Helm's and
 * Engineering's, and the button-click command surface for the shield overcharge, weapon/launcher
 * fire, and point-defense-mode presets {@link BridgeStationBlockEntity#handleTacticalButton}
 * applies. Everything else Tactical shows — shield region detail, and this seat's own locks —
 * travels a narrower channel than this per-hull {@link ContainerData}: shield/weapon detail rides
 * the role-gated {@code voidcraft:bridge_readout} channel (Issue #135), and this seat's locks
 * arrive on {@code voidcraft:science_report}, filtered by the server to what this observer is
 * entitled to know (Issue #36). Republishing either through this wider, per-hull channel would be
 * a second, duplicate path to facts the narrow ones already deliver correctly.
 */
public final class TacticalConsoleMenu extends AbstractContainerMenu implements ConsoleMenu {

    private final ContainerData data;
    private final ContainerData label = new SimpleContainerData(12);
    @Nullable
    private final BridgeStationBlockEntity blockEntity;

    /** Client-side constructor: an empty data holder, filled by vanilla sync. */
    public TacticalConsoleMenu(int syncId, Inventory inventory) {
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
    public TacticalConsoleMenu(
            int syncId, Inventory inventory, ContainerData data, @Nullable BridgeStationBlockEntity blockEntity) {
        super(BridgeRegistrations.tacticalMenuType(), syncId);
        this.data = data;
        this.blockEntity = blockEntity;
        addDataSlots(data);
        if (blockEntity != null) {
            blockEntity.attendedShip(inventory.player).map(TacticalFleetChannel::aboard)
                    .ifPresent(name -> encodeLabel(label, name));
        }
        addDataSlots(label);
    }

    // Vanilla menu properties are signed shorts. Pack two printable bitmap glyphs per property.
    // Only the opening snapshot changes. These slots never carry the name of another contact.
    static void encodeLabel(ContainerData slots, String name) {
        String upper = name.strip().toUpperCase(java.util.Locale.ROOT);
        for (int i = 0; i < slots.getCount(); i++) {
            int at = i * 2;
            slots.set(i, glyph(upper, at) | glyph(upper, at + 1) << 8);
        }
    }

    private static int glyph(String name, int at) {
        if (at >= name.length()) {
            return 0;
        }
        char ch = name.charAt(at);
        return ch >= 32 && ch <= 126 ? ch : '?';
    }

    static String decodeLabel(ContainerData slots) {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < slots.getCount(); i++) {
            int pair = slots.get(i);
            for (int shift = 0; shift <= 8; shift += 8) {
                int glyph = (pair >>> shift) & 255;
                if (glyph == 0) {
                    return name.toString();
                }
                name.append((char) glyph);
            }
        }
        return name.toString();
    }

    public String vesselName() {
        return decodeLabel(label);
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
