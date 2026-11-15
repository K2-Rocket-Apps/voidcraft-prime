package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The Captain's authorizations of involuntary transport (ADR-0156 D5, plan section 11.4): granted from a seat holding
 * the COMMAND domain, held by the server, and good for {@value #VALID_TICKS} ticks. An involuntary transport needs one
 * on its installation's ship when it starts. Server thread only.
 */
public final class CaptainAuthorizations {

    /** How long an authorization lasts: 60 s (D-13). */
    public static final long VALID_TICKS = 1_200L;

    private final Map<ShipKey, Long> until = new HashMap<>();

    /**
     * Grants, or withdraws, the ship's authorization.
     *
     * @param ship the ship
     * @param grant true to authorize for the next 60 s, false to withdraw
     * @param tick the server tick
     */
    public void authorize(ShipKey ship, boolean grant, long tick) {
        Objects.requireNonNull(ship, "ship");
        if (grant) {
            until.put(ship, tick + VALID_TICKS);
        } else {
            until.remove(ship);
        }
    }

    /**
     * @param ship the ship
     * @param tick the server tick
     * @return ticks left on her authorization, 0 when none
     */
    public long remaining(ShipKey ship, long tick) {
        Long end = until.get(Objects.requireNonNull(ship, "ship"));
        return end == null ? 0L : Math.max(0L, end - tick);
    }

    /**
     * @param ship the ship
     * @param tick the server tick
     * @return whether she holds a current authorization
     */
    public boolean authorized(ShipKey ship, long tick) {
        return remaining(ship, tick) > 0;
    }

    /** @param ship a ship retired: her authorization goes with her */
    public void forget(ShipKey ship) {
        until.remove(ship);
    }
}
