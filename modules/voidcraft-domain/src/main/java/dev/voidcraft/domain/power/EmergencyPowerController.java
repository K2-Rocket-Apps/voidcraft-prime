package dev.voidcraft.domain.power;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.EmergencyPowerPlanner;
import dev.voidcraft.model.power.EmergencyPowerStatus;
import dev.voidcraft.model.power.EmergencyPowerStatus.Phase;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Optional supervisory restoration, outside the P5 allocator. It takes one immutable input
 * after a clean publication and evaluates candidate physical switch changes with the existing
 * topology engine and allocator. The game thread commits at most one switch per cooldown.
 *
 * <p>One outstanding worker per server, no queue; snapshot size, paths, attempts, time and
 * candidate evaluations are bounded. No worker touches a live graph or component registry.
 */
public final class EmergencyPowerController {

    static final int MAX_GRAPH_ENTRIES = 150_000;
    static final int MAX_CANDIDATES = 32;
    static final int MAX_EVALUATIONS = 48;
    static final int RETRY_TICKS = 40;
    static final int RECOVERY_TICKS = 200;
    static final int MAX_ATTEMPTS = 3;
    private static final long WALL_NANOS = 1_500_000_000L;
    private final PowerNetworkSystem topology;
    private final Map<ShipKey, State> ships = new LinkedHashMap<>();
    private CompletableFuture<Answer> worker;
    private Input inFlight;

    EmergencyPowerController(PowerNetworkSystem topology) {
        this.topology = topology;
    }

    public EmergencyPowerStatus status(ShipKey ship) {
        State s = ships.get(ship);
        return s == null ? EmergencyPowerStatus.OFF : new EmergencyPowerStatus(s.mode, s.phase,
                s.operations, s.autoClosed.size(), s.manual.size(), s.starved, s.networks, s.candidates);
    }

    public EmergencyPowerMode mode(ShipKey ship) {
        State state = ships.get(ship);
        return state == null ? EmergencyPowerMode.OFF : state.mode;
    }

    void configure(ShipHandle handle, EmergencyPowerMode mode) {
        State s = ships.computeIfAbsent(handle.ship(), key -> new State());
        if (s.mode != mode) {
            s.mode = mode;
            s.revision++;
            s.attempts = 0;
            s.next = 0;
            s.stableSince = -1;
            s.pending = null;
            s.phase = mode.automatic() ? Phase.STABLE : Phase.DISABLED;
            // OFF -> AUTO is an explicit new policy session; it releases old manual exclusions.
            if (mode == EmergencyPowerMode.OFF) {
                s.manual.clear();
            }
        }
    }

    void manual(ShipKey ship, PowerNodeId breaker) {
        State s = ships.get(ship);
        if (s != null) {
            s.manual.add(breaker);
            s.autoClosed.remove(breaker);
            s.revision++;
            s.pending = null;
        }
    }

    void forget(ShipKey ship) {
        ships.remove(ship);
    }

    /**
     * Called after P5's actual allocation, retaining precisely the inputs that solve used.
     * An ordinary OFF ship pays one map lookup. Opted-in ships check load deficits at a
     * bounded interval; conduits are copied only on an eligible decision, not every tick.
     */
    void observe(ShipHandle handle, TickStamp tick, PowerPublishedView view, PowerAllocationView baseline,
            Map<PowerNodeId, Integer> stored, Map<PowerNodeId, PowerPriority> ranks,
            Map<PowerNodeId, Integer> extra, List<PowerAttachedLoad> attached,
            Map<PowerNodeId, Integer> ceilings, Set<PowerNetworkId> locks) {
        collect();
        State s = ships.get(handle.ship());
        if (s == null || !s.mode.automatic()) {
            return;
        }
        long now = tick.tick();
        if (!baseline.solvable() || view.dirty() || !view.ownershipValid()) {
            s.phase = Phase.WAITING_TOPOLOGY;
            s.stableSince = -1;
            s.pending = null;
            return;
        }
        if (s.version != view.topologyVersion()) {
            s.version = view.topologyVersion();
            s.attempts = 0;
            s.stableSince = -1;
        }
        if (s.pending != null) {
            Input prior = s.pending.input();
            if (!prior.handle().equals(handle) || prior.revision() != s.revision
                    || prior.view().topologyVersion() != view.topologyVersion()
                    || !sameDemand(prior.baseline(), baseline)
                    || !supplyAtLeast(prior.baseline(), baseline)) {
                s.pending = null;
                s.phase = Phase.STALE;
            }
            s.validatedTick = s.pending == null ? -1 : now;
            return;
        }
        if (now < s.next || worker != null) {
            return;
        }
        s.next = now + RETRY_TICKS;
        int starved = deficits(baseline);
        if (starved != s.starved) {
            s.attempts = 0;
        }
        s.starved = starved;
        s.networks = view.aggregates().size();
        if (s.starved == 0) {
            if (s.stableSince < 0) {
                s.stableSince = now;
            }
            if (s.autoClosed.isEmpty() || now - s.stableSince < RECOVERY_TICKS) {
                s.phase = Phase.STABLE;
                return;
            }
        } else {
            s.stableSince = -1;
        }
        if (s.attempts >= MAX_ATTEMPTS) {
            s.phase = Phase.BUDGET_LIMIT;
            // Rare retry for repaired generation or changing demand without a topology event.
            if (now < s.retryAfter) {
                return;
            }
            s.attempts = 0;
        }
        var graph = topology.graph(handle.ship());
        if (graph.isEmpty() || graph.orElseThrow().version() != view.topologyVersion()) {
            s.phase = Phase.WAITING_TOPOLOGY;
            return;
        }
        if (graph.orElseThrow().size() > MAX_GRAPH_ENTRIES) {
            s.phase = Phase.BUDGET_LIMIT;
            return;
        }
        s.attempts++;
        s.retryAfter = now + 600;
        Input input = new Input(handle, s.revision, view, baseline, graph.orElseThrow().snapshot(),
                Map.copyOf(stored), Map.copyOf(ranks), Map.copyOf(extra), List.copyOf(attached),
                Map.copyOf(ceilings), Set.copyOf(s.manual), Set.copyOf(s.autoClosed), s.starved == 0,
                lockedStorage(view, locks));
        s.phase = Phase.EVALUATING;
        inFlight = input;
        worker = CompletableFuture.supplyAsync(() -> evaluate(input));
    }

    private void collect() {
        if (worker == null || !worker.isDone()) {
            return;
        }
        Input input = inFlight;
        try {
            Answer answer = worker.join();
            State s = ships.get(input.handle().ship());
            if (s != null && s.mode.automatic() && s.revision == input.revision()
                    && s.version == input.view().topologyVersion()) {
                s.candidates = answer.candidates();
                s.phase = answer.phase();
                if (answer.breaker() != null) {
                    s.pending = new Pending(input, answer);
                }
            }
        } catch (RuntimeException failed) {
            State s = ships.get(input.handle().ship());
            if (s != null && s.revision == input.revision()) {
                s.phase = Phase.BUDGET_LIMIT;
            }
        } finally {
            worker = null;
            inFlight = null;
        }
    }

    /** Commit only a still-current physical operation after the thermal consequences have committed. */
    public void commit(ShipHandle handle, TickStamp tick) {
        State s = ships.get(handle.ship());
        if (s == null || !s.mode.automatic() || s.pending == null) {
            return;
        }
        Pending pending = s.pending;
        s.pending = null;
        var published = topology.published(handle.ship());
        PowerNodeId breaker = pending.answer().breaker();
        if (s.validatedTick != tick.tick() || !pending.input().handle().equals(handle)
                || pending.input().revision() != s.revision
                || s.manual.contains(breaker) || published.isEmpty()
                || published.orElseThrow().dirty() || !published.orElseThrow().ownershipValid()
                || published.orElseThrow().topologyVersion() != pending.input().view().topologyVersion()
                || topology.graph(handle.ship()).map(PowerGraph::version).orElse(-1L)
                != pending.input().view().topologyVersion()) {
            s.phase = Phase.STALE;
            return;
        }
        boolean close = pending.answer().close();
        var result = topology.setEmergencyBreaker(handle, new ComponentKey(breaker.value()), close, tick);
        if (!result.isAvailable() || result.orElseThrow() == 0) {
            s.phase = Phase.STALE;
            return;
        }
        if (close) {
            s.autoClosed.add(breaker);
        } else {
            s.autoClosed.remove(breaker);
        }
        s.operations++;
        s.next = tick.tick() + RETRY_TICKS;
        s.stableSince = -1;
        s.phase = Phase.RESTORING;
    }

    private static Answer evaluate(Input input) {
        long deadline = System.nanoTime() + WALL_NANOS;
        if (input.recover()) {
            for (PowerNodeId id : input.autoClosed().stream()
                    .sorted(Comparator.comparingLong(PowerNodeId::value)).toList()) {
                if (System.nanoTime() >= deadline) {
                    return new Answer(null, false, 0, Phase.BUDGET_LIMIT);
                }
                if (input.manual().contains(id)) {
                    continue;
                }
                var predicted = allocation(input, List.of(id), false, deadline);
                if (predicted.isPresent() && preservesAll(input.baseline(), predicted.orElseThrow())) {
                    return new Answer(id, false, 0, Phase.RESTORING);
                }
            }
            return new Answer(null, false, 0, Phase.STABLE);
        }
        List<EmergencyPowerPlanner.Tie> candidates = ties(input.snapshot(), input.view(), input.manual());
        var decision = EmergencyPowerPlanner.plan(input.baseline(), candidates,
                ids -> allocation(input, ids, true, deadline), MAX_EVALUATIONS);
        if (!decision.breakers().isEmpty()) {
            return new Answer(decision.breakers().get(0), true, candidates.size(), Phase.RESTORING);
        }
        return new Answer(null, true, candidates.size(),
                decision.exhausted() || System.nanoTime() >= deadline ? Phase.BUDGET_LIMIT : Phase.NO_PATH);
    }

    /**
     * Collapse the physical switch candidates to network pairs. A breaker with more than
     * two distinct live neighbours or a breaker-to-breaker link is deliberately refused.
     * Retain two strongest independent candidates per pair for location-sensitive metering.
     */
    static List<EmergencyPowerPlanner.Tie> ties(PowerGraphSnapshot snapshot, PowerPublishedView view,
            Set<PowerNodeId> excluded) {
        Map<PowerNodeId, PowerNode> nodes = new HashMap<>();
        Map<PowerNodeId, List<PowerEdge>> incident = new HashMap<>();
        for (PowerNode node : snapshot.nodes()) {
            nodes.put(node.id(), node);
            if (node.role() == PowerNodeRole.BREAKER && node.conducting() && !excluded.contains(node.id())) {
                incident.put(node.id(), new ArrayList<>());
            }
        }
        for (PowerEdge edge : snapshot.edges()) {
            List<PowerEdge> a = incident.get(edge.a());
            List<PowerEdge> b = incident.get(edge.b());
            if (a != null) {
                a.add(edge);
            }
            if (b != null) {
                b.add(edge);
            }
        }
        Map<Pair, List<RatedTie>> pairs = new HashMap<>();
        for (var entry : incident.entrySet()) {
            rate(entry.getKey(), entry.getValue(), nodes::get, view).ifPresent(tie -> pairs.computeIfAbsent(
                    new Pair(tie.tie().a(), tie.tie().b()), key -> new ArrayList<>()).add(tie));
        }
        return pairs.values().stream().flatMap(list -> list.stream()
                .sorted(Comparator.comparingInt(RatedTie::rating).reversed()
                        .thenComparingLong(tie -> tie.tie().breaker().value())).limit(2))
                .sorted(Comparator.comparingLong(tie -> tie.tie().breaker().value()))
                .limit(MAX_CANDIDATES).map(RatedTie::tie).toList();
    }

    /**
     * One open breaker as Auto's candidate search judges it: a tie only when every incident edge is open, no peer is a
     * breaker, and its live peers sit in exactly two networks.
     */
    private static Optional<RatedTie> rate(PowerNodeId breaker, List<PowerEdge> incident,
            java.util.function.Function<PowerNodeId, PowerNode> nodes, PowerPublishedView view) {
        Set<PowerNetworkId> ends = new HashSet<>();
        int rating = Integer.MAX_VALUE;
        for (PowerEdge edge : incident) {
            PowerNode peer = nodes.apply(edge.other(breaker));
            if (edge.enabled() || peer == null || peer.role() == PowerNodeRole.BREAKER) {
                return Optional.empty();
            }
            if (edge.damaged() || edge.capacity() == 0 || !peer.conducting()) {
                continue;
            }
            PowerNetworkId network = view.networkOf().get(peer.id());
            if (network != null) {
                ends.add(network);
                rating = Math.min(rating, edge.capacity());
            }
        }
        if (ends.size() != 2) {
            return Optional.empty();
        }
        List<PowerNetworkId> sorted = ends.stream().sorted(Comparator.comparingLong(PowerNetworkId::value)).toList();
        return Optional.of(new RatedTie(new EmergencyPowerPlanner.Tie(breaker, sorted.get(0), sorted.get(1)), rating));
    }

    /**
     * Whether Auto would count this breaker as a tie between two networks now, or closed it as one.
     *
     * @param graph the ship's live graph
     * @param view its published view
     * @param breaker the breaker's node
     * @return true for a tie
     */
    boolean isTie(PowerGraph graph, PowerPublishedView view, PowerNodeId breaker) {
        if (autoClosed(graph.ship(), breaker)) {
            return true;
        }
        var node = graph.node(breaker);
        if (node.isEmpty() || node.get().role() != PowerNodeRole.BREAKER || !node.get().conducting()) {
            return false;
        }
        return rate(breaker, graph.incidentEdges(breaker), id -> graph.node(id).orElse(null), view).isPresent();
    }

    /**
     * @param ship a ship
     * @param breaker a breaker's node
     * @return whether a crew order or a trip moved it, so Auto leaves it alone
     */
    public boolean handFlipped(ShipKey ship, PowerNodeId breaker) {
        State s = ships.get(ship);
        return s != null && s.manual.contains(breaker);
    }

    /**
     * @param ship a ship
     * @param breaker a breaker's node
     * @return whether Auto closed it and has not opened it again
     */
    public boolean autoClosed(ShipKey ship, PowerNodeId breaker) {
        State s = ships.get(ship);
        return s != null && s.autoClosed.contains(breaker);
    }

    /** Rebuild a private counterfactual graph with production metered-link semantics. */
    private static Optional<PowerAllocationView> allocation(Input input, List<PowerNodeId> breakers,
            boolean close, long deadline) {
        if (System.nanoTime() >= deadline) {
            return Optional.empty();
        }
        PowerGraph graph = PowerGraph.fromSnapshot(input.handle().ship(), input.snapshot());
        for (PowerNodeId id : breakers) {
            var node = graph.node(id);
            if (node.isEmpty() || !node.orElseThrow().conducting()
                    || node.orElseThrow().role() != PowerNodeRole.BREAKER) {
                return Optional.empty();
            }
            for (PowerEdge edge : graph.incidentEdges(id)) {
                PowerNode peer = graph.node(edge.other(id)).orElseThrow();
                if (peer.role() == PowerNodeRole.BREAKER) {
                    return Optional.empty();
                }
                graph.apply(new PowerGraphMutation.SetEdgeEnabled(edge.id(), close));
            }
        }
        ConnectivityEngine engine = new AffectedNetworkEngine();
        engine.attach(graph);
        int remaining = MAX_GRAPH_ENTRIES * 4;
        while (engine.hasPendingWork()) {
            if (remaining <= 0 || System.nanoTime() >= deadline) {
                return Optional.empty();
            }
            int used = engine.pump(Math.min(remaining, 8192));
            if (used <= 0 && engine.hasPendingWork()) {
                return Optional.empty();
            }
            remaining -= used;
        }
        PowerPublishedView view = engine.view();
        if (System.nanoTime() >= deadline || view.dirty() || !view.ownershipValid()) {
            return Optional.empty();
        }
        var availableStorage = close ? input.stored() : Map.<PowerNodeId, Integer>of();
        // A locked battery stays locked in the counterfactual: a tie must not look better only by dropping the lock.
        Set<PowerNetworkId> locks = new HashSet<>();
        for (PowerNodeId battery : input.lockedStorage()) {
            PowerNetworkId grid = view.networkOf().get(battery);
            if (grid != null) {
                locks.add(grid);
            }
        }
        return Optional.of(PowerAllocator.allocate(view, PowerAllocator.index(view), availableStorage, input.ranks(),
                input.extra(), input.attached(), input.ceilings(), locks));
    }

    /** The batteries on locked networks: network ids do not survive a counterfactual merge, nodes do. */
    private static Set<PowerNodeId> lockedStorage(PowerPublishedView view, Set<PowerNetworkId> locks) {
        if (locks.isEmpty()) {
            return Set.of();
        }
        Set<PowerNodeId> batteries = new HashSet<>();
        view.contributions().forEach((node, contribution) -> {
            if (contribution.role() == PowerNodeRole.STORAGE && locks.contains(view.networkOf().get(node))) {
                batteries.add(node);
            }
        });
        return Set.copyOf(batteries);
    }

    /** Tests: waits, bounded, for an evaluation in flight so a tick loop needs no sleeps. */
    void awaitEvaluation() {
        CompletableFuture<Answer> running = worker;
        if (running == null) {
            return;
        }
        try {
            running.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) {
            // collect() reports a failed evaluation; a slow one is retried by the next tick.
        }
    }

    private static int deficits(PowerAllocationView view) {
        return (int) (view.consumers().values().stream().filter(s -> s.fraction() < 1).count()
                + view.attached().values().stream().filter(s -> s.fraction() < 1).count());
    }

    private static boolean sameDemand(PowerAllocationView before, PowerAllocationView after) {
        return sameDemand(before.consumers(), after.consumers()) && sameDemand(before.attached(), after.attached());
    }

    private static <K> boolean sameDemand(Map<K, PowerConsumerShare> a, Map<K, PowerConsumerShare> b) {
        return a.keySet().equals(b.keySet()) && a.entrySet().stream().allMatch(entry -> {
            PowerConsumerShare next = b.get(entry.getKey());
            return next.demand() == entry.getValue().demand() && next.priority() == entry.getValue().priority();
        });
    }

    private static boolean supplyAtLeast(PowerAllocationView before, PowerAllocationView after) {
        return before.flows().entrySet().stream().allMatch(entry -> {
            var flow = after.flows().get(entry.getKey());
            return flow != null && flow.generation() >= entry.getValue().generation();
        });
    }

    private static boolean preservesAll(PowerAllocationView before, PowerAllocationView after) {
        return after.solvable() && preservesAll(before.consumers(), after.consumers())
                && preservesAll(before.attached(), after.attached());
    }

    private static <K> boolean preservesAll(Map<K, PowerConsumerShare> a, Map<K, PowerConsumerShare> b) {
        return a.entrySet().stream().allMatch(entry -> {
            PowerConsumerShare next = b.get(entry.getKey());
            return next != null && next.served() >= entry.getValue().served()
                    && next.fraction() >= entry.getValue().fraction();
        });
    }

    private record Pair(PowerNetworkId a, PowerNetworkId b) {
    }

    private record RatedTie(EmergencyPowerPlanner.Tie tie, int rating) {
    }

    private record Input(ShipHandle handle, long revision, PowerPublishedView view, PowerAllocationView baseline,
            PowerGraphSnapshot snapshot, Map<PowerNodeId, Integer> stored, Map<PowerNodeId, PowerPriority> ranks,
            Map<PowerNodeId, Integer> extra, List<PowerAttachedLoad> attached, Map<PowerNodeId, Integer> ceilings,
            Set<PowerNodeId> manual, Set<PowerNodeId> autoClosed, boolean recover, Set<PowerNodeId> lockedStorage) {
    }

    private record Answer(PowerNodeId breaker, boolean close, int candidates, Phase phase) {
    }

    private record Pending(Input input, Answer answer) {
    }

    private static final class State {
        private EmergencyPowerMode mode = EmergencyPowerMode.OFF;
        private Phase phase = Phase.DISABLED;
        private final Set<PowerNodeId> manual = new HashSet<>();
        private final Set<PowerNodeId> autoClosed = new HashSet<>();
        private long revision;
        private long version = -1;
        private long next;
        private long stableSince = -1;
        private long validatedTick = -1;
        private long retryAfter;
        private int attempts;
        private int operations;
        private int starved;
        private int networks;
        private int candidates;
        private Pending pending;
    }
}
