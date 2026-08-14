package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Bounded per-ship causal detail with adjacency-independent eviction aggregates.
 *
 * <p>Nothing runs while idle. Appends enforce the per-tick list, per-ship detail and aggregate
 * bounds, and global caps. An evicted fact folds by {@code (kind, system, region)}; a full table
 * folds its weakest key into a residual bucket before admitting a new one.
 */
public final class BoundedCausalJournal {

    private static final AggregateKey RESIDUAL_KEY = new AggregateKey(
            CausalKind.QUEUE_OVERLOAD, InvalidationTopic.COMPONENT_INDEX, Optional.empty(), true);

    private final CausalJournalLimits limits;
    private final Map<ShipKey, Deque<CausalEntry>> detailByShip = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashMap<AggregateKey, CausalAggregate>> aggregateByShip =
            new LinkedHashMap<>();
    private final Map<ShipKey, Long> nextSequence = new LinkedHashMap<>();
    private final Set<ShipKey> resyncRequired = new LinkedHashSet<>();
    private final List<CausalEntry> currentTickEntries = new ArrayList<>();
    private Optional<TickStamp> currentTick = Optional.empty();
    private Optional<ParentContext> parentContext = Optional.empty();
    private long aggregatedDetail;
    private long droppedFacts;

    public BoundedCausalJournal(CausalJournalLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /** Appends one typed fact, inheriting the active same-ship parent context if present. */
    public CausalEntry append(Draft draft) {
        Objects.requireNonNull(draft, "draft");
        long sequence = nextSequence.merge(draft.ship(), 1L, Long::sum);
        OptionalLong parent = parentContext
                .filter(context -> context.ship().equals(draft.ship()))
                .map(context -> OptionalLong.of(context.sequence()))
                .orElse(OptionalLong.empty());
        CausalEntry entry = new CausalEntry(
                draft.ship(),
                draft.tick(),
                sequence,
                parent,
                draft.kind(),
                draft.causeRef(),
                draft.system(),
                draft.region(),
                draft.component(),
                draft.versionBefore(),
                draft.versionAfter(),
                draft.outcome(),
                draft.consumers(),
                draft.severity());
        advanceTick(entry.tick());
        if (currentTickEntries.size() >= limits.perTickAppend()) {
            aggregate(entry);
            aggregatedDetail++;
            if (entry.clientFacing()) {
                resyncRequired.add(entry.ship());
            }
            return entry;
        }
        currentTickEntries.add(entry);
        Deque<CausalEntry> ring = detailByShip.computeIfAbsent(entry.ship(), ignored -> new ArrayDeque<>());
        ring.addLast(entry);
        if (ring.size() > limits.detailPerShip()) {
            aggregate(Objects.requireNonNull(ring.pollFirst(), "evicted detail"));
            aggregatedDetail++;
        }
        enforceGlobalDetail();
        return entry;
    }

    /** Runs a synchronous game-thread mutation with a causal parent for entries it emits. */
    public <T> T withParent(ShipKey ship, long parentSequence, Supplier<T> mutation) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(mutation, "mutation");
        if (parentSequence <= 0L) {
            throw new IllegalArgumentException("parent sequence must be positive");
        }
        Optional<ParentContext> previous = parentContext;
        parentContext = Optional.of(new ParentContext(ship, parentSequence));
        try {
            return mutation.get();
        } finally {
            parentContext = previous;
        }
    }

    /** Newest retained causal chain for a component, returned root first. */
    public List<CausalEntry> explain(ComponentKey component, int limit) {
        Objects.requireNonNull(component, "component");
        if (limit < 1) {
            throw new IllegalArgumentException("explanation limit must be positive");
        }
        CausalEntry newest = null;
        ShipKey newestShip = null;
        for (Map.Entry<ShipKey, Deque<CausalEntry>> shipEntry : detailByShip.entrySet()) {
            for (CausalEntry entry : shipEntry.getValue()) {
                if (entry.component().filter(component::equals).isPresent()
                        && (newest == null
                                || entry.tick().isAfter(newest.tick())
                                || (entry.tick().equals(newest.tick())
                                        && entry.sequence() > newest.sequence()))) {
                    newest = entry;
                    newestShip = shipEntry.getKey();
                }
            }
        }
        return newestShip == null ? List.of() : explain(component, newestShip, limit);
    }

    /** Newest retained chain for a component within one explicit ship-local history. */
    public List<CausalEntry> explain(ComponentKey component, ShipKey ship, int limit) {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(ship, "ship");
        if (limit < 1) {
            throw new IllegalArgumentException("explanation limit must be positive");
        }
        Deque<CausalEntry> shipDetails = detailByShip.get(ship);
        if (shipDetails == null) {
            return List.of();
        }
        for (Map.Entry<ShipKey, Deque<CausalEntry>> shipEntry :
                List.of(Map.entry(ship, shipDetails))) {
            List<CausalEntry> entries = new ArrayList<>(shipEntry.getValue());
            CausalEntry current = null;
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (entries.get(i).component().filter(component::equals).isPresent()) {
                    current = entries.get(i);
                    break;
                }
            }
            if (current == null) {
                continue;
            }
            Map<Long, CausalEntry> bySequence = new LinkedHashMap<>();
            for (CausalEntry entry : entries) {
                bySequence.put(entry.sequence(), entry);
            }
            List<CausalEntry> reversed = new ArrayList<>();
            while (current != null && reversed.size() < limit) {
                reversed.add(current);
                current = current.parentSequence().isPresent()
                        ? bySequence.get(current.parentSequence().getAsLong())
                        : null;
            }
            Collections.reverse(reversed);
            return List.copyOf(reversed);
        }
        return List.of();
    }

    public List<CausalEntry> details(ShipKey ship) {
        Deque<CausalEntry> entries = detailByShip.get(Objects.requireNonNull(ship, "ship"));
        return entries == null ? List.of() : List.copyOf(entries);
    }

    public List<CausalAggregate> aggregates(ShipKey ship) {
        Map<AggregateKey, CausalAggregate> entries =
                aggregateByShip.get(Objects.requireNonNull(ship, "ship"));
        return entries == null ? List.of() : List.copyOf(entries.values());
    }

    public List<CausalEntry> currentTickEntries() {
        return List.copyOf(currentTickEntries);
    }

    public Set<ShipKey> resyncRequired() {
        return Set.copyOf(resyncRequired);
    }

    public void clearResyncRequired(ShipKey ship) {
        resyncRequired.remove(Objects.requireNonNull(ship, "ship"));
    }

    /** Removes every retained fact and sequence counter for a retired ship. */
    public void releaseShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        detailByShip.remove(ship);
        aggregateByShip.remove(ship);
        nextSequence.remove(ship);
        resyncRequired.remove(ship);
        currentTickEntries.removeIf(entry -> entry.ship().equals(ship));
    }

    public int detailCount() {
        return detailByShip.values().stream().mapToInt(Deque::size).sum();
    }

    public int aggregateCount() {
        return aggregateByShip.values().stream().mapToInt(Map::size).sum();
    }

    public long aggregatedDetail() {
        return aggregatedDetail;
    }

    public long droppedFacts() {
        return droppedFacts;
    }

    private void advanceTick(TickStamp tick) {
        if (currentTick.isEmpty()) {
            currentTick = Optional.of(tick);
            return;
        }
        TickStamp previous = currentTick.orElseThrow();
        if (tick.tick() < previous.tick()) {
            throw new IllegalArgumentException("causal ticks must be appended in nondecreasing order");
        }
        if (tick.isAfter(previous)) {
            currentTick = Optional.of(tick);
            currentTickEntries.clear();
        }
    }

    private void enforceGlobalDetail() {
        while (detailCount() > limits.globalDetail()) {
            Map.Entry<ShipKey, Deque<CausalEntry>> widest = detailByShip.entrySet().stream()
                    .filter(entry -> !entry.getValue().isEmpty())
                    .max(Comparator.<Map.Entry<ShipKey, Deque<CausalEntry>>>comparingInt(
                                    entry -> entry.getValue().size())
                            .thenComparingLong(entry -> -entry.getKey().value()))
                    .orElseThrow();
            aggregate(Objects.requireNonNull(widest.getValue().pollFirst(), "global detail eviction"));
            aggregatedDetail++;
            if (widest.getValue().isEmpty()) {
                detailByShip.remove(widest.getKey());
            }
        }
    }

    private void aggregate(CausalEntry entry) {
        AggregateKey key = new AggregateKey(entry.kind(), entry.system(), entry.region(), false);
        LinkedHashMap<AggregateKey, CausalAggregate> table = aggregateByShip.get(entry.ship());
        CausalAggregate existing = table == null ? null : table.get(key);
        if (existing != null) {
            table.put(key, merge(existing, from(entry, false)));
            return;
        }
        if (!ensurePerShipAggregateSlot(entry.ship()) || !ensureGlobalAggregateSlot()) {
            droppedFacts++;
            return;
        }
        table = aggregateByShip.computeIfAbsent(entry.ship(), ignored -> new LinkedHashMap<>());
        table.put(key, from(entry, false));
    }

    private boolean ensurePerShipAggregateSlot(ShipKey ship) {
        while (aggregateByShip.getOrDefault(ship, new LinkedHashMap<>()).size()
                >= limits.aggregatePerShip()) {
            if (!foldWeakest(ship)) {
                return false;
            }
        }
        return true;
    }

    private boolean ensureGlobalAggregateSlot() {
        int guard = 0;
        while (aggregateCount() >= limits.globalAggregate()) {
            Optional<ShipKey> widest = aggregateByShip.entrySet().stream()
                    .filter(entry -> entry.getValue().keySet().stream().anyMatch(key -> !key.residual()))
                    .max(Comparator.<Map.Entry<ShipKey, LinkedHashMap<AggregateKey, CausalAggregate>>>
                                    comparingInt(entry -> entry.getValue().size())
                            .thenComparingLong(entry -> -entry.getKey().value()))
                    .map(Map.Entry::getKey);
            if (widest.isEmpty() || !foldWeakest(widest.orElseThrow())) {
                return false;
            }
            if (++guard > limits.globalAggregate() * 2) {
                throw new IllegalStateException("aggregate cap enforcement did not converge");
            }
        }
        return true;
    }

    /** Returns true when a fact was folded; the table size may stay equal while residual is minted. */
    private boolean foldWeakest(ShipKey ship) {
        LinkedHashMap<AggregateKey, CausalAggregate> table = aggregateByShip.get(ship);
        if (table == null) {
            return false;
        }
        Optional<Map.Entry<AggregateKey, CausalAggregate>> weakest = table.entrySet().stream()
                .filter(entry -> !entry.getKey().residual())
                .min(Comparator.<Map.Entry<AggregateKey, CausalAggregate>>comparingLong(
                                entry -> entry.getValue().count())
                        .thenComparingLong(entry -> entry.getValue().lastTick().tick()));
        if (weakest.isEmpty()) {
            return false;
        }
        CausalAggregate folded = table.remove(weakest.orElseThrow().getKey());
        CausalAggregate residual = table.get(RESIDUAL_KEY);
        table.put(RESIDUAL_KEY, residual == null ? asResidual(folded) : merge(residual, asResidual(folded)));
        return true;
    }

    private static CausalAggregate from(CausalEntry entry, boolean residual) {
        return new CausalAggregate(
                entry.ship(),
                entry.kind(),
                entry.system(),
                entry.region(),
                1L,
                entry.tick(),
                entry.tick(),
                entry.severity(),
                residual);
    }

    private static CausalAggregate asResidual(CausalAggregate aggregate) {
        return new CausalAggregate(
                aggregate.ship(),
                CausalKind.QUEUE_OVERLOAD,
                InvalidationTopic.COMPONENT_INDEX,
                Optional.empty(),
                aggregate.count(),
                aggregate.firstTick(),
                aggregate.lastTick(),
                aggregate.worstSeverity(),
                true);
    }

    private static CausalAggregate merge(CausalAggregate left, CausalAggregate right) {
        return new CausalAggregate(
                left.ship(),
                left.kind(),
                left.system(),
                left.region(),
                Math.addExact(left.count(), right.count()),
                left.firstTick().tick() <= right.firstTick().tick() ? left.firstTick() : right.firstTick(),
                left.lastTick().tick() >= right.lastTick().tick() ? left.lastTick() : right.lastTick(),
                left.worstSeverity().ordinal() >= right.worstSeverity().ordinal()
                        ? left.worstSeverity()
                        : right.worstSeverity(),
                left.residual());
    }

    /** Journal input before the journal assigns sequence and parent. */
    public record Draft(
            ShipKey ship,
            TickStamp tick,
            CausalKind kind,
            String causeRef,
            InvalidationTopic system,
            Optional<BlockRegion> region,
            Optional<ComponentKey> component,
            long versionBefore,
            long versionAfter,
            CausalOutcome outcome,
            Set<CausalConsumer> consumers,
            CausalSeverity severity) {

        public Draft {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(causeRef, "causeRef");
            Objects.requireNonNull(system, "system");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(component, "component");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(consumers, "consumers");
            Objects.requireNonNull(severity, "severity");
            consumers = Set.copyOf(consumers);
        }
    }

    private record AggregateKey(
            CausalKind kind,
            InvalidationTopic system,
            Optional<BlockRegion> region,
            boolean residual) {
    }

    private record ParentContext(ShipKey ship, long sequence) {
    }
}
