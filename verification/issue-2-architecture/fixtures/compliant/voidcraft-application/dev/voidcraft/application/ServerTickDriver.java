// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.application;

import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.domain.power.PowerNetworkSolver;
import dev.voidcraft.model.ShipRuntimeId;
import dev.voidcraft.model.StateVersion;

import java.util.List;

/**
 * Illustrative phase driver. It is invoked by the Fabric adapter's server tick
 * hook through a plain interface, so the ordering guarantees in ADR-0002 can be
 * exercised without starting Minecraft.
 */
public final class ServerTickDriver {

    private final PowerNetworkSolver power = new PowerNetworkSolver();

    public ReplicationStreamId runPowerPhase(ShipRuntimeId ship, List<Long> dirtyRegions) {
        StateVersion version = power.solve(ship, dirtyRegions);
        return new ReplicationStreamId("power", version);
    }
}
