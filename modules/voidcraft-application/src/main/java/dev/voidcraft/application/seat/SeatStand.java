package dev.voidcraft.application.seat;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a player who stands up from a chair is put (ADR-0128 D5).
 *
 * @param dimension the level to put them in
 * @param feet where their feet go, in the world, through the ship's live frame
 * @param ship the ship they are put aboard
 * @param shipFeet the same point in her own frame, for the client's ship-frame placement (ADR-0075, ADR-0079)
 * @param clear false when no cell around the chair had room and they were put on top of it regardless
 */
public record SeatStand(DimensionKey dimension, WorldPoint feet, ShipKey ship, ModelPoint shipFeet, boolean clear) {

    public SeatStand {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(feet, "feet");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(shipFeet, "shipFeet");
    }
}
