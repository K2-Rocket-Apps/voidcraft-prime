package dev.voidcraft.domain.power;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;

/**
 * The server-owned answer to "may this actor switch breakers on this ship?".
 *
 * <p>Issue #18 owns the real crew/station model; until then the composition root supplies this
 * predicate. It is consulted before any rate state is allocated, so an unauthorized actor learns
 * nothing and costs nothing. An implementation must not consult client-supplied state.
 */
@FunctionalInterface
public interface PowerSwitchAuthority {

    /**
     * Whether an authenticated actor may switch breakers on a ship.
     *
     * @param actor the authenticated actor
     * @param ship the ship whose breaker is named
     * @return true to admit the command to validation
     */
    boolean maySwitch(ActorKey actor, ShipKey ship);
}
