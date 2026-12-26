package dev.voidcraft.domain.ship;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Completion;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Fence;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Invocation;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Invoked;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Usage;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One bounded transfer's engine boundary. Observations are live, explicitly separate from ShipStatePort's P1 view.
 * Engine ownership never proves disk, inventory or passenger ownership; the coordinator must combine those facts.
 */
@CalledOn(ThreadRole.GAME)
public interface ShipTransferPort {
    record Inspection(Id request, ShipHandle handle, Progress progress, Optional<Motion> motion,
            Optional<BlockRegion> extent, String adapterBinding, int hullBlocks, int occupiedColumns,
            String hullFingerprint, Usage usage, Fault fault) {
        public Inspection {
            Objects.requireNonNull(request, "request"); Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(progress, "progress"); Objects.requireNonNull(motion, "motion");
            Objects.requireNonNull(extent, "extent"); Objects.requireNonNull(adapterBinding, "adapterBinding");
            Objects.requireNonNull(hullFingerprint, "hullFingerprint"); Objects.requireNonNull(usage, "usage");
            Objects.requireNonNull(fault, "fault");
        }
    }

    /** Her hull as one operation knows it: what was surveyed, followed through every block change reported since. */
    @FunctionalInterface
    interface Hull {
        /** @return the cell's block state as text, empty for air, null for a cell outside the surveyed box */
        String at(BlockCell cell);
    }

    /**
     * What each of her cells should hold now. The world stays live while she crosses: a door, a lamp or a crew member
     * can change a block at any tick, and every such change is reported to the adapter. A census that finds exactly
     * this hull has found all of her. What the native move itself writes is never taken for such a change, so a block
     * the move loses is still missed.
     *
     * @param request the operation
     * @return empty until this run has surveyed her whole, and always for a recovery after a restart: that run knows
     *     only the durable manifest
     */
    @CalledIn(TickPhase.P8_COMMIT)
    Optional<Hull> hull(Id request);

    /** Counts resident hull cells incrementally. Never loads chunks; an unreadable cell remains pending. */
    @CalledIn(TickPhase.P8_COMMIT)
    Inspection inspect(Id request, ShipHandle handle, WorkBudget budget, TickStamp tick);

    /**
     * The engine adapter's current incarnation of a ship in any lifecycle state, DISCOVERED included: recovery must
     * fence a hull before it can activate, while {@code ShipDirectory} resolves only active ships.
     */
    Optional<ShipHandle> handleOf(dev.voidcraft.model.ship.ShipKey ship);

    /** Recovery may fence DISCOVERED before any activation, adopting the saved epoch floor. */
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    Fence fence(Id request, ShipHandle handle, ShipEpoch minimumEpoch, boolean recovery, TickStamp tick);

    /** After durable intent only. Any native return or exception requires fresh ownership observation. */
    @CalledIn(TickPhase.P8_COMMIT)
    Invoked moveOnce(Invocation invocation, TickStamp tick);

    /** Requires current ownership and rebuilt indexes; acknowledgement stays scoped to the completed fence. */
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    Completion resume(Id request, ShipHandle handle, DimensionKey dimension, TickStamp tick);

    /** Drops only this operation's cached survey after resolution; cannot release an owned lifecycle fence. */
    @CalledIn(TickPhase.P8_COMMIT)
    void release(Id request);
}
