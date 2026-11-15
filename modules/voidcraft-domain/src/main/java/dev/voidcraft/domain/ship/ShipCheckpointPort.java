package dev.voidcraft.domain.ship;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.Objects;
import java.util.Optional;

/** Scoped stable identity checkpoint, captured on the game thread and ordered on the adapter's existing writer. */
@CalledOn(ThreadRole.GAME)
public interface ShipCheckpointPort {
    record Capture(Id request, ShipHandle handle, Progress progress, Optional<Checkpoint> checkpoint, Fault fault) {
        public Capture {
            Objects.requireNonNull(request, "request"); Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(progress, "progress"); Objects.requireNonNull(checkpoint, "checkpoint");
            Objects.requireNonNull(fault, "fault");
            if ((progress == Progress.READY) != checkpoint.isPresent()) {
                throw new IllegalArgumentException("only ready capture carries retained identity state");
            }
        }
    }

    /** Recovery supplies the journal's retained checkpoint; polling never recaptures or waits on the game thread. */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    Capture capture(Id request, ShipHandle fenced, Optional<Checkpoint> retained);

    /**
     * Read-only validation of journal-owned bytes, before any participant restoration. Does not consult live
     * identity or storage, acquire a fence, or prove current ownership. The binding comes from the manifest.
     */
    @CalledOn(ThreadRole.WORKER)
    Fault validateRetained(Checkpoint checkpoint, ShipHandle scope, String adapterBinding);

    /** Read-only release preflight: no outstanding writer and independently resolved lifecycle ownership. */
    default boolean releaseReady(Id request, ShipHandle fenced) { return false; }

    /** Drops only this operation's completed writer fence, after the lifecycle owner has independently resolved. */
    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id request, ShipHandle fenced);
}
