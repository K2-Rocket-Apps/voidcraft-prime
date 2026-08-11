// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violations: three Valkyrien Skies imports inside a domain system.
package dev.voidcraft.domain.power;

import dev.voidcraft.model.ShipRuntimeId;

import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.api.ships.*;
import static org.valkyrienskies.mod.api.ValkyrienSkies.api;

import java.util.List;

/** Illustrative domain solver that reaches for Valkyrien Skies directly. */
public final class LeakyPowerSolver {

    public List<ServerShip> solve(ShipRuntimeId ship) {
        return List.of();
    }
}
