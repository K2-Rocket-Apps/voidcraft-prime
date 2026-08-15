package dev.voidcraft.persistence.power;

import java.io.Serial;

/**
 * A power graph whose schema version this build will not read.
 */
public final class UnsupportedPowerSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what was wrong
     */
    public UnsupportedPowerSchemaException(String message) {
        super(message);
    }
}
