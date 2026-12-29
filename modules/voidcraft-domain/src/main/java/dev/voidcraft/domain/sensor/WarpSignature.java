package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;

/**
 * ADR-0186: how loud a ship's forming warp field is, for the emission profile. A field forms while she charges, waits
 * ready and spins up; it is gone once she has left. Read on the server thread from the warp drive's last step.
 */
@FunctionalInterface
public interface WarpSignature {

    /** No warp drive: no field is ever heard. */
    WarpSignature NONE = ship -> 0;

    /**
     * @param ship a candidate
     * @return how full her forming field is, {@code [0, 1000]}; 0 when none forms
     */
    int fieldPermille(ShipKey ship);
}
