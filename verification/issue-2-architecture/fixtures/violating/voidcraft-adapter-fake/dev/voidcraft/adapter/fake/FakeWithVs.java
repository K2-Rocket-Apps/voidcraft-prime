// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: the deterministic test double pulling in Valkyrien Skies.
package dev.voidcraft.adapter.fake;

import org.valkyrienskies.core.api.ships.ServerShip;

/** Illustrative fake adapter that would drag VS into every unit test. */
public final class FakeWithVs {

    public ServerShip ship() {
        return null;
    }
}
