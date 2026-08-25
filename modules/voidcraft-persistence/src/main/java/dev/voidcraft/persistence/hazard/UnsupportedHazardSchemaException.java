package dev.voidcraft.persistence.hazard;

import java.io.Serial;

/** A hazard file from a future or unsupported schema. */
public final class UnsupportedHazardSchemaException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnsupportedHazardSchemaException(String message) { super(message); }
}
