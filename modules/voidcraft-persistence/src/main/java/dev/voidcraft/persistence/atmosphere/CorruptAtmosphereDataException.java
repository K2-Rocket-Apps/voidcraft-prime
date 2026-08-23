package dev.voidcraft.persistence.atmosphere;

import java.io.Serial;

/**
 * Persisted atmosphere bytes failed their checksum or could not be parsed at all.
 *
 * <p>Distinct from {@link UnsupportedAtmosphereSchemaException}: that one names a version this
 * build declines to read. This one means the bytes are not honestly readable as any version.
 */
public final class CorruptAtmosphereDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public CorruptAtmosphereDataException(String message) {
        super(message);
    }

    /**
     * @param message what was wrong
     * @param cause the parse failure
     */
    public CorruptAtmosphereDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
