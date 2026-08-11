// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.replication;

import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.domain.power.PowerNetworkSolver;
import dev.voidcraft.model.ShipRuntimeId;

import java.util.List;

/**
 * Illustrative per-observer projection. It reads committed authoritative state
 * and emits a contract payload; it never serialises a truth object directly.
 */
public final class ObserverProjector {

    public List<ReplicationStreamId> project(ShipRuntimeId ship, PowerNetworkSolver solver, long observerId) {
        return List.of(new ReplicationStreamId("power:" + observerId, solver.solve(ship, List.of())));
    }
}
