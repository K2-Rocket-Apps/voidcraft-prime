package dev.voidcraft.domain.ownership;

/**
 * What the owner allows a Captain to grant, and what Crew may do beyond the fixed defaults.
 *
 * @param crewHelm whether Crew may open the Helm
 * @param crewHull whether Crew may break and place blocks
 * @param captainGrantsOfficer whether a Captain may invite or promote an Officer
 */
public record CrewPolicy(boolean crewHelm, boolean crewHull, boolean captainGrantsOfficer) {

    /** Crew may fly, may not edit the hull, and a Captain may grant Officer. */
    public static CrewPolicy defaults() {
        return new CrewPolicy(true, false, true);
    }
}
