package dev.voidcraft.model.shield;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable shield-system failure.
 *
 * @param code what went wrong
 * @param ship the incarnation it went wrong for, empty when the call named none
 */
public record ShieldFault(ShieldFaultCode code, Optional<ShipHandle> ship) {

    public ShieldFault {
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
    public static ShieldFault of(ShieldFaultCode code, ShipHandle ship) {
        return new ShieldFault(code, Optional.of(ship));
    }

    /**
     * A fault about no particular ship.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static ShieldFault of(ShieldFaultCode code) {
        return new ShieldFault(code, Optional.empty());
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
