package dev.voidcraft.model.sensor;

/**
 * Where an observer's knowledge of a contact came from.
 *
 * <p>Provenance is disclosed, because an operator acting on a contact needs to know whether they
 * are looking at their own return or at something a wingman said ten seconds ago. What is
 * deliberately <em>not</em> disclosed is whether a value is genuine or spoofed: a constant for
 * "this is a decoy" would hand the client the answer the electronic-warfare system exists to
 * withhold. A spoofed contact reports the provenance the spoof imitates, and the server's own
 * record of the deception stays in the ledger's audit view.
 */
public enum Provenance {

    /** The observer's own sensors returned it this tick or recently. */
    OWN_SENSORS,

    /** A crew member on the same ship contributed it. */
    CREW_SHARED,

    /** An allied ship contributed it under the alliance sharing policy. */
    ALLY_SHARED,

    /** Inferred from something the target did that the observer could not miss — a weapon firing. */
    EMISSION_INFERRED
}
