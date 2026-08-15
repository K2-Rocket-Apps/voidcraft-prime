package dev.voidcraft.model.helm;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable Helm-session failure.
 *
 * @param code what went wrong
 * @param ship the incarnation it went wrong for, empty when the call named none
 */
public record HelmFault(HelmFaultCode code, Optional<ShipHandle> ship) {

    public HelmFault {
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
    public static HelmFault of(HelmFaultCode code, ShipHandle ship) {
        return new HelmFault(code, Optional.of(ship));
    }

    /**
     * A fault about no particular ship.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static HelmFault of(HelmFaultCode code) {
        return new HelmFault(code, Optional.empty());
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
