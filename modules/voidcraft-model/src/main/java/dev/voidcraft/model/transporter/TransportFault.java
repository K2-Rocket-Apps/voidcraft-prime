package dev.voidcraft.model.transporter;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * A named refusal or cancellation, with the shield region it concerns when there is one.
 *
 * @param code the fault
 * @param region the shield region on the path, for the shield faults
 * @param detail a short developer-facing detail, never shown to a player as the reason, at most 200 characters
 */
public record TransportFault(TransportFaultCode code, Optional<ShieldRegion> region, String detail) {

    /** The longest detail kept. */
    public static final int MAX_DETAIL = 200;

    public TransportFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(detail, "detail");
        if (detail.length() > MAX_DETAIL) {
            detail = detail.substring(0, MAX_DETAIL);
        }
    }

    /**
     * @param code the fault
     * @return the fault with no region and no detail
     */
    public static TransportFault of(TransportFaultCode code) {
        return new TransportFault(code, Optional.empty(), "");
    }

    /**
     * @param code a shield fault
     * @param region the region on the path
     * @return the fault naming that region
     */
    public static TransportFault atRegion(TransportFaultCode code, ShieldRegion region) {
        return new TransportFault(code, Optional.of(Objects.requireNonNull(region, "region")), "");
    }
}
