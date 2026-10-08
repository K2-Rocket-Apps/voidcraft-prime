package dev.voidcraft.persistence.crew;

/** Crew bytes use a schema this runtime cannot safely interpret. */
public final class UnsupportedCrewSchemaException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public UnsupportedCrewSchemaException(String message) {
        super(message);
    }
}
