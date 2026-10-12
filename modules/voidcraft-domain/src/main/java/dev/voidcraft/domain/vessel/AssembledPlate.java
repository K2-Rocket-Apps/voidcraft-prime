package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * What {@link ShipConstructionPort#assemble} made: the engine's id for the new ship, which is only good for asking the
 * port about it, and the world block the plate was built around.
 *
 * @param engineShipId the engine's own number for the ship; not a Voidcraft identity
 * @param plateCentre the world block coordinate of the plate's centre block
 */
public record AssembledPlate(long engineShipId, BlockCell plateCentre) {

    public AssembledPlate {
        Objects.requireNonNull(plateCentre, "plateCentre");
    }
}
