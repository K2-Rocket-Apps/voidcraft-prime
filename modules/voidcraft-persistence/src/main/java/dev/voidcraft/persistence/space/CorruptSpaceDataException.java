package dev.voidcraft.persistence.space;

import java.io.Serial;

/** The bytes are not a space file this build can read: bad checksum, truncated, or malformed. */
public class CorruptSpaceDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong with the bytes
     */
    public CorruptSpaceDataException(String message) {
        super(message);
    }

    /**
     * @param message what was wrong with the bytes
     * @param cause the failure that revealed it
     */
    public CorruptSpaceDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
