package dev.voidcraft.domain.vessel;

import java.io.Serial;

/** The engine declined to build a ship; the message says why, and the world is as it was where the port could. */
public final class ShipConstructionException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    /** @param reason what the engine said */
    public ShipConstructionException(String reason) {
        super(reason);
    }

    /**
     * @param reason what the engine said
     * @param cause what failed underneath
     */
    public ShipConstructionException(String reason, Throwable cause) {
        super(reason, cause);
    }
}
