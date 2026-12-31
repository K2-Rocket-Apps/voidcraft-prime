package dev.voidcraft.model.hull;

/** Each subsystem may release only the hold it acquired. */
public enum HoldOwner {
    BUILD,
    DRYDOCK,
    MATCH,
    TRAVEL,
    CREW,
    DEVELOPER
}
