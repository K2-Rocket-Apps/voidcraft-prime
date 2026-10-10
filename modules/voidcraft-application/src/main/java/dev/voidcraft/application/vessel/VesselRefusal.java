package dev.voidcraft.application.vessel;

import java.io.Serial;

/**
 * Why an operator's despawn was refused. The message begins with the reason, one of {@link #UNKNOWN},
 * {@link #OCCUPIED}, {@link #NOT_RESOLVED} and {@link #BUILDING}, so a command can print it as it is.
 */
public final class VesselRefusal extends RuntimeException {

    /** No vessel by that key has a live ledger record at that revision: none, or one that was removed already. */
    public static final String UNKNOWN = "VESSEL_UNKNOWN";

    /** A player is aboard. */
    public static final String OCCUPIED = "VESSEL_OCCUPIED";

    /**
     * The label finds more than one ship, or one Voidcraft has not discovered yet, so no ship may be deleted. (A label
     * that finds none is not a refusal: there is nothing to delete, and the record is closed.)
     */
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
