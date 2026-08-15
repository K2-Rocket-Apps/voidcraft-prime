package dev.voidcraft.model.station;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * One named station-protocol refusal.
 *
 * <p>The ship and station are optional because the stages that run first are not allowed to know
 * them: stages 0 to 3 execute with authoritative-state reads closed, so an unauthenticated or
 * replayed submission is refused without ever confirming that the ship in the envelope exists.
 * A fault that always carried a resolved ship would be the oracle those stages exist to prevent.
 *
 * @param code the refusal
 * @param ship the ship, when the refusing stage had already resolved one
 * @param station the station, when the refusing stage had already resolved one
 */
public record StationFault(StationFaultCode code, Optional<ShipKey> ship, Optional<StationId> station) {

    public StationFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
    }

    /**
     * A refusal with no resolved context.
     *
     * @param code the refusal
     * @return the fault
     */
    public static StationFault of(StationFaultCode code) {
        return new StationFault(code, Optional.empty(), Optional.empty());
    }

    /**
     * A refusal that names the ship it was decided against.
     *
     * @param code the refusal
     * @param ship the ship
     * @return the fault
     */
    public static StationFault of(StationFaultCode code, ShipKey ship) {
        return new StationFault(code, Optional.of(ship), Optional.empty());
    }

    /**
     * A refusal that names the ship and station it was decided against.
     *
     * @param code the refusal
     * @param ship the ship
     * @param station the station
     * @return the fault
     */
    public static StationFault of(StationFaultCode code, ShipKey ship, StationId station) {
        return new StationFault(code, Optional.of(ship), Optional.of(station));
    }

    /**
     * How this fault must be handled.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return code.faultClass();
    }
}
