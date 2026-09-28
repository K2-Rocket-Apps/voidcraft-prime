package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentJobStalenessKey;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.CompartmentSnapshot;
import dev.voidcraft.model.atmosphere.CompartmentTopologyFault;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Game-thread owner of per-ship compartment grids, derived topology, and P4 publication.
 *
 * <p>Workers receive {@link CompartmentSnapshot} copies only. A stale, cancelled, or
 * epoch-mismatched result is dropped and the ship stays dirty. Consumers — pressure simulation,
 * bulkhead control, entity queries — read {@link CompartmentPublishedView} and never the live
 * grid; a dirty or ownership-invalid view is not solvable and later phases degrade rather than
 * flowing gas across a topology known to be behind.
 */
@CalledOn(ThreadRole.GAME)
public final class CompartmentTopologyScheduler {

    private final CompartmentTopologyBudgets budgets;
    private final List<CompartmentTopologyBudgets> tiers;
    private final Supplier<CompartmentEngine> engines;
    private final String algorithm;
    private final Map<ShipKey, ShipAtmosphere> ships = new LinkedHashMap<>();
    private final int shipCapacity;
    private ShipKey examineCursor;
    private CompartmentJobExecutor executor = new InlineCompartmentJobExecutor();

    public CompartmentTopologyScheduler(
            CompartmentTopologyBudgets budgets, Supplier<CompartmentEngine> engines) {
        this(List.of(Objects.requireNonNull(budgets, "budgets")), engines);
    }

    /**
     * A scheduler that gives each ship the smallest budget tier its grid fits (Issue #270, ADR-0069).
     *
     * <p>The first tier is every ship's starting tier and sets the per-tick ship count and the worker
     * count; a ship moves up a tier only when its occupied regions outgrow the one it is on, and back
     * down only when it has shrunk well inside the tier below. A scheduler of one tier behaves exactly
     * as before.
     *
     * @param tiers budget tiers, smallest first by {@link CompartmentTopologyBudgets#maxInput()}
     * @param engines the compartment engine factory
     */
    public CompartmentTopologyScheduler(
            List<CompartmentTopologyBudgets> tiers, Supplier<CompartmentEngine> engines) {
        Objects.requireNonNull(tiers, "tiers");
        if (tiers.isEmpty()) {
            throw new IllegalArgumentException("a scheduler needs at least one budget tier");
        }
        for (int i = 1; i < tiers.size(); i++) {
            if (tiers.get(i).maxInput() <= tiers.get(i - 1).maxInput()) {
                throw new IllegalArgumentException("budget tiers must grow in maxInput");
            }
        }
        this.tiers = List.copyOf(tiers);
        this.budgets = this.tiers.get(0);
        this.engines = Objects.requireNonNull(engines, "engines");
        this.algorithm = engines.get().name();
        this.shipCapacity = Math.addExact(budgets.dirtyRegionsPerTick(), budgets.workers());
    }

    public void setExecutor(CompartmentJobExecutor next) {
        this.executor = Objects.requireNonNull(next, "executor");
    }

    public CompartmentTopologyBudgets budgets() {
        return budgets;
    }

    /**
     * The budget tier a ship is on now.
     *
     * @param ship the ship
     * @return its tier, or the first tier for a ship not registered
     */
    public CompartmentTopologyBudgets budgetsFor(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? budgets : tiers.get(state.tier);
    }

    /** Re-picks a ship's tier from its grid's occupied regions, with hysteresis, and returns it. */
    private CompartmentTopologyBudgets tierFor(ShipAtmosphere state) {
        long size = state.grid.occupiedRegionCount();
        while (state.tier < tiers.size() - 1 && size > tiers.get(state.tier).maxInput()) {
            state.tier++;
        }
        while (state.tier > 0 && size * 10L < tiers.get(state.tier - 1).maxInput() * 9L) {
            state.tier--;
        }
        return tiers.get(state.tier);
    }

    public String algorithm() {
        return algorithm;
    }

    public int shipCount() {
        return ships.size();
    }

    /**
     * Admit a ship. Beyond {@code dirtyRegions + workers} the extra ship is refused so the
     * completion queue can always hold in-flight work.
     */
    public boolean register(ShipHandle handle) {
        Objects.requireNonNull(handle, "handle");
        if (ships.containsKey(handle.ship())) {
            throw new IllegalArgumentException("ship already registered: " + handle.ship());
        }
        if (ships.size() >= shipCapacity) {
            return false;
        }
        CompartmentEngine engine = engines.get();
        CompartmentGrid grid = new CompartmentGrid(handle.ship());
        engine.attach(grid);
        ships.put(handle.ship(), new ShipAtmosphere(handle, grid, engine));
        return true;
    }

    public void unregister(ShipKey ship) {
        ShipAtmosphere state = ships.remove(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.cancelInFlight();
        }
    }

    public Optional<CompartmentGrid> grid(ShipKey ship) {
        return Optional.ofNullable(ships.get(ship)).map(state -> state.grid);
    }

    public Optional<CompartmentPublishedView> published(ShipKey ship) {
        return Optional.ofNullable(ships.get(ship)).map(state -> state.published);
    }

    /**
     * The id-independent partition fingerprint of a ship's committed topology.
     *
     * <p>Exposed for differential verification and diagnostics: it is what an offline oracle's
     * fingerprint is compared against, so a production wiring can be held to the same equivalence
     * the prototype engines are.
     *
     * @param ship the ship
     * @return the checksum, or empty when the ship is not registered
     */
    public Optional<dev.voidcraft.model.atmosphere.CompartmentChecksum> checksum(ShipKey ship) {
        return Optional.ofNullable(ships.get(ship)).map(state -> state.engine.checksum());
    }

    public boolean dirty(ShipKey ship) {
        ShipAtmosphere state = ships.get(ship);
        return state != null && state.dirty;
    }

    /**
     * Apply one cell write to the live grid and mark derived topology dirty.
     *
     * @param handle the incarnation
     * @param write the change
     * @return empty on success, or a fault if the handle is stale or the ship is gone
     */
    public Optional<CompartmentTopologyFault> apply(ShipHandle handle, CellWrite write) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(write, "write");
        ShipAtmosphere state = ships.get(handle.ship());
        if (state == null) {
            return Optional.of(CompartmentTopologyFault.SHIP_UNLOADED);
        }
        if (!state.handle.epoch().equals(handle.epoch())) {
            return Optional.of(CompartmentTopologyFault.EPOCH_MISMATCH);
        }
        CellState previous = state.grid.apply(write);
        if (previous.equals(write.state())) {
            return Optional.empty();
        }
        state.engine.onWrite(write.cell(), previous, write.state());
        state.dirty = true;
        if (state.published != null && !state.published.dirty()) {
            state.published = withDirty(state.published, true);
        }
        state.cancelInFlight();
        return Optional.empty();
    }

    public void markOwnershipInvalid(ShipHandle handle) {
        ShipAtmosphere state = require(handle);
        state.engine.markOwnershipInvalid();
        state.ownershipValid = false;
        state.cancelInFlight();
        state.published = withOwnership(state.published, false);
        state.dirty = false;
    }

    public void markOwnershipValid(ShipHandle handle) {
        ShipAtmosphere state = require(handle);
        state.engine.markOwnershipValid();
        state.ownershipValid = true;
        state.dirty = true;
        state.published = withDirty(withOwnership(state.published, true), true);
        state.cancelInFlight();
    }

    /**
     * Move whole regions to a successor grid, for a ship split. Both ships re-derive their
     * topology from their remaining structure; compartment ids do not cross ships.
     *
     * @param source current owner
     * @param successor destination
     * @param regions transferred regions
     */
    public void migrate(ShipHandle source, ShipHandle successor, Iterable<RegionKey> regions) {
        ShipAtmosphere from = require(source);
        ShipAtmosphere to = require(successor);
        Map<RegionKey, RegionState> moved = from.grid.detachRegions(regions);
        to.grid.attachRegions(moved);
        from.engine.attach(from.grid);
        to.engine.attach(to.grid);
        from.dirty = true;
        to.dirty = true;
        from.published = withDirty(from.published, true);
        to.published = withDirty(to.published, true);
        from.cancelInFlight();
        to.cancelInFlight();
    }

    /**
     * P4: publish completed jobs, then schedule dirty work.
     *
     * @param executorOverride executor to use, or {@code null} for the configured one
     * @return per-call metrics
     */
    @CalledIn(TickPhase.P4_PUBLISH_TOPOLOGY)
    public CompartmentTickResult pumpP4(CompartmentJobExecutor executorOverride) {
        CompartmentJobExecutor active = executorOverride == null ? executor : executorOverride;
        int published = 0;
        int stale = 0;
        int cancelled = 0;
        for (CompartmentTopologyJob job : active.drainCompleted()) {
            ShipAtmosphere state = ships.get(job.ship());
            if (state == null) {
                cancelled++;
                continue;
            }
            if (job.cancelled()
                    || job.fault().filter(CompartmentTopologyFault.CANCELLED::equals)
                            .isPresent()) {
                cancelled++;
                state.dirty = true;
                clearInFlight(state, job);
                continue;
            }
            if (!state.ownershipValid) {
                state.published = withOwnership(state.published, false);
                clearInFlight(state, job);
                cancelled++;
                continue;
            }
            CompartmentJobStalenessKey live = state.staleness();
            if (!job.staleness().matches(live)) {
                stale++;
                state.dirty = true;
                clearInFlight(state, job);
                continue;
            }
            if (job.fault().isPresent()) {
                state.dirty = true;
                clearInFlight(state, job);
                continue;
            }
            CompartmentPublishedView view = job.result().orElse(null);
            if (view == null) {
                state.dirty = true;
                clearInFlight(state, job);
                continue;
            }
            state.published = withDirty(withOwnership(view, state.ownershipValid), false);
            state.dirty = state.engine.hasPendingWork();
            clearInFlight(state, job);
            published++;
        }

        int examined = 0;
        int syncVisits = 0;
        int submitted = 0;
        int rejected = 0;
        for (ShipAtmosphere state : rotationOrder()) {
            if (!state.dirty && !state.engine.hasPendingWork()) {
                continue;
            }
            if (examined >= budgets.dirtyRegionsPerTick()) {
                break;
            }
            examined++;
            examineCursor = state.handle.ship();
            if (!state.ownershipValid) {
                state.published = withOwnership(state.published, false);
                state.dirty = false;
                continue;
            }
            CompartmentTopologyBudgets tier = tierFor(state);
            if (state.grid.occupiedRegionCount() > tier.maxInput()) {
                state.dirty = true;
                continue;
            }
            syncVisits += drainSync(state, tier.syncVisitBudget());
            if (!state.engine.hasPendingWork() && state.ownershipValid) {
                state.published = withDirty(state.engine.view(), false);
                state.dirty = false;
                published++;
                continue;
            }
            if (state.inFlight != null && !state.inFlight.cancelled()) {
                continue;
            }
            // Copied only once a job is actually needed: on a capital grid the copy is the cost, and a
            // drain that finished the work or a job already in flight makes it waste.
            CompartmentSnapshot snapshot = state.grid.snapshot();
            CompartmentTopologyJob job = new CompartmentTopologyJob(
                    state.staleness(),
                    snapshot,
                    algorithm,
                    tier.maxInput(),
                    tier.maxOutput(),
                    tier.jobWallNanos(),
                    state.engine.view(),
                    state.engine.mintWatermark());
            if (active.submit(job)) {
                state.inFlight = job;
                submitted++;
            } else {
                rejected++;
                state.dirty = true;
            }
        }
        int remaining = 0;
        for (ShipAtmosphere state : ships.values()) {
            if (state.dirty || state.engine.hasPendingWork()) {
                remaining++;
            }
        }
        return new CompartmentTickResult(
                examined, syncVisits, submitted, rejected, published, stale, cancelled, remaining);
    }

    /**
     * Rebind a tracked ship to a newer incarnation, cancelling in-flight work.
     *
     * <p>Every ADR-0002 lifecycle transition bumps the epoch, so a system that follows the
     * lifecycle has to tell the scheduler which incarnation is live; otherwise the next staleness
     * check compares a fresh job against a handle that no longer exists and every result is
     * dropped as an epoch mismatch. The mirror and derived topology are kept: what changed is the
     * incarnation, not the structure.
     *
     * @param handle the live incarnation, which must supersede or equal the tracked one
     * @return true when the ship was tracked and is now bound to {@code handle}
     */
    public boolean rebind(ShipHandle handle) {
        Objects.requireNonNull(handle, "handle");
        ShipAtmosphere state = ships.get(handle.ship());
        if (state == null) {
            return false;
        }
        if (state.handle.equals(handle)) {
            return true;
        }
        if (!handle.supersedes(state.handle)) {
            throw new IllegalArgumentException(
                    "rebind must not move backwards: " + state.handle + " -> " + handle);
        }
        state.handle = handle;
        state.cancelInFlight();
        state.dirty = true;
        state.published = withDirty(state.published, true);
        return true;
    }

    /** Advance the ship's epoch, cancelling in-flight work. Used by unload/reload tests. */
    public void bumpEpoch(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.handle = new ShipHandle(state.handle.ship(), state.handle.epoch().next());
            state.cancelInFlight();
            state.dirty = true;
        }
    }

    public ShipEpoch epoch(ShipKey ship) {
        return ships.get(ship).handle.epoch();
    }

    boolean hasInFlight(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state != null && state.inFlight != null && !state.inFlight.cancelled();
    }

    private int drainSync(ShipAtmosphere state, int visitBudget) {
        int used = 0;
        int remaining = visitBudget;
        int guard = 0;
        while (remaining > 0 && state.engine.hasPendingWork()) {
            int step = state.engine.pump(remaining);
            if (step == 0) {
                break;
            }
            used += step;
            remaining -= step;
            if (++guard > 1_000_000) {
                break;
            }
        }
        return used;
    }

    /**
     * Ships in examination order, starting after the cursor, so a fleet with more dirty ships
     * than the per-tick bound rotates instead of starving the tail.
     */
    private java.util.List<ShipAtmosphere> rotationOrder() {
        java.util.List<ShipAtmosphere> order = new java.util.ArrayList<>(ships.values());
        if (examineCursor == null) {
            return order;
        }
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).handle.ship().equals(examineCursor)) {
                java.util.Collections.rotate(order, -(i + 1));
                break;
            }
        }
        return order;
    }

    /**
     * Forget an in-flight job only when it is still the tracked one: a stale completion must not
     * clobber the tracking of a newer submission. Found by independent review.
     */
    private static void clearInFlight(ShipAtmosphere state, CompartmentTopologyJob job) {
        if (state.inFlight == job) {
            state.inFlight = null;
        }
    }

    private ShipAtmosphere require(ShipHandle handle) {
        ShipAtmosphere state = ships.get(handle.ship());
        if (state == null) {
            throw new IllegalArgumentException("unknown ship " + handle.ship());
        }
        if (!state.handle.epoch().equals(handle.epoch())) {
            throw new IllegalArgumentException("epoch mismatch for " + handle);
        }
        return state;
    }

    private static CompartmentPublishedView withOwnership(
            CompartmentPublishedView view, boolean valid) {
        if (view == null) {
            return null;
        }
        return new CompartmentPublishedView(
                view.ship(), view.topologyVersion(), valid, view.dirty(),
                view.compartments(), view.connections(), view.lookup());
    }

    private static CompartmentPublishedView withDirty(
            CompartmentPublishedView view, boolean dirty) {
        if (view == null) {
            return null;
        }
        return new CompartmentPublishedView(
                view.ship(), view.topologyVersion(), view.ownershipValid(), dirty,
                view.compartments(), view.connections(), view.lookup());
    }

    private static final class ShipAtmosphere {
        private ShipHandle handle;
        private final CompartmentGrid grid;
        private final CompartmentEngine engine;
        private CompartmentPublishedView published;
        private CompartmentTopologyJob inFlight;
        private boolean dirty;
        private boolean ownershipValid = true;
        /** Index of the budget tier this ship's grid is solved under. */
        private int tier;

        private ShipAtmosphere(
                ShipHandle handle, CompartmentGrid grid, CompartmentEngine engine) {
            this.handle = handle;
            this.grid = grid;
            this.engine = engine;
            this.published = CompartmentPublishedView.empty(handle.ship(), grid.version());
        }

        private CompartmentJobStalenessKey staleness() {
            return new CompartmentJobStalenessKey(
                    handle.ship(), handle.epoch(), grid.version());
        }

        private void cancelInFlight() {
            if (inFlight != null) {
                inFlight.cancel();
                inFlight = null;
            }
        }
    }
}
