package dev.voidcraft.persistence.combat;

import java.io.Serial;

/** A combat status file that cannot safely be decoded. */
public final class CorruptCombatStatusDataException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public CorruptCombatStatusDataException(String message) {
        super(message);
    }

    public CorruptCombatStatusDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
