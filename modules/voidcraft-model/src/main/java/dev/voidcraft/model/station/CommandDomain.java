package dev.voidcraft.model.station;

/**
 * The subsystem a station command asks something of.
 *
 * <p>Permissions are expressed per domain rather than per command kind so a later issue can add a
 * kind to an existing domain without reopening every role's permission table. The domains that do
 * not yet have a command kind are the extension contracts Issue #18's scope names: they exist so
 * the shields, weapons, sensors, navigation, and AI slices have a declared place to land, and a
 * domain with no kind registered grants nothing to anyone.
 */
public enum CommandDomain {

    /** Helm intent, assists, and emergency stop. Issue #13's surface. */
    FLIGHT,

    /** Breakers, priorities, reactor and allocation requests. Issues #14 to #17's surface. */
    POWER,

    /** Captain-level orders and station administration. */
    COMMAND,

    /** Shield allocation and modulation. Extension contract; no kind yet. */
    SHIELDS,

    /** Weapon fire, target locks, ammunition. Extension contract; no kind yet. */
    WEAPONS,

    /** Scans, contacts, and sensor knowledge. Extension contract; no kind yet. */
    SENSORS,

    /**
     * Orbit, surface transfer, warp, and autopilot. Issue #283 registers its first kinds: the
     * Helm's autopilot orders and its navigation target (ADR-0077).
     */
    NAVIGATION,

    /** Repair, bulkheads, and damage response. Extension contract; no kind yet. */
    DAMAGE_CONTROL,

    /**
     * The bridge's shared main viewer: which hull camera it shows, whether it tracks, how far it is
     * zoomed (ADR-0078 D3). Every bridge role holds it, because the screen is on the wall for the whole
     * bridge; a request still needs the requesting seat's own lease.
     */
    VIEWSCREEN,

    /**
     * Tractor emitters: mode, strength and tow length (ADR-0072, ADR-0081). Its own domain since ADR-0119 so
     * the Operations console can work the beams without holding WEAPONS; Tactical keeps it as well.
     */
    TRACTOR,

    /**
     * The ship's automation rules and switches (ADR-0147): only the Automation Console's role holds it. Appended last,
     * because a domain's ordinal is written to the wire and to saved knowledge.
     */
    AUTOMATION,

    /**
     * The ship's hull fields (ADR-0148): polarization, breach containment, camouflage and the cloak. Only the Defense
     * console's role and the single seat of a one-seat ship hold it. Appended last, because a domain's ordinal is
     * written to the wire and to saved knowledge.
     */
    DEFENSE,

    /**
     * The ship's transporters (ADR-0152): targets, locks, energize and abort. Only the Transporter Operations console's
     * role and the single seat of a one-seat ship hold it. Appended last, because a domain's ordinal is written to the
     * wire and to saved knowledge.
     */
    TRANSPORTER
}
