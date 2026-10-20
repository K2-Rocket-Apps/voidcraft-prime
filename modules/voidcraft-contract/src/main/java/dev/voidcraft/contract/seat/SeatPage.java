package dev.voidcraft.contract.seat;

/**
 * Which console's controls a single-seat Conn is working (ADR-0130 D3).
 *
 * <p>A Conn holds every domain, so one seat answers every console's buttons. A press names the page whose button it
 * is, and the seat's block entity answers it with that console's own button logic, under the Conn's own session,
 * station and lease. The page is not a role and grants nothing: the station pipeline still checks the Conn's role
 * against each command's domain, exactly as it would at the console the page imitates.
 */
public enum SeatPage {
    /** Flight: maneuvers, throttle lever, power pips, autopilot, navigation target, waypoint keypad. */
    HELM,
    /** Weapons, banks, launchers, point defence, designation, shields' overcharge and colour. */
    TACTICAL,
    /** Reactors and shield allocation. */
    ENGINEERING,
    /** Sensor arrays' modes. */
    SCIENCE,
    /** Tractor emitters. */
    OPERATIONS,
    /** The main viewer. */
    VIEWSCREEN
}
