package dev.voidcraft.persistence.combat;

import java.io.Serial;

/** A combat status file from a future or unsupported schema. */
public final class UnsupportedCombatStatusSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnsupportedCombatStatusSchemaException(String message) {
        super(message);
    }
}
