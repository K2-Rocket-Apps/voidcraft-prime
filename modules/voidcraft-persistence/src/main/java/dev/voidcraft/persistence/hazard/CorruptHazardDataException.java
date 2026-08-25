package dev.voidcraft.persistence.hazard;

import java.io.Serial;

/** A hazard file that cannot safely be decoded. */
public final class CorruptHazardDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorruptHazardDataException(String message) { super(message); }
    public CorruptHazardDataException(String message, Throwable cause) { super(message, cause); }
}
