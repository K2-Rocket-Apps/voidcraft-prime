package dev.voidcraft.persistence.atmosphere;

import java.io.Serial;

/**
 * An atmosphere snapshot whose schema version this build will not read.
 */
public final class UnsupportedAtmosphereSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public UnsupportedAtmosphereSchemaException(String message) {
        super(message);
    }
}
