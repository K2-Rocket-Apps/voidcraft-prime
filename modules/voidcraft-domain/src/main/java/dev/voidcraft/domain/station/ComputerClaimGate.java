package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;

/**
 * What a computer role's yielding console claim asks of the server beyond the claims themselves (ADR-0137 D1): whether
 * the ship's computer works.
 *
 * <p>Declared here so the claim handler decides every refusal inside the station pipeline; the server implements it
 * over the computer's availability, which this module cannot compute.
 * Standing automation down is not asked here: it happens before the claim is submitted, as a crew member's key press
 * does it ({@code StationGateway.yieldRoleTo}), and the claim is refused if any automation is still there.
 */
@CalledOn(ThreadRole.GAME)
public interface ComputerClaimGate {

    /** No computer anywhere: every yielding claim is refused, as on a server that composed none. */
    ComputerClaimGate NONE = new ComputerClaimGate() {
        @Override
        public boolean computerOperational(ShipKey ship) {
            return false;
        }
    };

    /**
     * @param ship the ship
     * @return whether its computer is operational (ADR-0136 D2)
     */
    boolean computerOperational(ShipKey ship);
}
