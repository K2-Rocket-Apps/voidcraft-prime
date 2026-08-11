package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The causal journal from ADR-0002, Decision D6.
 *
 * <p>Every material state change records what caused it, which ship, region and
 * system it touched, the aggregate versions before and after, and which
 * consumers may read it. It is not a replay log.</p>
 *
 * <p>Revision 2 rewrote retention. In revision 1 an evicted entry was merged
 * only if its immediate neighbour happened to share a key, so an alternating
 * sequence destroyed facts outright while still incrementing a counter named
 * "coalesced" — the counter the scenario asserted on. All three reviews found
 * it. Retention is now: a per-ship detail ring, plus a bounded per-ship
 * aggregate table keyed by (causeKind, system, region) that absorbs every
 * evicted entry regardless of adjacency, plus a global entry cap. A fact is only
 * ever lost if the aggregate table itself overflows, and that increments a
 * separate {@code droppedFacts} counter which the scenarios assert is zero.</p>
 */
public final class CausalJournal {

    public enum Consumer {
        PRESENTATION,
        TASK,
        ALERT,
        DIAGNOSTIC,
        TEST
    }

    public enum Severity {
        INFO,
        WARNING,
        CRITICAL
    }

    public record Entry(long shipId,
                        long tick,
                        long sequence,
                        long parentSequence,
                        String causeKind,
                        String causeRef,
                        String system,
                        String region,
                        Map<String, Long> versionsBefore,
                        Map<String, Long> versionsAfter,
                        String outcome,
                        Set<Consumer> consumers,
                        Severity severity) {
    }

    /** What an evicted detail entry collapses into: the fact, not the detail. */
    public record Aggregate(String causeKind,
                            String system,
                            String region,
                            long count,
                            long firstTick,
                            long lastTick,
                            Severity worstSeverity) {
    }

    // No real aggregate key can collide with this: every real key is built as
    // causeKind|system|region and therefore contains two pipe separators,
    // which "residual" does not. (An earlier revision embedded a NUL byte
    // here for the same purpose, which made the source file binary to git
    // and file(1) - hostile to the reviewability this harness exists for.)
    private static final String RESIDUAL_KEY = "residual";

    private final int perShipDetailCapacity;
    private final int perShipAggregateCapacity;
    private final int globalDetailCapacity;
    private final int globalAggregateCapacity;

    private final Map<Long, Deque<Entry>> detail = new TreeMap<>();
    private final Map<Long, Map<String, Aggregate>> aggregates = new TreeMap<>();
    private final Map<Long, Long> nextSequence = new TreeMap<>();
    private final BoundedQueue<Entry> appendedThisTick;
    private final Set<Long> clientFacingDroppedThisTick = new TreeSet<>();
    private long appendedThisTickFor = -1L;
    private long retainedDetail;
    private long totalAggregates;
    private long aggregatedFacts;
    private long residualFolds;
    private long droppedFacts;
    private long clientFacingTickDrops;

    public CausalJournal(int perShipDetailCapacity,
                         int perShipAggregateCapacity,
                         int globalDetailCapacity,
                         int globalAggregateCapacity,
                         int perTickAppendCapacity) {
        if (perShipDetailCapacity <= 0 || perShipAggregateCapacity <= 0 || globalDetailCapacity <= 0
                || globalAggregateCapacity <= 0 || perTickAppendCapacity <= 0) {
            throw new SpecViolation("causal journal retention must be bounded and positive in every dimension");
        }
        if (perShipAggregateCapacity < 2) {
            throw new SpecViolation("a per-ship aggregate table needs room for at least one key and the "
                    + "residual bucket, or no fact can survive eviction");
        }
        this.perShipDetailCapacity = perShipDetailCapacity;
        this.perShipAggregateCapacity = perShipAggregateCapacity;
        this.globalDetailCapacity = globalDetailCapacity;
        this.globalAggregateCapacity = globalAggregateCapacity;
        this.appendedThisTick = new BoundedQueue<>("journal-tick-appends", perTickAppendCapacity,
                BoundedQueue.Overflow.DROP_OLDEST, null);
        // DROP_OLDEST is permitted for diagnostics but not for client-facing
        // consumers: an entry that P9 never sees produces no presentation, task,
        // or alert on any client, with the server's journal still saying it
        // happened. The affected ship is recorded so P9 can flag its observers
        // for resync instead of leaving them silently stale.
        this.appendedThisTick.onSuperseded(entry -> {
            if (isClientFacing(entry)) {
                clientFacingDroppedThisTick.add(entry.shipId());
                clientFacingTickDrops++;
            }
        });
    }

    private static boolean isClientFacing(Entry entry) {
        return entry.consumers().contains(Consumer.PRESENTATION)
                || entry.consumers().contains(Consumer.TASK)
                || entry.consumers().contains(Consumer.ALERT);
    }

    public Entry append(TickEngine engine,
                        long shipId,
                        long parentSequence,
                        String causeKind,
                        String causeRef,
                        String system,
                        String region,
                        Map<String, Long> versionsBefore,
                        Map<String, Long> versionsAfter,
                        String outcome,
                        Set<Consumer> consumers,
                        Severity severity) {
        if (engine.phase() == null || !engine.phase().allowsJournalAppend()) {
            throw new SpecViolation("causal journal append attempted in " + engine.phase()
                    + "; the replication and persistence phases read the journal, they do not write it");
        }
        if (appendedThisTickFor != engine.tick()) {
            appendedThisTick.drain();
            clientFacingDroppedThisTick.clear();
            appendedThisTickFor = engine.tick();
        }
        long sequence = nextSequence.merge(shipId, 1L, Long::sum);
        Entry entry = new Entry(shipId, engine.tick(), sequence, parentSequence, causeKind, causeRef,
                system, region, Map.copyOf(versionsBefore), Map.copyOf(versionsAfter), outcome,
                Set.copyOf(consumers), severity);
        detail.computeIfAbsent(shipId, id -> new ArrayDeque<>()).addLast(entry);
        retainedDetail++;
        appendedThisTick.offer(entry);
        engine.record("JOURNAL", "ship=" + shipId + " seq=" + sequence + " parent=" + parentSequence
                + " cause=" + causeKind + "/" + causeRef + " system=" + system + " region=" + region
                + " outcome=" + outcome + " severity=" + severity);
        enforceRetention(engine, shipId);
        return entry;
    }

    private void enforceRetention(TickEngine engine, long shipId) {
        Deque<Entry> ring = detail.get(shipId);
        while (ring.size() > perShipDetailCapacity) {
            evictOldest(engine, shipId, ring);
        }
        while (retainedDetail > globalDetailCapacity) {
            long widest = -1L;
            int widestSize = -1;
            for (Map.Entry<Long, Deque<Entry>> candidate : detail.entrySet()) {
                if (candidate.getValue().size() > widestSize) {
                    widestSize = candidate.getValue().size();
                    widest = candidate.getKey();
                }
            }
            if (widest < 0 || widestSize <= 0) {
                break;
            }
            evictOldest(engine, widest, detail.get(widest));
        }
    }

    /**
     * Moves the oldest detail entry into the aggregate table. The aggregate is
     * keyed independently of what happened to be next to it in the ring, so a
     * root cause cannot be erased just because the following entry belonged to a
     * different system.
     */
    private void evictOldest(TickEngine engine, long shipId, Deque<Entry> ring) {
        Entry oldest = ring.removeFirst();
        retainedDetail--;
        Map<String, Aggregate> table = aggregates.computeIfAbsent(shipId, id -> new LinkedHashMap<>());
        String key = oldest.causeKind() + "|" + oldest.system() + "|" + oldest.region();
        Aggregate existing = table.get(key);
        if (existing != null) {
            table.put(key, new Aggregate(existing.causeKind(), existing.system(), existing.region(),
                    existing.count() + 1,
                    Math.min(existing.firstTick(), oldest.tick()),
                    Math.max(existing.lastTick(), oldest.tick()),
                    worst(existing.worstSeverity(), oldest.severity())));
            aggregatedFacts++;
            engine.record("JOURNAL_AGGREGATED", "ship=" + shipId + " key=" + key
                    + " count=" + (existing.count() + 1));
            return;
        }
        // The table may be full. Revision 2 dropped the fact here, which meant the
        // first keys a ship ever produced held their slots forever. Revision 3
        // evicted into a residual bucket but inserted regardless of whether the
        // eviction succeeded, so neither cap actually held. Revision 4 requires a
        // slot before inserting, and folds the incoming fact into the residual
        // when no slot can be made.
        if (needsSlot(table) && !makeRoom(engine, shipId, table)) {
            foldIntoResidual(engine, shipId, table, oldest.severity(), oldest.tick(), 1L);
            return;
        }
        table.put(key, new Aggregate(oldest.causeKind(), oldest.system(), oldest.region(), 1,
                oldest.tick(), oldest.tick(), oldest.severity()));
        totalAggregates++;
        aggregatedFacts++;
        engine.record("JOURNAL_AGGREGATED", "ship=" + shipId + " key=" + key + " count=1");
    }

    private boolean needsSlot(Map<String, Aggregate> table) {
        return table.size() >= perShipAggregateCapacity || totalAggregates >= globalAggregateCapacity;
    }

    /**
     * Frees exactly one aggregate slot, or reports that it could not. When this
     * ship's own table is full it folds that ship's weakest aggregate; when the
     * binding constraint is the global cap it folds the weakest aggregate of the
     * widest table anywhere, mirroring how the detail cap already works.
     */
    private boolean makeRoom(TickEngine engine, long shipId, Map<String, Aggregate> table) {
        if (table.size() >= perShipAggregateCapacity && foldWeakest(engine, shipId, table)) {
            return !needsSlot(table);
        }
        while (totalAggregates >= globalAggregateCapacity) {
            long widest = -1L;
            int widestSize = 0;
            for (Map.Entry<Long, Map<String, Aggregate>> candidate : aggregates.entrySet()) {
                if (candidate.getValue().size() > widestSize) {
                    widestSize = candidate.getValue().size();
                    widest = candidate.getKey();
                }
            }
            if (widest < 0 || !foldWeakest(engine, widest, aggregates.get(widest))) {
                return false;
            }
        }
        return !needsSlot(table);
    }

    /**
     * Folds the least informative aggregate — lowest count, then oldest last
     * tick — into that ship's residual bucket. The key is lost; the count, the
     * span, and the worst severity are not, so "something else also happened,
     * this many times, up to here" remains answerable.
     */
    private boolean foldWeakest(TickEngine engine, long shipId, Map<String, Aggregate> table) {
        String weakestKey = null;
        Aggregate weakest = null;
        for (Map.Entry<String, Aggregate> candidate : table.entrySet()) {
            if (RESIDUAL_KEY.equals(candidate.getKey())) {
                continue;
            }
            Aggregate value = candidate.getValue();
            if (weakest == null || value.count() < weakest.count()
                    || (value.count() == weakest.count() && value.lastTick() < weakest.lastTick())) {
                weakest = value;
                weakestKey = candidate.getKey();
            }
        }
        if (weakest == null) {
            return false;
        }
        table.remove(weakestKey);
        totalAggregates--;
        foldIntoResidual(engine, shipId, table, weakest.worstSeverity(), weakest.firstTick(),
                weakest.count(), weakest.lastTick());
        engine.record("JOURNAL_AGGREGATE_FOLDED", "ship=" + shipId + " key=" + weakestKey
                + " count=" + weakest.count() + " into=residual");
        return true;
    }

    private void foldIntoResidual(TickEngine engine, long shipId, Map<String, Aggregate> table,
                                  Severity severity, long tick, long count) {
        foldIntoResidual(engine, shipId, table, severity, tick, count, tick);
    }

    private void foldIntoResidual(TickEngine engine, long shipId, Map<String, Aggregate> table,
                                  Severity severity, long firstTick, long count, long lastTick) {
        Aggregate residual = table.get(RESIDUAL_KEY);
        if (residual == null) {
            // The residual bucket needs a slot of its own. If there is none, the
            // fact is genuinely lost and is counted as such.
            if (needsSlot(table)) {
                droppedFacts++;
                engine.record("JOURNAL_FACT_DROPPED", "ship=" + shipId + " reason=no-residual-slot");
                return;
            }
            table.put(RESIDUAL_KEY, new Aggregate("other", "other", "other", count,
                    firstTick, lastTick, severity));
            totalAggregates++;
        } else {
            table.put(RESIDUAL_KEY, new Aggregate("other", "other", "other",
                    residual.count() + count,
                    Math.min(residual.firstTick(), firstTick),
                    Math.max(residual.lastTick(), lastTick),
                    worst(residual.worstSeverity(), severity)));
        }
        residualFolds++;
    }

    private static Severity worst(Severity left, Severity right) {
        return left.ordinal() >= right.ordinal() ? left : right;
    }

    /**
     * Entries appended during the current tick. Revision 1 scanned every ship's
     * ring to find them, which is work proportional to total retained history on
     * every tick.
     */
    public List<Entry> entriesForTick(TickEngine engine, long tick) {
        engine.requirePhase("reading the journal for replication", Phase.P9_DERIVE_REPLICATION,
                Phase.P10_PERSIST_AND_PUBLISH);
        if (appendedThisTickFor != tick) {
            return List.of();
        }
        return appendedThisTick.view();
    }

    /**
     * Ships that lost a client-facing entry to the per-tick append bound this
     * tick. P9 flags their observers for resync; a diagnostic-only drop flags
     * nothing.
     */
    public Set<Long> clientFacingDroppedShips(TickEngine engine, long tick) {
        engine.requirePhase("reading the tick's dropped-entry ships", Phase.P9_DERIVE_REPLICATION,
                Phase.P10_PERSIST_AND_PUBLISH);
        if (appendedThisTickFor != tick) {
            return Set.of();
        }
        return Set.copyOf(clientFacingDroppedThisTick);
    }

    /** Client-facing entries lost to the per-tick append bound, ever. */
    public long clientFacingTickDrops() {
        return clientFacingTickDrops;
    }

    public List<Entry> entriesForShip(long shipId) {
        Deque<Entry> ring = detail.get(shipId);
        return ring == null ? List.of() : List.copyOf(ring);
    }

    public List<Aggregate> aggregatesForShip(long shipId) {
        Map<String, Aggregate> table = aggregates.get(shipId);
        return table == null ? List.of() : List.copyOf(table.values());
    }

    /** Walks the parent chain so a failure can be explained backwards to its cause. */
    public List<Entry> explain(long shipId, long sequence) {
        Map<Long, Entry> bySequence = new LinkedHashMap<>();
        for (Entry entry : entriesForShip(shipId)) {
            bySequence.put(entry.sequence(), entry);
        }
        List<Entry> chain = new ArrayList<>();
        Entry cursor = bySequence.get(sequence);
        int guard = 0;
        while (cursor != null && guard++ < 64) {
            chain.add(cursor);
            cursor = cursor.parentSequence() <= 0 ? null : bySequence.get(cursor.parentSequence());
        }
        return List.copyOf(chain);
    }

    public int retainedCount(long shipId) {
        Deque<Entry> ring = detail.get(shipId);
        return ring == null ? 0 : ring.size();
    }

    public long retainedDetail() {
        return retainedDetail;
    }

    public int perShipDetailCapacity() {
        return perShipDetailCapacity;
    }

    public int globalDetailCapacity() {
        return globalDetailCapacity;
    }

    public long aggregatedFacts() {
        return aggregatedFacts;
    }

    /** Aggregates folded into a per-ship residual bucket because a table was full. */
    public long residualFolds() {
        return residualFolds;
    }

    public long totalAggregates() {
        return totalAggregates;
    }

    public int globalAggregateCapacity() {
        return globalAggregateCapacity;
    }

    /** Facts lost entirely. Scenarios assert this stays zero. */
    public long droppedFacts() {
        return droppedFacts;
    }

    /** Releases every trace of a ship after its state is durably persisted. */
    public void release(TickEngine engine, long shipId) {
        engine.requirePhase("releasing a ship journal", Phase.P10_PERSIST_AND_PUBLISH);
        Deque<Entry> removed = detail.remove(shipId);
        retainedDetail -= removed == null ? 0 : removed.size();
        Map<String, Aggregate> table = aggregates.remove(shipId);
        totalAggregates -= table == null ? 0 : table.size();
        nextSequence.remove(shipId);
        engine.record("JOURNAL_RELEASED", "ship=" + shipId + " entries=" + (removed == null ? 0 : removed.size()));
    }

    public int trackedShips() {
        return detail.size();
    }

    public String metrics() {
        return "retainedDetail=" + retainedDetail + "/" + globalDetailCapacity
                + " aggregates=" + totalAggregates + "/" + globalAggregateCapacity
                + " perShipDetailCapacity=" + perShipDetailCapacity
                + " trackedShips=" + detail.size()
                + " aggregatedFacts=" + aggregatedFacts
                + " residualFolds=" + residualFolds
                + " droppedFacts=" + droppedFacts;
    }
}
