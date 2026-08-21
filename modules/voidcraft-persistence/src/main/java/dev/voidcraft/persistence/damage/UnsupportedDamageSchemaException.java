package dev.voidcraft.persistence.damage;

import java.io.Serial;

/** A damage snapshot written by a schema this build does not understand. */
public final class UnsupportedDamageSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnsupportedDamageSchemaException(String message) {
        super(message);
    }
}
