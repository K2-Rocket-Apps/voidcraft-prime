package dev.voidcraft.persistence.damage;

import java.io.Serial;

/** Persisted damage bytes failed their checksum or structural validation. */
public final class CorruptDamageDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorruptDamageDataException(String message) {
        super(message);
    }

    public CorruptDamageDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
