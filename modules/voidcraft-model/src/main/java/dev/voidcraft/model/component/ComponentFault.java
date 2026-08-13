package dev.voidcraft.model.component;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable component-registry failure.
 *
 * <p>Fixed-shape, matching {@link dev.voidcraft.model.fault.ShipFault}: a code and the identities
 * the call was about. There is no free-text detail field.
 *
 * @param code what went wrong
 * @param component the component it went wrong for, empty when the call named none
 * @param ship the ship it went wrong for, empty when the call named none
 */
public record ComponentFault(
        ComponentFaultCode code, Optional<ComponentKey> component, Optional<ShipKey> ship) {

    public ComponentFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(ship, "ship");
    }

    /**
     * A fault about a particular component on a particular ship.
     *
     * @param code what went wrong
     * @param component the component
     * @param ship the ship
     * @return the fault
     */
    public static ComponentFault of(ComponentFaultCode code, ComponentKey component, ShipKey ship) {
        return new ComponentFault(code, Optional.of(component), Optional.of(ship));
    }

    /**
     * A fault about a ship but no particular component, such as a region query.
     *
     * @param code what went wrong
     * @param ship the ship
     * @return the fault
     */
    public static ComponentFault of(ComponentFaultCode code, ShipKey ship) {
        return new ComponentFault(code, Optional.empty(), Optional.of(ship));
    }

    /**
     * A fault about no particular identity, such as an unknown type at register.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static ComponentFault of(ComponentFaultCode code) {
        return new ComponentFault(code, Optional.empty(), Optional.empty());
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
