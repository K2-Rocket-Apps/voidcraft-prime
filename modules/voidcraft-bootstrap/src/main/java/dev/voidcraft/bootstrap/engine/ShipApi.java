package dev.voidcraft.bootstrap.engine;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.time.TickStamp;

/**
 * The Ship API of one running server: the ports every gameplay system asks about ships through, whatever engine moves
 * them. Each port says for itself which thread and phase may call it.
 *
 * <p>The other interfaces in this package add one job each. A hook takes the smallest one that covers what it does.
 */
public interface ShipApi {

    /** @return which ships exist and what state each is in */
    ShipDirectory directory();

    /** @return where ships are and how they move */
    ShipStatePort state();

    /** @return the blocks ships are made of */
    ShipBlockPort blocks();

    /** @return the way in for thrust, and out for what the physics did with it */
    ShipPhysicsPort physics();

    /** @return who hears that a ship appeared, left or came back */
    ShipLifecyclePort lifecycle();

    /** @return which ship is at a place */
    ShipLocatorPort locator();

    /** @return whether a player is close enough to a ship's block to use it */
    ShipProximityPort proximity();

    /** @return the Voidcraft tick the ships were last brought up to */
    TickStamp tick();
}
