package dev.voidcraft.persistence.crew;

/** Crew bytes are incomplete, malformed, or fail their checksum. */
public final class CorruptCrewDataException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public CorruptCrewDataException(String message) {
        super(message);
    }

    public CorruptCrewDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
