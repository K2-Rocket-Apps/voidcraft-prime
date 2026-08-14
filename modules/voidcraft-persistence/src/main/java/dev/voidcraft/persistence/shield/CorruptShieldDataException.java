package dev.voidcraft.persistence.shield;

import java.io.Serial;

/**
 * Persisted shield bytes failed their checksum or could not be parsed at all.
 *
 * <p>Distinct from {@link UnsupportedShieldSchemaException}: that one names a version this
 * build declines to read. This one means the bytes are not honestly readable as any version.
 */
public final class CorruptShieldDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public CorruptShieldDataException(String message) {
        super(message);
    }

    /**
     * @param message what was wrong
     * @param cause the parse failure
     */
    public CorruptShieldDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
