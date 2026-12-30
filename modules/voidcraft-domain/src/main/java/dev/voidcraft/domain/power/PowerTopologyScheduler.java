package dev.voidcraft.domain.power;

import dev.voidcraft.model.power.PowerAllocationContract;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerIsolationCause;
import dev.voidcraft.model.power.PowerJobStalenessKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Game-thread owner of per-ship power graphs, derived connectivity, and P4 publication.
 *
 * <p>Workers receive {@link PowerGraphSnapshot} copies only. A stale, cancelled, or
 * epoch-mismatched result is dropped and the region stays dirty.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerTopologyScheduler implements PowerAllocationContract {

    private final PowerTopologyBudgets budgets;
    private final List<PowerTopologyBudgets> tiers;
    private final Supplier<ConnectivityEngine> engines;
    private final String algorithm;
    private final Map<ShipKey, ShipPower> ships = new LinkedHashMap<>();
    private final AtomicInteger admittedShips = new AtomicInteger();
    private final int shipCapacity;
    private PowerJobExecutor executor = new InlineJobExecutor();

    public PowerTopologyScheduler(PowerTopologyBudgets budgets, Supplier<ConnectivityEngine> engines) {
        this(List.of(Objects.requireNonNull(budgets, "budgets")), engines);
    }

    /**
     * A scheduler that gives each ship the smallest budget tier its graph fits (Issue #270, ADR-0069).
     *
     * <p>The first tier is every ship's starting tier and sets the per-tick ship count and the worker
     * count; a ship moves up a tier only when its graph outgrows the one it is on, and back down only
     * when it has shrunk well inside the tier below. A scheduler of one tier behaves exactly as before.
     *
     * @param tiers budget tiers, smallest first by {@link PowerTopologyBudgets#maxInput()}
     * @param engines the connectivity engine factory
     */
    public PowerTopologyScheduler(List<PowerTopologyBudgets> tiers, Supplier<ConnectivityEngine> engines) {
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
        ConnectivityEngine probe = engines.get();
        this.algorithm = probe.name();
        this.shipCapacity = Math.addExact(budgets.dirtyRegionsPerTick(), budgets.workers());
    }

    public void setExecutor(PowerJobExecutor next) {
        this.executor = Objects.requireNonNull(next, "executor");
    }

    public PowerTopologyBudgets budgets() {
        return budgets;
    }

    /**
     * The budget tier a ship is on now.
     *
     * @param ship the ship
     * @return its tier, or the first tier for a ship not registered
     */
    public PowerTopologyBudgets budgetsFor(ShipKey ship) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? budgets : tiers.get(state.tier);
    }

    /** Re-picks a ship's tier from its graph's size, with hysteresis, and returns it. */
    private PowerTopologyBudgets tierFor(ShipPower state) {
        long size = state.graph.size();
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
        if (admittedShips.get() >= shipCapacity) {
            return false;
        }
        ConnectivityEngine engine = engines.get();
        PowerGraph graph = new PowerGraph(handle.ship());
        engine.attach(graph);
        ships.put(handle.ship(), new ShipPower(handle, graph, engine));
        admittedShips.incrementAndGet();
        return true;
    }

    public void unregister(ShipKey ship) {
        ShipPower state = ships.remove(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.cancelInFlight();
            admittedShips.decrementAndGet();
        }
    }

    public Optional<PowerGraph> graph(ShipKey ship) {
        return Optional.ofNullable(ships.get(ship)).map(state -> state.graph);
    }

    public Optional<PowerPublishedView> published(ShipKey ship) {
        return Optional.ofNullable(ships.get(ship)).map(state -> state.published);
    }

    /**
     * Whether her published view is one P4 computed from her graph, rather than the empty placeholder she is given
     * when she is registered (her admission, and her re-admission after every lifecycle fence: a warp move, a reload).
     *
     * @param ship the ship
     * @return true once a view of her graph has been published since she was registered
     */
    public boolean computed(ShipKey ship) {
        ShipPower state = ships.get(ship);
        return state != null && state.computed;
    }

    /**
     * Where P4 stands for her, in words, for a log line that must say why her power is not known (final review 2,
     * finding 4): computed; waiting for a job in flight; waiting to be computed; or over every tier's limit, which is
     * never computed.
     *
     * @param ship the ship
     * @return the state, with her graph's size against her tier's limit
     */
    public String topologyState(ShipKey ship) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return "not admitted";
        }
        long size = state.graph.size();
        PowerTopologyBudgets tier = tiers.get(state.tier);
        String where = state.computed ? "computed"
                : size > tiers.get(tiers.size() - 1).maxInput() ? "over every tier's limit, never computed"
                : state.inFlight != null && !state.inFlight.cancelled() ? "a job in flight"
                : "waiting to be computed";
        return where + ", graph " + size + " of " + tier.tierId() + "'s " + tier.maxInput();
    }

    public boolean dirty(ShipKey ship) {
        ShipPower state = ships.get(ship);
        return state != null && state.dirty;
    }

    /**
     * Apply a mutation to the live graph and mark derived topology dirty.
     *
     * @param handle the incarnation
     * @param mutation the change
     * @return empty on success, or a fault if the handle is stale or the ship is gone
     */
    public Optional<PowerTopologyFault> apply(ShipHandle handle, PowerGraphMutation mutation) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(mutation, "mutation");
        ShipPower state = ships.get(handle.ship());
        if (state == null) {
            return Optional.of(PowerTopologyFault.SHIP_UNLOADED);
        }
        if (!state.handle.epoch().equals(handle.epoch())) {
            return Optional.of(PowerTopologyFault.EPOCH_MISMATCH);
        }
        PowerMutationPreview.apply(state.graph, state.engine, mutation);
        state.dirty = true;
        state.published = withDirty(state.published, true);
        state.cancelInFlight();
        return Optional.empty();
    }

    public void markOwnershipInvalid(ShipHandle handle) {
        ShipPower state = require(handle);
        // Her published view is carried over the fence when it is whole for her graph as it stands; see
        // markOwnershipValid. The fence still cancels what is in flight and leaves nothing solvable until it ends.
        state.carried = state.computed && !state.engine.hasPendingWork()
                && state.published.topologyVersion() == state.graph.version() ? state.graph.version() : -1L;
        state.engine.markOwnershipInvalid();
        state.ownershipValid = false;
        state.cancelInFlight();
        state.published = withOwnership(state.published, false);
        state.dirty = false;
    }

    public void markOwnershipValid(ShipHandle handle) {
        ShipPower state = require(handle);
        state.engine.markOwnershipValid();
        state.ownershipValid = true;
        boolean whole = state.carried == state.graph.version() && !state.engine.hasPendingWork();
        state.carried = -1L;
        if (whole) {
            // A move that changed none of her blocks (ADR-0171 Amendment 7): her networks are what they were, so the
            // view she had is hers again, ids and all, and nothing is built again. Her handle is still the new one.
            state.cancelInFlight();
            state.dirty = false;
            state.published = withDirty(withOwnership(state.published, true), false);
            return;
        }
        state.dirty = true;
        state.published = withDirty(withOwnership(state.published, true), true);
        state.cancelInFlight();
    }

    /**
     * Move nodes to a successor and drop edges that would cross ships.
     *
     * @param source current owner
     * @param successor destination
     * @param nodes transferred node ids
     */
    public void migrate(ShipHandle source, ShipHandle successor, List<PowerNodeId> nodes) {
        ShipPower from = require(source);
        ShipPower to = require(successor);
        List<dev.voidcraft.model.power.PowerEdge> dropped = new ArrayList<>();
        for (PowerNodeId id : nodes) {
            from.graph.detachNode(id).ifPresent(detached -> {
                PowerNode moved = detached.node().withShip(successor.ship());
                to.graph.apply(new PowerGraphMutation.AddNode(moved));
                dropped.addAll(detached.droppedEdges());
            });
        }
        for (dev.voidcraft.model.power.PowerEdge edge : dropped) {
            if (to.graph.node(edge.a()).isPresent() && to.graph.node(edge.b()).isPresent()) {
                to.graph.apply(new PowerGraphMutation.AddEdge(edge));
            }
        }
        from.engine.attach(from.graph);
        to.engine.attach(to.graph);
        from.dirty = true;
        to.dirty = true;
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
    public PowerTickResult pumpP4(PowerJobExecutor executorOverride) {
        PowerJobExecutor active = executorOverride == null ? executor : executorOverride;
        int published = 0;
        int stale = 0;
        int cancelled = 0;
        for (PowerTopologyJob job : active.drainCompleted()) {
            ShipPower state = ships.get(job.ship());
            if (state == null) {
                cancelled++;
                continue;
            }
            if (job.cancelled()
                    || job.fault().filter(PowerTopologyFault.CANCELLED::equals).isPresent()) {
                cancelled++;
                state.dirty = true;
                state.inFlight = null;
                continue;
            }
            if (!state.ownershipValid) {
                state.published = withOwnership(state.published, false);
                state.inFlight = null;
                cancelled++;
                continue;
            }
            PowerJobStalenessKey live = state.staleness();
            if (!job.staleness().matches(live)) {
                stale++;
                state.dirty = true;
                state.inFlight = null;
                continue;
            }
            if (job.fault().isPresent()) {
                state.dirty = true;
                state.inFlight = null;
                continue;
            }
            PowerPublishedView view = job.result().orElse(null);
            if (view == null) {
                state.dirty = true;
                state.inFlight = null;
                continue;
            }
            state.published = withDirty(withOwnership(view, state.ownershipValid), false);
            state.computed = true;
            state.dirty = state.engine.hasPendingWork();
            state.inFlight = null;
            published++;
        }

        int examined = 0;
        int syncVisits = 0;
        int submitted = 0;
        int rejected = 0;
        for (ShipPower state : ships.values()) {
            if (!state.dirty && !state.engine.hasPendingWork()) {
                continue;
            }
            if (examined >= budgets.dirtyRegionsPerTick()) {
                break;
            }
            examined++;
            if (!state.ownershipValid) {
                state.published = withOwnership(state.published, false);
                state.dirty = false;
                continue;
            }
            PowerTopologyBudgets tier = tierFor(state);
            if (state.graph.size() > tier.maxInput()) {
                state.dirty = true;
                continue;
            }
            syncVisits += drainSync(state, tier.syncVisitBudget());
            if (!state.engine.hasPendingWork() && state.ownershipValid) {
                state.published = withDirty(state.engine.view(), false);
                state.computed = true;
                state.dirty = false;
                published++;
                continue;
            }
            if (state.inFlight != null && !state.inFlight.cancelled()) {
                continue;
            }
            // Copied only once a job is actually needed: a drain that finished the work, or a job
            // already in flight, makes the copy waste, and on a capital graph the copy is the cost.
            PowerGraphSnapshot snapshot = state.graph.snapshot();
            if (snapshot.size() > tier.maxInput()) {
                state.dirty = true;
                continue;
            }
            PowerTopologyJob job = new PowerTopologyJob(
                    state.staleness(),
                    snapshot,
                    algorithm,
                    tier.maxInput(),
                    tier.maxOutput(),
                    tier.jobWallNanos());
            if (active.submit(job)) {
                state.inFlight = job;
                submitted++;
            } else {
                rejected++;
                state.dirty = true;
            }
        }
        int remaining = 0;
        for (ShipPower state : ships.values()) {
            if (state.dirty || state.engine.hasPendingWork()) {
                remaining++;
            }
        }
        return new PowerTickResult(
                examined, syncVisits, submitted, rejected, published, stale, cancelled, remaining);
    }

    @Override
    public Optional<Integer> declaredGeneration(ShipKey ship, PowerNetworkId network) {
        return aggregate(ship, network).map(value -> value.generationCapacity());
    }

    @Override
    public Optional<Integer> declaredStorage(ShipKey ship, PowerNetworkId network) {
        return aggregate(ship, network).map(value -> value.storageCapacity());
    }

    @Override
    public Optional<Integer> declaredDemand(ShipKey ship, PowerNetworkId network) {
        return aggregate(ship, network).map(value -> value.consumerDemand());
    }

    @Override
    public Optional<PowerIsolationCause> isolationCause(ShipKey ship, PowerNodeId node) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || state.published == null) {
            return Optional.of(PowerIsolationCause.UNPUBLISHED);
        }
        return state.published.isolationOf(node);
    }

    private Optional<dev.voidcraft.model.power.PowerNetworkAggregates> aggregate(
            ShipKey ship, PowerNetworkId network) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || state.published == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(state.published.aggregates().get(network));
    }

    private int drainSync(ShipPower state, int visitBudget) {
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

    private ShipPower require(ShipHandle handle) {
        ShipPower state = ships.get(handle.ship());
        if (state == null) {
            throw new IllegalArgumentException("unknown ship " + handle.ship());
        }
        if (!state.handle.epoch().equals(handle.epoch())) {
            throw new IllegalArgumentException("epoch mismatch for " + handle);
        }
        return state;
    }

    /**
     * The view with its ownership flag set. The same view when the flag already reads so: a view's
     * constructor checks every node it names, so building one per mutation made a capital hull's
     * discovery quadratic in her conduit count (ADR-0089).
     */
    private static PowerPublishedView withOwnership(PowerPublishedView view, boolean valid) {
        if (view == null || view.ownershipValid() == valid) {
            return view;
        }
        return new PowerPublishedView(
                view.ship(),
                view.topologyVersion(),
                valid,
                view.dirty(),
                view.networkOf(),
                view.members(),
                view.aggregates(),
                view.isolated(),
                view.contributions(),
                view.delivery());
    }

    /** The view with its dirty flag set; the same view when it already reads so ({@link #withOwnership}). */
    private static PowerPublishedView withDirty(PowerPublishedView view, boolean dirty) {
        if (view == null || view.dirty() == dirty) {
            return view;
        }
        return new PowerPublishedView(
                view.ship(),
                view.topologyVersion(),
                view.ownershipValid(),
                dirty,
                view.networkOf(),
                view.members(),
                view.aggregates(),
                view.isolated(),
                view.contributions(),
                view.delivery());
    }

    private static final class ShipPower {
        private ShipHandle handle;
        private final PowerGraph graph;
        private final ConnectivityEngine engine;
        private PowerPublishedView published;
        /** Whether {@link #published} has been computed from the graph since registration (not the placeholder). */
        private boolean computed;
        private PowerTopologyJob inFlight;
        private boolean dirty;
        private boolean ownershipValid = true;
        /** The graph version her published view was whole for when ownership was withdrawn, or -1. */
        private long carried = -1L;
        /** Index of the budget tier this ship's graph is solved under. */
        private int tier;

        private ShipPower(ShipHandle handle, PowerGraph graph, ConnectivityEngine engine) {
            this.handle = handle;
            this.graph = graph;
            this.engine = engine;
            this.published = PowerPublishedView.empty(handle.ship(), graph.version());
        }

        private PowerJobStalenessKey staleness() {
            return new PowerJobStalenessKey(handle.ship(), handle.epoch(), graph.version());
        }

        private void cancelInFlight() {
            if (inFlight != null) {
                inFlight.cancel();
                inFlight = null;
            }
        }

        private void bumpEpoch() {
            handle = new ShipHandle(handle.ship(), handle.epoch().next());
        }
    }

    /** Advance the ship's epoch, cancelling in-flight work. Used by unload/reload tests. */
    public void bumpEpoch(ShipKey ship) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.bumpEpoch();
            state.cancelInFlight();
            state.dirty = true;
        }
    }

    public ShipEpoch epoch(ShipKey ship) {
        return ships.get(ship).handle.epoch();
    }

    boolean hasInFlight(ShipKey ship) {
        ShipPower state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state != null && state.inFlight != null && !state.inFlight.cancelled();
    }
}
