package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Engine-neutral ownership facts and bounded work contracts. Engine integrations supply evidence, not saved stages. */
public interface PlanetTransferPorts {
    enum Ownership { SOURCE, DESTINATION, BOTH, PARTIAL, ABSENT, UNKNOWN }
    enum Progress { PENDING, READY, REFUSED }

    record WorkBudget(int cells, int newChunks, int totalTickets) {
        /**
         * Census cells read in one tick, by the survey and by each destination census: one loaded block state each.
         * 1,024 (ADR-0170 Amendment 1, raised from #39's 128) walks an Endeavour's ~13,000-cell shipyard box in
         * 13 ticks instead of about a hundred, and is still a bounded slice of one tick.
         */
        public static final int MAX_CELLS = 1_024;
        public static final int MAX_TICKETS = 64;

        public WorkBudget {
            if (cells < 0 || cells > MAX_CELLS || newChunks < 0 || newChunks > 1 || totalTickets < 0
                    || totalTickets > MAX_TICKETS) {
                throw new IllegalArgumentException("planet work budget exceeds its limits");
            }
        }
        public static WorkBudget standard() { return new WorkBudget(MAX_CELLS, 1, MAX_TICKETS); }
        public static WorkBudget cachedOnly() { return new WorkBudget(0, 0, 64); }
    }

    record Usage(int cells, int newChunks, int totalTickets) {
        public Usage {
            if (cells < 0 || newChunks < 0 || totalTickets < 0) {
                throw new IllegalArgumentException("negative planet work usage");
            }
        }
        public static Usage none() { return new Usage(0, 0, 0); }
        public boolean within(WorkBudget budget) {
            return cells <= budget.cells() && newChunks <= budget.newChunks() && totalTickets <= budget.totalTickets();
        }
    }

    record Preparation(Progress progress, Optional<Manifest> manifest, Usage usage, Fault fault) {
        public Preparation {
            Objects.requireNonNull(progress, "progress");
            Objects.requireNonNull(manifest, "manifest");
            Objects.requireNonNull(usage, "usage");
            Objects.requireNonNull(fault, "fault");
        }
    }

    record Fence(Id request, Progress progress, ShipHandle handle, Fault fault) {
        public Fence {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(progress, "progress");
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(fault, "fault");
        }
    }

    record Completion(Id request, ShipHandle handle, Progress progress, Usage usage, Fault fault) {
        public Completion {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(progress, "progress");
            Objects.requireNonNull(usage, "usage");
            Objects.requireNonNull(fault, "fault");
        }
    }

    /**
     * Sampled immediately before the one engine operation, after intent acknowledgement. The current ephemeris
     * supplies the destination; the manifest's original sampled poses remain immutable request provenance.
     */
    record Invocation(Manifest manifest, ShipHandle handle, Motion source, Motion destination, long bodyTick) {
        public Invocation {
            Objects.requireNonNull(manifest, "manifest");
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
        }
    }

    /** Returning, throwing or timing out from the native call always leads to observation, never a blind retry. */
    record Invoked(Fault fault) {
        public Invoked { Objects.requireNonNull(fault, "fault"); }
    }

    /** All three fences must be effective; a refusal to isolate is escalated to the platform's fatal-world guard. */
    record Containment(boolean interactionsBlocked, boolean loginBlocked, boolean simulationBlocked,
            boolean evidencePreserved) {
        public boolean proved() {
            return interactionsBlocked && loginBlocked && simulationBlocked && evidencePreserved;
        }
    }

    /** The cached-only budget requests a manifest without world work; later calls perform bounded preparation. */
    Preparation prepare(Request request, WorkBudget budget, TickStamp tick);
    Fence fence(Manifest manifest, boolean recovery, TickStamp tick);
    Preparation checkpoint(Manifest manifest, WorkBudget budget, TickStamp tick);
    Completion ready(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick);

    /**
     * The same operation's manifest with her hull and her participants as they stand at this tick. Read once, when
     * she is ready, for the record that is made durable before the native move: the world stayed live while she
     * waited, and a recovery after a crash has only that record to know her by.
     *
     * @return the manifest unchanged when nothing better is known
     */
    default Manifest standing(Manifest manifest, ShipHandle handle, TickStamp tick) { return manifest; }

    Invocation invocation(Manifest manifest, ShipHandle handle, TickStamp tick);
    Invoked moveOnce(Invocation invocation);
    OwnershipEvidence observe(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick);
    Completion placeCrew(Manifest manifest, ShipHandle handle, Ownership owner, WorkBudget budget, TickStamp tick);
    Completion reactivate(Manifest manifest, ShipHandle handle, Ownership owner, TickStamp tick);
    Containment contain(Manifest manifest, ShipHandle handle, TickStamp tick);
    void releaseResources(Id request);

    /**
     * Independently observed live ownership, stored ownership and participant generations. complete=false means the
     * bounded inspection is still in progress, never that uninspected storage is empty. Payloads carry no live objects.
     */
    record OwnershipEvidence(Id request, ShipHandle handle, String adapterBinding, Ownership engine, Ownership storage,
            long observedTick, Map<String, Long> checkpointGenerations, boolean inventoryVerified,
            boolean rosterVerified, boolean complete, Usage usage) {
        public OwnershipEvidence {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(adapterBinding, "adapterBinding");
            Objects.requireNonNull(engine, "engine");
            Objects.requireNonNull(storage, "storage");
            Objects.requireNonNull(usage, "usage");
            checkpointGenerations = Map.copyOf(checkpointGenerations);
            if (observedTick < 0 || adapterBinding.isBlank() || adapterBinding.length() > 256
                    || checkpointGenerations.size() > 32
                    || checkpointGenerations.values().stream().anyMatch(v -> v < 0)) {
                throw new IllegalArgumentException("invalid ownership evidence scope or generations");
            }
        }
    }
}
