package dev.voidcraft.persistence.drone;

/** A drone fleet save that fails its checksum, its bounds or its records' own validation. */
public final class CorruptDroneFleetDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CorruptDroneFleetDataException(String message) {
        super(message);
    }

    public CorruptDroneFleetDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
