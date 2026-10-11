package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.ship.ShipKey;

/** The atmosphere system's arrival hold, which keeps a hull's rooms unaired until it is whole (Issue #279). */
public interface ArrivalHold {

    /** @param ship the ship being built; its rooms are given no air yet */
    void hold(ShipKey ship);

    /** @param ship the ship, now whole; its rooms are given their air */
    void arrived(ShipKey ship);
}
