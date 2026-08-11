// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violations: implementation packages stay forbidden inside the adapter,
// and an unapproved VS surface is not silently accepted there either.
package dev.voidcraft.adapter.vs;

import org.valkyrienskies.core.impl.game.ships.ShipObjectServer;
import org.valkyrienskies.physics_api.PhysicsWorldReference;

/** Illustrative adapter class that reaches past the approved surface. */
public final class VsInternalPeek {

    public Class<?> internalType() {
        return ShipObjectServer.class;
    }
}
