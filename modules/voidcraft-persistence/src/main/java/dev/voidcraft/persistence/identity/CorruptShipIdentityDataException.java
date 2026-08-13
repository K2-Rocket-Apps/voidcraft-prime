package dev.voidcraft.persistence.identity;

import java.io.Serial;

/**
 * Persisted ship identity bytes failed their checksum or could not be parsed at all.
 *
 * <p>Distinct from {@link UnsupportedSchemaVersionException}: that one names a version this build
 * declines to read, and this one means the bytes are not honestly readable as any version. Both
 * refuse rather than silently returning an empty or partial snapshot, which is what "handle missing
 * or corrupt mappings" requires: a corrupt file must be reported, not mistaken for a fresh server.
 */
public final class CorruptShipIdentityDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorruptShipIdentityDataException(String message) {
        super(message);
    }

    public CorruptShipIdentityDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
