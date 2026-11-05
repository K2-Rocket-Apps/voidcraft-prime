package dev.voidcraft.model.transporter;

/**
 * What a transport inhibitor refuses (plan section 5.8). Append only: the ordinal is the inhibitor's persisted
 * extension byte.
 */
public enum InhibitorMode {

    /** Switched off: it draws nothing and refuses nothing. */
    OFF,
    /** The default: arrivals and departures by an installation of a ship not friendly to its own are refused. */
    HOSTILE_ONLY,
    /** Every transport into or out of the rooms it covers is refused, the ship's own included. */
    LOCKDOWN
}
