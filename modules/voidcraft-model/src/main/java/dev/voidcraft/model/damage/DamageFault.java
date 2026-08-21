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
 * @param detail bounded server-owned reason, empty when the code is sufficient
 */
public record DamageFault(
        DamageFaultCode code, Optional<ShipHandle> ship, Optional<String> detail) {

    public DamageFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(detail, "detail");
        detail.ifPresent(value -> {
            if (value.isBlank() || value.length() > 120) {
                throw new IllegalArgumentException("damage fault detail must contain 1..120 characters");
            }
        });
    }

    public DamageFault(DamageFaultCode code, Optional<ShipHandle> ship) {
        this(code, ship, Optional.empty());
    }

    /**
     * A fault about a particular ship incarnation.
     *
     * @param code what went wrong
     * @param ship the incarnation
     * @return the fault
     */
    public static DamageFault of(DamageFaultCode code, ShipHandle ship) {
        return new DamageFault(code, Optional.of(ship), Optional.empty());
    }

    /** A fault with a server-owned diagnostic reason, such as a protection policy token. */
    public static DamageFault of(DamageFaultCode code, ShipHandle ship, String detail) {
        return new DamageFault(code, Optional.of(ship), Optional.of(detail));
    }

    /**
     * A fault about no particular ship.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static DamageFault of(DamageFaultCode code) {
        return new DamageFault(code, Optional.empty(), Optional.empty());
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
