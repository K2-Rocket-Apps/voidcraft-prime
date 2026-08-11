// Fixture source for the ADR-0002 boundary rule prototype. Not gameplay code.
package dev.voidcraft.application;

import dev.voidcraft.contract.ReplicationStreamId;
import dev.voidcraft.model.ShipRuntimeId;

import java.util.List;

/**
 * Illustrative narrow ingress. This is the entire surface the Fabric transport
 * is allowed to see: submit a request, run the tick, read a stream id. Nothing
 * here lets a caller name an outcome.
 */
public interface CommandIngress {

    void submit(long sessionId, long sequence, String kind);

    void runServerTick();

    ReplicationStreamId lastStreamFor(ShipRuntimeId ship);

    List<ShipRuntimeId> activeShips();
}
