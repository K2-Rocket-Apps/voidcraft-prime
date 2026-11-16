package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;

/**
 * The pressure on the far side of a ship's vacuum-facing doors.
 *
 * <p>The compartment model prices "outside" as vacuum, which is true in {@code voidcraft:space} and
 * false on a landed ship, where the outside is the same open air life support already treats as
 * breathable. The door interlock and the airlock cycle share this one answer so a lock that opens
 * at once into open air and a door that agrees to open into it cannot disagree.
 */
@FunctionalInterface
public interface ExteriorAirPort {

    /** Outside is vacuum everywhere: the behaviour before this port existed. */
    ExteriorAirPort VACUUM = ship -> 0.0;

    /**
     * @param ship the incarnation
     * @return the exterior pressure in pascals, zero for vacuum
     */
    double pressurePascals(ShipHandle ship);

    /**
     * Open air at sea level anywhere but space, vacuum in space or when the ship's frame is unknown.
     * The same "not in space means breathable" rule {@code CrewAir} applies to people.
     *
     * @param shipState where the ship is
     * @return the port
     */
    static ExteriorAirPort byDimension(ShipStatePort shipState) {
        Objects.requireNonNull(shipState, "shipState");
        return ship -> {
            var frame = shipState.frameOf(ship);
            if (!frame.isAvailable() || DimensionGravity.SPACE.equals(frame.orElseThrow().dimension())) {
                return 0.0;
            }
            return AtmosphereTuning.SEA_LEVEL_PASCALS;
        };
    }
}
