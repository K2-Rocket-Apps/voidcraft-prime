package dev.voidcraft.domain.ownership;

/**
 * A player's rank on one owned ship. Owner is not granted by an invitation; transfer is the only way to gain it.
 */
public enum CrewRole {
    OWNER,
    CAPTAIN,
    OFFICER,
    CREW,
    GUEST
}
