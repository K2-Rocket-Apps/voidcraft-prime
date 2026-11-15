package dev.voidcraft.domain.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import dev.voidcraft.domain.planet.PlanetTransferPorts.OwnershipEvidence;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/** Reconciles independent facts. A source/destination result names proven ownership; it never moves an engine body. */
public final class PlanetRecovery {
    public enum Decision { SOURCE, DESTINATION, WAIT, QUARANTINE }

    private PlanetRecovery() { }

    /**
     * The coordinator obtains currentFence from the live adapter, including after restart. Its epoch cannot precede
     * the manifest's fence. Evidence must match that incarnation and the current server observation tick exactly.
     * QUARANTINE is a request for containment, not proof that containment succeeded.
     */
    public static Decision decide(Record record, OwnershipEvidence evidence, ShipHandle currentFence, TickStamp tick) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(evidence, "evidence");
        Objects.requireNonNull(currentFence, "currentFence");
        Objects.requireNonNull(tick, "tick");
        Manifest manifest = record.manifest();
        if (record.stage() == Stage.QUARANTINED
                || !currentFence.ship().equals(manifest.fenced().ship())
                || currentFence.epoch().value() < manifest.fenced().epoch().value()
                || !evidence.request().equals(manifest.request().id()) || !evidence.handle().equals(currentFence)
                || !evidence.adapterBinding().equals(manifest.request().adapterBinding())
                || evidence.observedTick() != tick.tick()) {
            return Decision.QUARANTINE;
        }
        if (!evidence.complete()) { return Decision.WAIT; }
        if (!evidence.inventoryVerified() || !evidence.rosterVerified()) { return Decision.QUARANTINE; }
        for (Checkpoint checkpoint : manifest.checkpoints()) {
            Long generation = evidence.checkpointGenerations().get(checkpoint.participant());
            if (generation == null || generation != checkpoint.generation()) { return Decision.QUARANTINE; }
        }
        if (evidence.engine() == Ownership.SOURCE && evidence.storage() == Ownership.SOURCE) { return Decision.SOURCE; }
        if (evidence.engine() == Ownership.DESTINATION && evidence.storage() == Ownership.DESTINATION) {
            return Decision.DESTINATION;
        }
        return Decision.QUARANTINE;
    }
}
