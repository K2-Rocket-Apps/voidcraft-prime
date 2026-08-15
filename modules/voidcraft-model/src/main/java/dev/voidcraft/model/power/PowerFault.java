package dev.voidcraft.model.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable power engineering-command failure.
 *
 * @param code what went wrong
 * @param ship the incarnation it went wrong for, empty when the call named none
 * @param component the component it went wrong for, empty when the call named none
 */
public record PowerFault(
        PowerFaultCode code, Optional<ShipHandle> ship, Optional<ComponentKey> component) {

    public PowerFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(component, "component");
    }

    /**
     * A fault about no particular ship or component.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static PowerFault of(PowerFaultCode code) {
        return new PowerFault(code, Optional.empty(), Optional.empty());
    }

    /**
     * A fault about a particular ship incarnation.
     *
     * @param code what went wrong
     * @param ship the incarnation
     * @return the fault
     */
    public static PowerFault of(PowerFaultCode code, ShipHandle ship) {
        return new PowerFault(code, Optional.of(ship), Optional.empty());
    }

    /**
     * A fault about a particular component on a particular ship incarnation.
     *
     * @param code what went wrong
     * @param ship the incarnation
     * @param component the component
     * @return the fault
     */
    public static PowerFault of(PowerFaultCode code, ShipHandle ship, ComponentKey component) {
        return new PowerFault(code, Optional.of(ship), Optional.of(component));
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
