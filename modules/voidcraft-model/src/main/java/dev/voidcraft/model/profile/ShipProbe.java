package dev.voidcraft.model.profile;

import dev.voidcraft.model.ship.ShipHandle;

/** Optional attribution at already-existing, server-thread ship batch boundaries. */
public interface ShipProbe {
    ShipProbe OFF = new ShipProbe() { };

    default boolean enabled() {
        return this != OFF;
    }

    default void enter(ShipHandle ship) { }
    default void enter(ShipHandle ship, TickWork work) {
        enter(ship);
    }
    default void leave() { }
}
