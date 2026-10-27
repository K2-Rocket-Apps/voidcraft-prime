package dev.voidcraft.model.computer;

/**
 * Whether a ship's computer is working, derived on the server from her cores and the last power solve (ADR-0136 D2).
 *
 * <p>Only {@link #OPERATIONAL} lets Lumen read or act. Every other value names why not, in the words a crew can act
 * on: fit a core, feed it, repair it, or ask the server's operator.
 */
public enum ComputerAvailability {

    /** At least one core is in service and was served power in the last allocation. */
    OPERATIONAL,

    /** A core is in service, but the last allocation served none of them. */
    UNPOWERED,

    /** The ship has cores, and none of them is in service: destroyed or knocked out. */
    DESTROYED,

    /** The ship carries no computer core. */
    NO_CORE,

    /** The server's operator has switched Lumen off. */
    DISABLED,

    /**
     * A Fleet Battle holds this ship, or the player crews a ship one holds: Lumen is not part of battle mode
     * (ADR-0142). Survival and every ship no match owns are unaffected.
     */
    MATCH;

    /**
     * Whether Lumen may answer and act.
     *
     * @return true only for {@link #OPERATIONAL}
     */
    public boolean operational() {
        return this == OPERATIONAL;
    }
}
