package dev.voidcraft.persistence.shield;

import java.io.Serial;

/**
 * A shield snapshot whose schema version this build will not read.
 */
public final class UnsupportedShieldSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public UnsupportedShieldSchemaException(String message) {
        super(message);
    }
}
