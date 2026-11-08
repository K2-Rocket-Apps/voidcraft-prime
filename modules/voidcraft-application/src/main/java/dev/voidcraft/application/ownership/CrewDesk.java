package dev.voidcraft.application.ownership;

/**
 * What the Captain's crew page shows. The server chose the ship; the client does not name one.
 *
 * @param roster the same text {@code /shipcrew roster} returns
 * @param crewHelm whether Crew may open the Helm
 * @param crewHull whether Crew may break and place blocks
 * @param captainGrantsOfficer whether a Captain may invite or promote an Officer
 */
public record CrewDesk(String roster, boolean crewHelm, boolean crewHull, boolean captainGrantsOfficer) {
}
