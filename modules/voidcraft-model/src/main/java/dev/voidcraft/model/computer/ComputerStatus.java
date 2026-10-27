package dev.voidcraft.model.computer;

import java.util.Objects;

/**
 * One ship's computer, as the server derives it when asked (ADR-0136 D2).
 *
 * @param availability whether it works, and why not
 * @param cores how many cores the ship carries, up to {@link ComputerCoreRatings#MAX_CORES_CONSIDERED}
 * @param inService how many of them are intact and neither destroyed nor knocked out
 * @param served how many in-service cores the last allocation served
 * @param bestHealthPermille the health of the healthiest serving core, or of the healthiest in-service core when none
 *     is served, in thousandths of its maximum; 0 when none is in service
 */
public record ComputerStatus(ComputerAvailability availability, int cores, int inService, int served,
        int bestHealthPermille) {

    /** The server has switched Lumen off. */
    public static final ComputerStatus DISABLED = new ComputerStatus(ComputerAvailability.DISABLED, 0, 0, 0, 0);

    /** A Fleet Battle holds the ship or the player (ADR-0142): Lumen is off. */
    public static final ComputerStatus MATCH = new ComputerStatus(ComputerAvailability.MATCH, 0, 0, 0, 0);

    /** No core aboard. */
    public static final ComputerStatus NO_CORE = new ComputerStatus(ComputerAvailability.NO_CORE, 0, 0, 0, 0);

    public ComputerStatus {
        Objects.requireNonNull(availability, "availability");
        if (cores < 0 || inService < 0 || served < 0 || inService > cores || served > inService) {
            throw new IllegalArgumentException("core counts must satisfy 0 <= served <= inService <= cores");
        }
        if (bestHealthPermille < 0 || bestHealthPermille > 1000) {
            throw new IllegalArgumentException("health permille must be within 0..1000");
        }
        if (availability == ComputerAvailability.OPERATIONAL && served == 0) {
            throw new IllegalArgumentException("an operational computer has a served core");
        }
    }

    /**
     * Whether the serving core has taken damage.
     *
     * @return true when operational on a core below full health
     */
    public boolean damaged() {
        return availability.operational() && bestHealthPermille < 1000;
    }
}
