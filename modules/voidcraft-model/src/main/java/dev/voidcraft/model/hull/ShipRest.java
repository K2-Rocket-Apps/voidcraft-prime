package dev.voidcraft.model.hull;

/** Server-thread requests for one region. A tow or dock stays linked until released. */
public interface ShipRest {

    /** Wake on the next advancing tick, even if time is currently stopped. */
    void requestWake(ShipId ship, String reason);

    /** Prevent sleep for the next advancing tick. Renew while the reason applies. */
    void blockRest(ShipId ship, String reason);

    /** Simulation steps earned in the last publication, from zero to three. */
    int stepsPassed(ShipId ship);

    /** Solve these ships together. The actual forces come from the tow or docking system. */
    void link(ShipId first, ShipId second);

    /** Release the link in either order. */
    void unlink(ShipId first, ShipId second);
}
