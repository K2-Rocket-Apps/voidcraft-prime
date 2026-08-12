package dev.voidcraft.model.fault;

import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable Ship API failure.
 *
 * <p>Deliberately fixed-shape: a code and, when the failure is about a particular incarnation, the
 * handle it was about. There is no free-text detail field, because a per-call string is an
 * allocation channel a caller can drive and ADR-0002 spent five revisions removing those.
 * Provenance belongs in the causal journal, which has a declared schema and a bounded retention.
 *
 * @param code what went wrong
 * @param ship the incarnation it went wrong for, empty when the call named no ship
 */
public record ShipFault(FaultCode code, Optional<ShipHandle> ship) {

    public ShipFault {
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
    public static ShipFault of(FaultCode code, ShipHandle ship) {
        return new ShipFault(code, Optional.of(ship));
    }

    /**
     * A fault about no particular ship, such as a capability the deployment does not provide.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static ShipFault of(FaultCode code) {
        return new ShipFault(code, Optional.empty());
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
