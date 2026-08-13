package dev.voidcraft.persistence.component;

import java.io.Serial;

/**
 * Persisted component bytes failed their checksum or could not be parsed at all.
 *
 * <p>Distinct from {@link UnsupportedComponentSchemaException}: that one names a version this
 * build declines to read. This one means the bytes are not honestly readable as any version. Both
 * refuse rather than returning an empty snapshot that looks like a ship with no components.
 */
public final class CorruptComponentDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorruptComponentDataException(String message) {
        super(message);
    }

    public CorruptComponentDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
