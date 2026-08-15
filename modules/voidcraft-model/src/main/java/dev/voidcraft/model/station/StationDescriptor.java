package dev.voidcraft.model.station;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One physical station bound to one ship-local block cell.
 *
 * <p>The binding is a cell, not a room, a compartment, or a named deck. Issue #18's acceptance
 * criterion is extensible layouts "without hard-coded ship rooms", and a builder who welds a
 * second engineering console onto a hull plate gets a second engineering station without any
 * Voidcraft code learning what a plate is.
 *
 * <p>The cell is ship-local ({@link dev.voidcraft.model.space.CoordinateSpace#BLOCK}). Proximity
 * against an operator is therefore computed in that same space by whoever holds the world
 * transform; nothing here mixes it with world coordinates.
 *
 * @param id the server-minted station identity
 * @param ship the ship the station is welded to
 * @param role what the station is for
 * @param cell the ship-local block the station occupies
 * @param sharing whether the station admits concurrent leases
 */
public record StationDescriptor(
        StationId id, ShipKey ship, StationRole role, BlockCell cell, ControlSharing sharing) {

    public StationDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(sharing, "sharing");
    }
}
