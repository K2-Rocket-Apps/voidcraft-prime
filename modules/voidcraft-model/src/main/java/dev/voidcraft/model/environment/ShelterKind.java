package dev.voidcraft.model.environment;

/** What physically screens a sheltered volume. */
public enum ShelterKind {
    /** A deflector or magnetosphere field around a place. */
    FIELD,
    /** A station's own screening. */
    STATION,
    /** A body's shadow. */
    SHADOW
}
