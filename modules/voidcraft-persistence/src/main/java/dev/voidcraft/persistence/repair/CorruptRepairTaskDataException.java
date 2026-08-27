package dev.voidcraft.persistence.repair;

/** Repair task bytes are incomplete, malformed, or fail their checksum. */
public final class CorruptRepairTaskDataException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public CorruptRepairTaskDataException(String message) {
        super(message);
    }

    public CorruptRepairTaskDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
