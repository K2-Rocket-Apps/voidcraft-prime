package dev.voidcraft.persistence.power;

import java.io.Serial;

/**
 * Persisted power bytes failed their checksum or could not be parsed at all.
 *
 * <p>Distinct from {@link UnsupportedPowerSchemaException}: that one names a version this build
 * declines to read. This one means the bytes are not honestly readable as any version.
 */
public final class CorruptPowerDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public CorruptPowerDataException(String message) {
        super(message);
    }

    /**
     * @param message what was wrong
     * @param cause the parse failure
     */
    public CorruptPowerDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
