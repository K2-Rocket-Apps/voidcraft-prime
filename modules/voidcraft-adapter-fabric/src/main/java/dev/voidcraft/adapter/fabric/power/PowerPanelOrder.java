package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;
import net.minecraft.network.FriendlyByteBuf;

/**
 * {@code voidcraft:power_panel_order} version 2, exactly {@link #BYTES} bytes: one press on an Engineering console's
 * power panel. A breaker is named by its number and its cell, so a press made before a breaker was lost cannot throw
 * the one that took its number.
 *
 * @param menu the container id the press was made on
 * @param ship the ship the panel showed
 * @param action what was pressed
 * @param number the breaker's number, 1 first; 0 for the lock order
 * @param cell the breaker's ship-local cell as the panel showed it; the origin for the lock order
 * @param closed close or open the breaker; false for the lock order
 */
public record PowerPanelOrder(int menu, long ship, Action action, int number, BlockCell cell, boolean closed) {
    /** The order's exact length. */
    public static final int BYTES = 27;

    /** No cell: the lock order's. */
    public static final BlockCell NO_CELL = new BlockCell(0, 0, 0);

    /**
     * A breaker as the ship computer numbers it.
     *
     * @param cell its ship-local cell
     * @param component its component
     */
    public record Numbered(BlockCell cell, ComponentKey component) {}

    /** What was pressed. The ordinals are the wire values. */
    public enum Action {
        SET_BREAKER, LOCK_OFF
    }

    /**
     * The command a console submits for an order.
     *
     * @param kind the command kind
     * @param target its target
     * @param payload its payload
     */
    public record Submit(StationCommandKind kind, CommandTarget target, CommandPayload payload) {}

    public PowerPanelOrder {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(cell, "cell");
        if (menu < 0) {
            throw new IllegalArgumentException("menu id must not be negative");
        }
        if (action == Action.SET_BREAKER && (number < 1 || number > PowerPanelReport.MAX_BREAKERS)) {
            throw new IllegalArgumentException("breaker number 1 to " + PowerPanelReport.MAX_BREAKERS);
        }
        if (action == Action.LOCK_OFF && (number != 0 || closed || !cell.equals(NO_CELL))) {
            throw new IllegalArgumentException("the lock order names no breaker");
        }
    }

    /**
     * @param buf where to write the {@link #BYTES} bytes
     */
    public void write(FriendlyByteBuf buf) {
        buf.writeInt(menu).writeLong(ship).writeByte(action.ordinal()).writeByte(number);
        buf.writeInt(cell.x()).writeInt(cell.y()).writeInt(cell.z()).writeByte(closed ? 1 : 0);
    }

    /**
     * @param buf the whole packet
     * @return the order, empty when it is not exactly a valid order
     */
    public static Optional<PowerPanelOrder> read(FriendlyByteBuf buf) {
        if (buf.readableBytes() != BYTES) {
            return Optional.empty();
        }
        int menu = buf.readInt();
        long ship = buf.readLong();
        int action = buf.readUnsignedByte();
        int number = buf.readUnsignedByte();
        BlockCell cell = new BlockCell(buf.readInt(), buf.readInt(), buf.readInt());
        int closed = buf.readUnsignedByte();
        if (action >= Action.values().length || closed > 1) {
            return Optional.empty();
        }
        try {
            return Optional.of(new PowerPanelOrder(menu, ship, Action.values()[action], number, cell, closed == 1));
        } catch (IllegalArgumentException refused) {
            return Optional.empty();
        }
    }

    /**
     * What the console should submit for this order, from its own session; nothing unless the player's open menu is
     * this Engineering console and it attends the ship the panel showed, and for a breaker unless its number still
     * names the cell the panel showed.
     *
     * @param openMenu the container id of the player's open menu
     * @param engineering whether that menu is an Engineering console's
     * @param attended the ship the console attends for this player, empty when none
     * @param breaker a breaker by its number, as the ship computer numbers them
     * @return the command, empty when the order is ignored
     */
    public Optional<Submit> plan(int openMenu, boolean engineering, Optional<ShipKey> attended,
            IntFunction<Optional<Numbered>> breaker) {
        if (!engineering || openMenu != menu || attended.filter(key -> key.value() == ship).isEmpty()) {
            return Optional.empty();
        }
        return switch (action) {
            case SET_BREAKER -> breaker.apply(number).filter(numbered -> numbered.cell().equals(cell))
                    .map(numbered -> new Submit(StationCommandKinds.POWER_REQUEST_BREAKER,
                            new CommandTarget.OnComponent(numbered.component()),
                            new CommandPayload.BreakerPayload(closed)));
            case LOCK_OFF -> Optional.of(new Submit(StationCommandKinds.POWER_RELEASE_LIFE_SUPPORT_LOCK,
                    new CommandTarget.OnShip(attended.orElseThrow()),
                    new CommandPayload.LifeSupportLockReleasePayload()));
        };
    }
}
