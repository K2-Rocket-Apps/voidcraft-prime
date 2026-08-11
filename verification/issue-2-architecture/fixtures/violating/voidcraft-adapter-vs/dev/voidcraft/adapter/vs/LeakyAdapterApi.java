// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a raw Valkyrien Skies type escaping through a public
// signature, which lets a caller operate on VS outside the adapter without any
// other module naming a VS package.
package dev.voidcraft.adapter.vs;

import org.valkyrienskies.core.api.ships.ServerShip;

/** Illustrative adapter that hands its caller a raw VS object. */
public final class LeakyAdapterApi {

    public ServerShip rawShip(long id) {
        return null;
    }
}
