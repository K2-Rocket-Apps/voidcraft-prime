package dev.voidcraft.domain.power;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerFault;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.PowerTopologyFault;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative bridge from physical power components to the ADR-0012 topology graph.
 *
 * <p>Physical component state is the source of graph truth: this system subscribes to the
 * component registry and translates committed events — discovery, removal, damage, repair,
 * relocation, breaker switching, ownership migration — into {@link PowerGraphMutation}s on the
 * ship's graph. It never scans a ship; every mutation is caused by exactly one committed
 * component event, so causal provenance is the registry's, and idle ships cost nothing.
 *
 * <p>Adjacency is face adjacency in ship-local cells: two power components in touching cells
 * form one undirected edge whose capacity is the smaller of the two link ratings and whose
 * enabled flag is the conjunction of the two switch positions. Only a breaker can be open, so a
 * breaker component maps onto its incident edge flags together, exactly as ADR-0012 D1 requires,
 * and a switch command can only ever toggle edges that physical conduits already back.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerNetworkSystem implements ComponentListener, ShipLifecycleListener {

    private static final List<int[]> FACE_OFFSETS = List.of(
            new int[] {1, 0, 0}, new int[] {-1, 0, 0},
            new int[] {0, 1, 0}, new int[] {0, -1, 0},
            new int[] {0, 0, 1}, new int[] {0, 0, -1});

    private final ComponentRegistry components;
    private final PowerTopologyScheduler scheduler;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, Map<BlockCell, ComponentKey>> cellIndex = new LinkedHashMap<>();
    private final Map<ShipKey, Map<ComponentKey, LinkView>> links = new LinkedHashMap<>();
    private final Map<ShipKey, PowerGraphPersistState> pendingInstall = new LinkedHashMap<>();
    private final Set<ShipKey> persistDirty = new LinkedHashSet<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Set<ShipKey> overloadJournaled = new LinkedHashSet<>();
    private final Map<ShipKey, Long> journalSequences = new LinkedHashMap<>();
    private PowerTickResult lastTickResult = new PowerTickResult(0, 0, 0, 0, 0, 0, 0, 0);
    private int lastSwitchToggleCount;
    private final EmergencyPowerController emergency = new EmergencyPowerController(this);
    private final Map<ShipKey, Map<ComponentKey, BreakerMover>> movers = new LinkedHashMap<>();
    private final Map<ShipKey, List<BreakerChange>> breakerChanges = new LinkedHashMap<>();
    private BreakerMover switching = BreakerMover.AS_BUILT;

    /** The most committed breaker changes kept per ship between drains. */
    public static final int MAX_BREAKER_CHANGES = 64;

    /**
     * One committed change of a breaker's position, by any cause.
     *
     * @param breaker the breaker
     * @param closed its new position
     * @param by who moved it
     */
    public record BreakerChange(ComponentKey breaker, boolean closed, BreakerMover by) {
        public BreakerChange {
            Objects.requireNonNull(breaker, "breaker");
            Objects.requireNonNull(by, "by");
        }
    }

    /**
     * One breaker as the Engineering panel shows it.
     *
     * @param breaker the breaker
     * @param cell its ship-local cell
     * @param closed whether it conducts
     * @param damaged whether it is damaged or unavailable
     * @param lastBy who last moved it
     * @param autoMayUse Auto is on and no crew order or trip has taken this breaker from it
     * @param tie Auto counts it as a tie between two networks
     */
    public record BreakerRow(ComponentKey breaker, BlockCell cell, boolean closed, boolean damaged,
            BreakerMover lastBy, boolean autoMayUse, boolean tie) {
        public BreakerRow {
            Objects.requireNonNull(breaker, "breaker");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(lastBy, "lastBy");
        }
    }

    /**
     * @param components the authoritative component registry
     * @param scheduler the ADR-0012 topology scheduler this system feeds
     */
    public PowerNetworkSystem(ComponentRegistry components, PowerTopologyScheduler scheduler) {
        this(components, scheduler, Optional.empty());
    }

    /**
     * @param components the authoritative component registry
     * @param scheduler the ADR-0012 topology scheduler this system feeds
     * @param journal causal journal for switch commands and admission overload, empty in tests
     *     that assert graph state only
     */
    public PowerNetworkSystem(
            ComponentRegistry components,
            PowerTopologyScheduler scheduler,
            Optional<BoundedCausalJournal> journal) {
        this.components = Objects.requireNonNull(components, "components");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /** The scheduler's configured algorithm name. */
    public String algorithm() {
        return scheduler.algorithm();
    }

    /**
     * P4: publish completed topology jobs and schedule dirty work.
     *
     * @return per-call metrics, also retained for {@link #lastTickResult()}
     */
    @CalledIn(TickPhase.P4_PUBLISH_TOPOLOGY)
    public PowerTickResult pumpTopology() {
        lastTickResult = scheduler.pumpP4(null);
        return lastTickResult;
    }

    /** The most recent {@link #pumpTopology()} metrics. */
    public PowerTickResult lastTickResult() {
        return lastTickResult;
    }

    /**
     * The published view P5 consumers read.
     *
     * @param ship the ship
     * @return the view, or empty when the ship is not admitted
     */
    public Optional<PowerPublishedView> published(ShipKey ship) {
        return scheduler.published(ship);
    }

    /**
     * Whether {@link #published} is a view computed from her graph, not the empty placeholder of her registration
     * ({@link PowerTopologyScheduler#computed}).
     *
     * @param ship the ship
     * @return true once a view of her graph has been published since she was admitted
     */
    public boolean computed(ShipKey ship) {
        return scheduler.computed(ship);
    }

    /**
     * @param ship the ship
     * @return where P4 stands for her, in words ({@link PowerTopologyScheduler#topologyState})
     */
    public String topologyState(ShipKey ship) {
        return scheduler.topologyState(ship);
    }

    /**
     * The live graph, for bounded diagnostics only. P5 must use {@link #published(ShipKey)}.
     *
     * @param ship the ship
     * @return the graph, or empty when the ship is not admitted
     */
    public Optional<PowerGraph> graph(ShipKey ship) {
        return scheduler.graph(ship);
    }

    /** Whether derived topology for a ship is behind its live graph. */
    public boolean dirty(ShipKey ship) {
        return scheduler.dirty(ship);
    }

    /** The scheduler owning derived state, exposed for the allocation contract. */
    public PowerTopologyScheduler scheduler() {
        return scheduler;
    }

    /**
     * Commands a breaker's switch position through the component registry.
     *
     * <p>The registry update is the only mutation path: the committed event flows back into this
     * listener, which flips exactly the incident conduit-backed edges. A switch command therefore
     * cannot create connectivity that physical conduits do not back. The origin gate, actor
     * authority, sequence, and rate checks live in {@link PowerCommands}; this method assumes a
     * server-validated caller.
     *
     * @param ship the incarnation the caller believes is live
     * @param breaker the breaker component
     * @param closed the commanded position
     * @param tick the committing tick
     * @return how many edges changed state, or a named fault
     */
    public PowerResult<Integer> setBreaker(
            ShipHandle ship, ComponentKey breaker, boolean closed, TickStamp tick) {
        return setBreaker(ship, breaker, closed, tick, BreakerMover.CREW);
    }

    /**
     * Opens a breaker for an overload trip: the same switch path as a crew order, so Auto leaves it alone, but the
     * panel reads it as tripped.
     *
     * @param ship the incarnation the caller believes is live
     * @param breaker the breaker component
     * @param tick the committing tick
     * @return how many edges changed state, or a named fault
     */
    public PowerResult<Integer> tripBreaker(ShipHandle ship, ComponentKey breaker, TickStamp tick) {
        return setBreaker(ship, breaker, false, tick, BreakerMover.TRIPPED);
    }

    private PowerResult<Integer> setBreaker(
            ShipHandle ship, ComponentKey breaker, boolean closed, TickStamp tick, BreakerMover by) {
        PowerResult<Integer> result = switched(by, () -> setBreakerInternal(ship, breaker, closed, tick));
        if (result.isAvailable()) {
            emergency.manual(ship.ship(), PowerNodeId.ofComponent(breaker));
        }
        return result;
    }

    private PowerResult<Integer> switched(BreakerMover by, java.util.function.Supplier<PowerResult<Integer>> move) {
        BreakerMover previous = switching;
        switching = by;
        try {
            return move.get();
        } finally {
            switching = previous;
        }
    }

    /**
     * Who last moved each breaker, whether Auto may use it and whether it is a tie, for the Engineering panel.
     *
     * @param ship the ship
     * @return every breaker aboard, by component
     */
    public Map<ComponentKey, BreakerRow> breakerRows(ShipKey ship) {
        Map<ComponentKey, LinkView> shipLinks = links.get(ship);
        Optional<PowerGraph> graph = scheduler.graph(ship);
        Optional<PowerPublishedView> view = scheduler.published(ship);
        if (shipLinks == null || graph.isEmpty()) {
            return Map.of();
        }
        boolean auto = emergency.mode(ship).automatic();
        Map<ComponentKey, BreakerMover> moved = movers.getOrDefault(ship, Map.of());
        Map<ComponentKey, BreakerRow> rows = new LinkedHashMap<>();
        for (var entry : shipLinks.entrySet()) {
            LinkView link = entry.getValue();
            if (link.role() != PowerNodeRole.BREAKER) {
                continue;
            }
            PowerNodeId node = PowerNodeId.ofComponent(entry.getKey());
            boolean damaged = graph.get().node(node).map(PowerNode::damaged).orElse(true);
            boolean tie = view.isPresent() && !view.get().dirty()
                    && emergency.isTie(graph.get(), view.get(), node);
            rows.put(entry.getKey(), new BreakerRow(entry.getKey(), link.cell(), link.closed(), damaged,
                    moved.getOrDefault(entry.getKey(), BreakerMover.AS_BUILT),
                    auto && !damaged && !emergency.handFlipped(ship, node), tie));
        }
        return rows;
    }

    /**
     * Takes every breaker change committed since the last call, for the ship's sound cues and the panel's prompt
     * report. At most {@link #MAX_BREAKER_CHANGES} are kept per ship; the oldest are kept.
     *
     * @return the changes, by ship, in commit order
     */
    public Map<ShipKey, List<BreakerChange>> drainBreakerChanges() {
        if (breakerChanges.isEmpty()) {
            return Map.of();
        }
        Map<ShipKey, List<BreakerChange>> drained = new LinkedHashMap<>();
        breakerChanges.forEach((ship, list) -> drained.put(ship, List.copyOf(list)));
        breakerChanges.clear();
        return drained;
    }

    public EmergencyPowerController emergency() {
        return emergency;
    }

    /** Server-authorized policy change; station admission remains the caller's responsibility. */
    public boolean configureEmergency(ShipHandle ship, EmergencyPowerMode mode) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (!ship.equals(live) || scheduler.graph(ship.ship()).isEmpty()) {
            return false;
        }
        emergency.configure(ship, Objects.requireNonNull(mode, "mode"));
        return true;
    }

    PowerResult<Integer> setEmergencyBreaker(ShipHandle ship, ComponentKey breaker, boolean closed, TickStamp tick) {
        var found = components.get(breaker, ship.ship());
        if (!found.isAvailable() || damagedOf(found.orElseThrow().operatingState())) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, breaker));
        }
        return switched(BreakerMover.AUTO, () -> setBreakerInternal(ship, breaker, closed, tick));
    }

    private PowerResult<Integer> setBreakerInternal(
            ShipHandle ship, ComponentKey breaker, boolean closed, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(breaker, "breaker");
        Objects.requireNonNull(tick, "tick");
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.SHIP_UNKNOWN, ship));
        }
        if (!live.epoch().equals(ship.epoch())) {
            return PowerResult.unavailable(PowerFault.of(PowerFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ComponentResult<ComponentRecord> lookup = components.get(breaker, ship.ship());
        if (!lookup.isAvailable()) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, breaker));
        }
        ComponentRecord record = lookup.orElseThrow();
        if (!record.typeId().equals(PowerTypes.BREAKER)) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.NOT_A_BREAKER, ship, breaker));
        }
        PowerLinkExtension extension = (PowerLinkExtension) record.extension().orElseThrow();
        if (extension.closed() == closed) {
            journalSwitch(ship.ship(), breaker, closed, 0, tick);
            return PowerResult.of(0);
        }
        long versionBefore = graphVersion(ship.ship());
        lastSwitchToggleCount = 0;
        ComponentResult<ComponentRecord> updated = components.update(
                breaker,
                ship.ship(),
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(extension.withClosed(closed)),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
        if (!updated.isAvailable()) {
            return PowerResult.unavailable(
                    PowerFault.of(PowerFaultCode.COMPONENT_UNKNOWN, ship, breaker));
        }
        journalSwitch(ship.ship(), breaker, closed, lastSwitchToggleCount, tick, versionBefore);
        return PowerResult.of(lastSwitchToggleCount);
    }

    /**
     * Translates one committed component event into graph mutations.
     *
     * @param event the committed event
     */
    @Override
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        retryAdmission(event);
        if (event instanceof ComponentEvent.Registered registered) {
            if (PowerTypes.isPowerType(registered.record().typeId())) {
                addComponent(registered.record());
            }
        } else if (event instanceof ComponentEvent.Removed removed) {
            if (PowerTypes.isPowerType(removed.record().typeId())) {
                removeComponent(removed.record());
            }
        } else if (event instanceof ComponentEvent.Updated updated) {
            if (PowerTypes.isPowerType(updated.after().typeId())) {
                updateComponent(updated.before(), updated.after());
            }
        } else if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            if (PowerTypes.isPowerType(transferred.after().typeId())) {
                migrateComponent(transferred.before(), transferred.after());
            }
        }
    }

    /**
     * Tracks incarnations, admits ships, and forwards ownership validity to the scheduler.
     *
     * @param transition the observed movement
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        liveHandles.put(key, transition.after());
        if (transition.runsLifecycleFence()) {
            emergency.forget(key);
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            forget(key);
            retiredShips.add(key);
            persistDirty.remove(key);
            return;
        }
        if (transition.to() == ShipLifecycleState.SUSPENDED
                || transition.to() == ShipLifecycleState.MISSING) {
            release(key);
            return;
        }
        ensureAdmitted(transition.after(), transition.tick());
        if (scheduler.graph(key).isEmpty()) {
            return;
        }
        syncEpoch(transition.after());
        ShipHandle live = new ShipHandle(key, scheduler.epoch(key));
        if (transition.to() == ShipLifecycleState.RECONCILING) {
            scheduler.markOwnershipInvalid(live);
        } else if (transition.from() == ShipLifecycleState.RECONCILING) {
            scheduler.markOwnershipValid(live);
        }
    }

    /**
     * Stages one persisted graph for adoption when its ship is admitted.
     *
     * <p>Called by the persister before any lifecycle event. A ship with no staged state
     * reconstructs its graph from the component registry instead. Note the load itself is
     * all-or-nothing: one corrupt file makes the persister unstage every ship, and all of them
     * rebuild from the registry with freshly minted edge ids. Per-file salvage would silently
     * accept a store that failed its checksum discipline.
     *
     * @param state the durable graph
     */
    public void install(PowerGraphPersistState state) {
        Objects.requireNonNull(state, "state");
        pendingInstall.put(state.ship(), state);
    }

    /**
     * Discards a staged graph, used by the persister's failed-load rollback.
     *
     * @param ship the ship
     */
    public void uninstall(ShipKey ship) {
        pendingInstall.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Durable state of every ship whose graph changed since the last acknowledgement.
     *
     * @return capture of each dirty ship's graph
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public List<PowerGraphPersistState> snapshotDirtyGraphs() {
        List<PowerGraphPersistState> dirty = new ArrayList<>();
        for (ShipKey ship : persistDirty) {
            snapshotForPersist(ship).ifPresent(dirty::add);
        }
        return List.copyOf(dirty);
    }

    /**
     * The ships whose durable graph is behind their live one, oldest change first.
     *
     * @return a copy, safe to iterate while capturing
     */
    public List<ShipKey> persistDirtyShips() {
        return List.copyOf(persistDirty);
    }

    /**
     * One ship's persistable state now, for a writer that captures ships one at a time rather than
     * all of them every tick.
     *
     * @param ship the ship
     * @return its live or staged graph's state, empty when it has neither
     */
    public Optional<PowerGraphPersistState> snapshotForPersist(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<PowerGraph> graph = scheduler.graph(ship);
        if (graph.isPresent()) {
            return Optional.of(PowerGraphPersistState.of(graph.get()));
        }
        return Optional.ofNullable(pendingInstall.get(ship));
    }

    /**
     * Marks written captures clean unless the graph moved on since the capture.
     *
     * @param written the captures that were durably stored
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void acknowledge(List<PowerGraphPersistState> written) {
        Objects.requireNonNull(written, "written");
        for (PowerGraphPersistState state : written) {
            Optional<PowerGraph> graph = scheduler.graph(state.ship());
            if (graph.isPresent()) {
                if (graph.get().version() == state.snapshot().topologyVersion()) {
                    persistDirty.remove(state.ship());
                }
            } else {
                PowerGraphPersistState staged = pendingInstall.get(state.ship());
                if (staged != null && staged.snapshot().topologyVersion()
                        == state.snapshot().topologyVersion()) {
                    persistDirty.remove(state.ship());
                }
            }
        }
    }

    /** Ships whose durable file should be deleted. */
    public Set<ShipKey> retired() {
        return Set.copyOf(retiredShips);
    }

    /**
     * Marks retirement deletions done.
     *
     * @param ships the ships whose files were deleted
     */
    public void acknowledgeRetirement(Set<ShipKey> ships) {
        retiredShips.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    private void ensureAdmitted(ShipHandle handle, TickStamp tick) {
        ShipKey key = handle.ship();
        if (scheduler.graph(key).isPresent()) {
            return;
        }
        if (!scheduler.register(handle)) {
            journalOverload(key, tick);
            return;
        }
        overloadJournaled.remove(key);
        PowerGraphPersistState staged = pendingInstall.remove(key);
        if (staged != null) {
            adoptStaged(handle, staged);
        }
        rebuildFromRegistry(handle);
        pruneOrphanNodes(handle);
    }

    /**
     * A refused admission is retried on the next component event for the ship, so a slot freed by
     * another ship's suspension or retirement is claimed without waiting for a lifecycle
     * transition of the refused ship itself.
     */
    private void retryAdmission(ComponentEvent event) {
        if (!PowerTypes.isPowerType(typeOf(event))) {
            return;
        }
        ShipHandle live = liveHandles.get(event.ship());
        if (live != null && scheduler.graph(event.ship()).isEmpty()) {
            ensureAdmitted(live, event.tick());
        }
    }

    private static ComponentTypeId typeOf(ComponentEvent event) {
        if (event instanceof ComponentEvent.Registered registered) {
            return registered.record().typeId();
        }
        if (event instanceof ComponentEvent.Removed removed) {
            return removed.record().typeId();
        }
        if (event instanceof ComponentEvent.Updated updated) {
            return updated.after().typeId();
        }
        return ((ComponentEvent.OwnershipTransferred) event).after().typeId();
    }

    /**
     * An unloaded or quarantined ship releases its scheduler slot and engine state; the final
     * graph is staged so P10 still persists it and a later reload adopts it with its edge ids
     * intact. Admission capacity therefore tracks loaded ships, not lifetime ships.
     */
    private void release(ShipKey ship) {
        Optional<PowerGraph> graph = scheduler.graph(ship);
        if (graph.isPresent()) {
            pendingInstall.put(ship, PowerGraphPersistState.of(graph.get()));
        }
        scheduler.unregister(ship);
        cellIndex.remove(ship);
        links.remove(ship);
        overloadJournaled.remove(ship);
    }

    /**
     * Removes graph nodes whose component no longer exists, so a power file that is staler or
     * fresher than the component file cannot leave phantom conduits bridging networks that no
     * physical component backs. Runs only at admission; bounded by the graph's node count.
     */
    private void pruneOrphanNodes(ShipHandle handle) {
        PowerGraph graph = scheduler.graph(handle.ship()).orElseThrow();
        for (PowerNode node : graph.nodes()) {
            ComponentResult<ComponentRecord> record =
                    components.get(componentOf(node.id()), handle.ship());
            boolean live = record.isAvailable()
                    && PowerTypes.isPowerType(record.orElseThrow().typeId());
            if (!live) {
                requireApplied(handleOf(handle.ship()),
                        new PowerGraphMutation.RemoveNode(node.id()));
                persistDirty.add(handle.ship());
            }
        }
    }

    /**
     * Applies a staged durable graph through the sanctioned mutation path.
     *
     * <p>Nodes and edges re-enter via {@code scheduler.apply}, so the engine sees them as dirty
     * work and derived networks are reconstructed rather than restored, exactly as ADR-0012 D7
     * requires. Mint counters are restored last so re-added ids do not regress them.
     */
    private void adoptStaged(ShipHandle handle, PowerGraphPersistState staged) {
        for (PowerNode node : staged.snapshot().nodes()) {
            requireApplied(handle, new PowerGraphMutation.AddNode(node.withShip(handle.ship())));
        }
        for (PowerEdge edge : staged.snapshot().edges()) {
            requireApplied(handle, new PowerGraphMutation.AddEdge(edge));
        }
        scheduler.graph(handle.ship()).ifPresent(
                graph -> graph.restoreMintCounters(
                        Math.max(staged.nodeMint(), graph.nextNodeValue()),
                        Math.max(staged.edgeMint(), graph.nextEdgeValue())));
        persistDirty.add(handle.ship());
    }

    /**
     * Reconciles the graph with the registry's live power records.
     *
     * <p>Bounded by the ship's component count, and run only on admission — never per tick. A
     * ship restored from a durable graph passes through this as a no-op sweep that also rebuilds
     * the cell index; a ship with no durable graph reconstructs everything from its components.
     */
    private void rebuildFromRegistry(ShipHandle handle) {
        for (ComponentRecord record : components.recordsOf(handle.ship())) {
            if (PowerTypes.isPowerType(record.typeId())) {
                addComponent(record);
            }
        }
    }

    private void addComponent(ComponentRecord record) {
        ShipKey ship = record.ship();
        if (scheduler.graph(ship).isEmpty()) {
            return;
        }
        PowerGraph graph = scheduler.graph(ship).orElseThrow();
        PowerNodeId nodeId = PowerNodeId.ofComponent(record.key());
        LinkView view = viewOf(record);
        links.computeIfAbsent(ship, ignored -> new LinkedHashMap<>()).put(record.key(), view);
        cellIndex.computeIfAbsent(ship, ignored -> new LinkedHashMap<>())
                .put(view.cell(), record.key());
        ShipHandle handle = handleOf(ship);
        boolean damaged = damagedOf(record.operatingState());
        Optional<PowerNode> existing = graph.node(nodeId);
        if (existing.isPresent()
                && (!existing.get().cell().equals(view.cell())
                        || existing.get().role() != view.role()
                        || existing.get().declaredCapacity() != view.declaredCapacity())) {
            requireApplied(handle, new PowerGraphMutation.RemoveNode(nodeId));
            existing = Optional.empty();
        }
        if (existing.isEmpty()) {
            requireApplied(handle, new PowerGraphMutation.AddNode(new PowerNode(
                    nodeId, ship, view.cell(), view.role(), view.declaredCapacity(), damaged)));
        } else if (existing.get().damaged() != damaged) {
            requireApplied(handle, new PowerGraphMutation.SetNodeDamaged(nodeId, damaged));
        }
        ensureEdges(ship, record.key());
        reconcileIncidentEdges(handle, record.key());
        persistDirty.add(ship);
    }

    private void removeComponent(ComponentRecord record) {
        ShipKey ship = record.ship();
        Map<ComponentKey, BreakerMover> moved = movers.get(ship);
        if (moved != null) {
            moved.remove(record.key());
        }
        Map<ComponentKey, LinkView> shipLinks = links.get(ship);
        if (shipLinks != null) {
            LinkView view = shipLinks.remove(record.key());
            if (view != null) {
                Map<BlockCell, ComponentKey> cells = cellIndex.get(ship);
                if (cells != null) {
                    cells.remove(view.cell(), record.key());
                }
            }
        }
        if (scheduler.graph(ship).isEmpty()) {
            return;
        }
        requireApplied(handleOf(ship),
                new PowerGraphMutation.RemoveNode(PowerNodeId.ofComponent(record.key())));
        persistDirty.add(ship);
    }

    private void updateComponent(ComponentRecord before, ComponentRecord after) {
        ShipKey ship = after.ship();
        if (scheduler.graph(ship).isEmpty()) {
            return;
        }
        LinkView beforeView = viewOf(before);
        LinkView afterView = viewOf(after);
        if (!beforeView.cell().equals(afterView.cell())
                || beforeView.declaredCapacity() != afterView.declaredCapacity()
                || beforeView.role() != afterView.role()) {
            removeComponent(before);
            addComponent(after);
            return;
        }
        links.computeIfAbsent(ship, ignored -> new LinkedHashMap<>()).put(after.key(), afterView);
        cellIndex.computeIfAbsent(ship, ignored -> new LinkedHashMap<>())
                .put(afterView.cell(), after.key());
        ShipHandle handle = handleOf(ship);
        PowerNodeId nodeId = PowerNodeId.ofComponent(after.key());
        boolean damagedBefore = damagedOf(before.operatingState());
        boolean damagedAfter = damagedOf(after.operatingState());
        if (damagedBefore != damagedAfter) {
            requireApplied(handle, new PowerGraphMutation.SetNodeDamaged(nodeId, damagedAfter));
            persistDirty.add(ship);
        }
        if (beforeView.linkCapacity() != afterView.linkCapacity()
                || beforeView.closed() != afterView.closed()) {
            reconcileIncidentEdges(handle, after.key());
        }
        if (afterView.role() == PowerNodeRole.BREAKER && beforeView.closed() != afterView.closed()) {
            movers.computeIfAbsent(ship, ignored -> new LinkedHashMap<>()).put(after.key(), switching);
            List<BreakerChange> changes = breakerChanges.computeIfAbsent(ship, ignored -> new ArrayList<>());
            if (changes.size() < MAX_BREAKER_CHANGES) {
                changes.add(new BreakerChange(after.key(), afterView.closed(), switching));
            }
        }
    }

    private void migrateComponent(ComponentRecord before, ComponentRecord after) {
        removeComponent(before);
        addComponent(after);
        persistDirty.add(before.ship());
        persistDirty.add(after.ship());
    }

    /**
     * Adds any missing face-adjacent edge of one component. Existing edges are left alone, so
     * repeated admission sweeps are idempotent.
     */
    private void ensureEdges(ShipKey ship, ComponentKey key) {
        PowerGraph graph = scheduler.graph(ship).orElseThrow();
        Map<BlockCell, ComponentKey> cells = cellIndex.get(ship);
        Map<ComponentKey, LinkView> shipLinks = links.get(ship);
        LinkView view = shipLinks.get(key);
        PowerNodeId nodeId = PowerNodeId.ofComponent(key);
        for (int[] offset : FACE_OFFSETS) {
            BlockCell neighbourCell = view.cell().offset(offset[0], offset[1], offset[2]);
            ComponentKey neighbourKey = cells.get(neighbourCell);
            if (neighbourKey == null || neighbourKey.equals(key)) {
                continue;
            }
            PowerNodeId neighbourId = PowerNodeId.ofComponent(neighbourKey);
            if (graph.node(neighbourId).isEmpty() || hasEdge(graph, nodeId, neighbourId)) {
                continue;
            }
            LinkView neighbourView = shipLinks.get(neighbourKey);
            PowerEdge edge = new PowerEdge(
                    graph.peekNextEdgeId(),
                    nodeId,
                    neighbourId,
                    Math.min(view.linkCapacity(), neighbourView.linkCapacity()),
                    view.closed() && neighbourView.closed(),
                    false);
            requireApplied(handleOf(ship), new PowerGraphMutation.AddEdge(edge));
        }
        persistDirty.add(ship);
    }

    /**
     * Recomputes capacity and enabled state of every edge incident to one component after its
     * link rating or switch position changed. Only incident edges are touched — the dirty region
     * is the component's own links, never the network.
     */
    private void reconcileIncidentEdges(ShipHandle handle, ComponentKey key) {
        ShipKey ship = handle.ship();
        PowerGraph graph = scheduler.graph(ship).orElseThrow();
        Map<ComponentKey, LinkView> shipLinks = links.get(ship);
        LinkView view = shipLinks.get(key);
        PowerNodeId nodeId = PowerNodeId.ofComponent(key);
        int toggled = 0;
        for (PowerEdge edge : graph.incidentEdges(nodeId)) {
            ComponentKey otherKey = componentOf(edge.other(nodeId));
            LinkView otherView = shipLinks.get(otherKey);
            if (otherView == null) {
                continue;
            }
            int capacity = Math.min(view.linkCapacity(), otherView.linkCapacity());
            boolean enabled = view.closed() && otherView.closed();
            if (edge.capacity() != capacity) {
                requireApplied(handle,
                        new PowerGraphMutation.SetEdgeCapacity(edge.id(), capacity));
            }
            if (edge.enabled() != enabled) {
                requireApplied(handle, new PowerGraphMutation.SetEdgeEnabled(edge.id(), enabled));
                toggled++;
            }
        }
        lastSwitchToggleCount = toggled;
        persistDirty.add(ship);
    }

    private static boolean hasEdge(PowerGraph graph, PowerNodeId a, PowerNodeId b) {
        for (PowerEdge edge : graph.incidentEdges(a)) {
            if (edge.other(a).equals(b)) {
                return true;
            }
        }
        return false;
    }

    private void forget(ShipKey ship) {
        scheduler.unregister(ship);
        liveHandles.remove(ship);
        cellIndex.remove(ship);
        links.remove(ship);
        pendingInstall.remove(ship);
        overloadJournaled.remove(ship);
        journalSequences.remove(ship);
        movers.remove(ship);
        breakerChanges.remove(ship);
    }

    private void syncEpoch(ShipHandle handle) {
        int guard = 0;
        while (handle.epoch().isAfter(scheduler.epoch(handle.ship()))) {
            scheduler.bumpEpoch(handle.ship());
            if (++guard > 1_000_000) {
                throw new IllegalStateException("epoch sync did not converge for " + handle);
            }
        }
    }

    private ShipHandle handleOf(ShipKey ship) {
        return new ShipHandle(ship, scheduler.epoch(ship));
    }

    private long graphVersion(ShipKey ship) {
        return scheduler.graph(ship).map(PowerGraph::version).orElse(0L);
    }

    private void requireApplied(ShipHandle handle, PowerGraphMutation mutation) {
        Optional<PowerTopologyFault> fault = scheduler.apply(handle, mutation);
        if (fault.isPresent()) {
            throw new IllegalStateException(
                    "power graph refused " + mutation + " for " + handle + ": " + fault.get());
        }
    }

    private static LinkView viewOf(ComponentRecord record) {
        PowerLinkExtension extension = (PowerLinkExtension) record.extension().orElseThrow(
                () -> new IllegalStateException(
                        "power component " + record.key() + " has no link extension"));
        PowerNodeRole role = PowerTypes.roleOf(record.typeId()).orElseThrow(
                () -> new IllegalStateException(record.typeId() + " is not a power node type"));
        int capacity = extension.declaredCapacity();
        if (role == PowerNodeRole.STORAGE
                && record.origin() == dev.voidcraft.model.component.ComponentOrigin.PHYSICAL) {
            capacity = dev.voidcraft.model.power.PowerBlockRatings.currentStorageCapacity(record.grade(), capacity);
        }
        return new LinkView(
                record.placement().cell(),
                role,
                capacity,
                extension.linkCapacity(),
                extension.closed());
    }

    /** ADR-0012: a node conducts iff it is not damaged; INOPERATIVE and DESTROYED do not. */
    private static boolean damagedOf(ComponentOperatingState state) {
        return state == ComponentOperatingState.INOPERATIVE
                || state == ComponentOperatingState.DESTROYED;
    }

    private ComponentKey componentOf(PowerNodeId node) {
        return new ComponentKey(node.value());
    }

    private void journalSwitch(
            ShipKey ship, ComponentKey breaker, boolean closed, int toggled, TickStamp tick) {
        journalSwitch(ship, breaker, closed, toggled, tick, graphVersion(ship));
    }

    private void journalSwitch(
            ShipKey ship,
            ComponentKey breaker,
            boolean closed,
            int toggled,
            TickStamp tick,
            long versionBefore) {
        if (journal.isEmpty()) {
            return;
        }
        long sequence = journalSequences.merge(ship, 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.POWER_SWITCH,
                "power:switch",
                InvalidationTopic.POWER_TOPOLOGY,
                Optional.empty(),
                Optional.of(breaker),
                versionBefore,
                graphVersion(ship),
                new CausalOutcome.PowerSwitch(closed, toggled, sequence),
                Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                CausalSeverity.INFO));
    }

    private void journalOverload(ShipKey ship, TickStamp tick) {
        if (journal.isEmpty() || !overloadJournaled.add(ship)) {
            return;
        }
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.QUEUE_OVERLOAD,
                "power:admission",
                InvalidationTopic.POWER_TOPOLOGY,
                Optional.empty(),
                Optional.empty(),
                0L,
                0L,
                new CausalOutcome.Invalidation(
                        InvalidationSource.COALESCED,
                        Set.of(InvalidationTopic.POWER_TOPOLOGY),
                        1L),
                Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                CausalSeverity.CRITICAL));
    }

    private record LinkView(
            BlockCell cell,
            PowerNodeRole role,
            int declaredCapacity,
            int linkCapacity,
            boolean closed) {
    }
}
