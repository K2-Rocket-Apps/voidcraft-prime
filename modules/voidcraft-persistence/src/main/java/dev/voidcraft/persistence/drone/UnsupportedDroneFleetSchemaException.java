package dev.voidcraft.persistence.drone;

/** A drone fleet save written by a schema this build cannot read. */
public final class UnsupportedDroneFleetSchemaException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnsupportedDroneFleetSchemaException(String message) {
        super(message);
    }
}
