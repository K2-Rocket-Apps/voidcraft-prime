// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.domain.power;

import dev.voidcraft.model.ShipRuntimeId;
import dev.voidcraft.model.StateVersion;

import java.util.List;

/**
 * Illustrative domain system. It runs on the server thread inside phase P4 and
 * has no Minecraft, Fabric, or Valkyrien Skies types in scope at all, which is
 * what makes it unit-testable without a game runtime.
 */
public final class PowerNetworkSolver {

    public StateVersion solve(ShipRuntimeId ship, List<Long> dirtyRegions) {
        long produced = java.util.List.copyOf(dirtyRegions).size();
        return new StateVersion(ship.value(), produced);
    }
}
