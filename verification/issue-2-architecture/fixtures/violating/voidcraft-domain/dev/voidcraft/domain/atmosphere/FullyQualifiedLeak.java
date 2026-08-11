// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
// Seeded violation: a fully qualified Minecraft type used without an import.
package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.ShipRuntimeId;

/** Illustrative compartment solver that smuggles a Minecraft type in-line. */
public final class FullyQualifiedLeak {

    public int pressure(ShipRuntimeId ship, net.minecraft.world.level.Level level) {
        return level.hashCode();
    }
}
