package dev.voidcraft.model.damage;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable damage-pipeline failure.
 *
 * @param code what went wrong
 * @param ship the incarnation it went wrong for, empty when the call named none
 */
public record DamageFault(DamageFaultCode code, Optional<ShipHandle> ship) {

    public DamageFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(ship, "ship");
    }

    /**
     * A fault about a particular ship incarnation.
     *
     * @param code what went wrong
     * @param ship the incarnation
     * @return the fault
     */
    public static DamageFault of(DamageFaultCode code, ShipHandle ship) {
        return new DamageFault(code, Optional.of(ship));
    }

    /**
     * A fault about no particular ship.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static DamageFault of(DamageFaultCode code) {
        return new DamageFault(code, Optional.empty());
    }

    /**
     * How this fault must be handled, taken from its code so the two can never disagree.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return code.faultClass();
    }
}
