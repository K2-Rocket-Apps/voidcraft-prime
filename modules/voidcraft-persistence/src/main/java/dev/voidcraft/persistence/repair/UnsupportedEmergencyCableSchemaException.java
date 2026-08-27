package dev.voidcraft.persistence.repair;

/** Raised when a temporary-cable file belongs to a schema this build does not understand. */
public final class UnsupportedEmergencyCableSchemaException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnsupportedEmergencyCableSchemaException(String message) {
        super(message);
    }
}
