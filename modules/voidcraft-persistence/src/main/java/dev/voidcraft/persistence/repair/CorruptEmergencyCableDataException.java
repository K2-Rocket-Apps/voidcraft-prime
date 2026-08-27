package dev.voidcraft.persistence.repair;

/** Raised when a persisted temporary-cable file is not a valid complete snapshot. */
public final class CorruptEmergencyCableDataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CorruptEmergencyCableDataException(String message) {
        super(message);
    }

    public CorruptEmergencyCableDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
