package dev.voidcraft.application.vessel;

import java.io.Serial;

/**
 * Why an operator's despawn was refused. The message begins with the reason, one of {@link #UNKNOWN},
 * {@link #OCCUPIED}, {@link #NOT_RESOLVED} and {@link #BUILDING}, so a command can print it as it is.
 */
public final class VesselRefusal extends RuntimeException {

    /** No vessel by that key has a ledger record. */
    public static final String UNKNOWN = "VESSEL_UNKNOWN";

    /** A player is aboard. */
    public static final String OCCUPIED = "VESSEL_OCCUPIED";

    /** The label finds no ship, or more than one, so no ship may be deleted. */
    public static final String NOT_RESOLVED = "VESSEL_NOT_RESOLVED";

    /** The vessel is being built right now. */
    public static final String BUILDING = "VESSEL_BUILDING";

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param reason one of the constants of this class
     * @param detail what was found
     */
    public VesselRefusal(String reason, String detail) {
        super(reason + ": " + detail);
    }
}
