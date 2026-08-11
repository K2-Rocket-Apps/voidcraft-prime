package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Per-observer replication derivation from ADR-0002, Decisions D2 phase P9 and
 * D6.
 *
 * <p>Payloads are built from committed state and from journal entries of the
 * current tick only. Each field must be named in the observer's entitlement set,
 * so a projection cannot serialise a truth field.</p>
 *
 * <p>Revision 2 fixed three review findings. Each observer now has one bounded
 * queue per stream class instead of one shared queue, so a causal event can no
 * longer be coalesced away by the next tick's durable delta. The resync buffer
 * is bounded and overflow abandons and restarts the baseline instead of growing
 * without limit. And derivation consumes the tick's dirty aggregate set rather
 * than rebuilding every observer's payload from a full copy of the world.</p>
 *
 * <p>Revision 6 enforces the configured observer cardinality before allocating
 * any of the observer's six outbound queues. The live sweep derives both its
 * outer and nested outbound maxima from that same admission limit.</p>
 */
public final class ReplicationBuilder {

    public enum StreamClass {
        LIFECYCLE_SNAPSHOT,
        DURABLE_DELTA,
        HIGH_RATE_PRESENTATION,
        CAUSAL_EVENT,
        TOPOLOGY_SUMMARY,
        SENSOR_KNOWLEDGE
    }

    public record Observer(long id, long shipId, String station, Set<String> entitledFields) {
    }

    public record Payload(long observerId,
                          StreamClass streamClass,
                          String stream,
                          Map<String, Long> fields,
                          List<Long> journalSequences,
                          Map<String, Long> stateVersions) {
    }

    private static final Map<StreamClass, BoundedQueue.Overflow> POLICY = new EnumMap<>(StreamClass.class);

    static {
        POLICY.put(StreamClass.LIFECYCLE_SNAPSHOT, BoundedQueue.Overflow.REJECT_NEW);
        POLICY.put(StreamClass.DURABLE_DELTA, BoundedQueue.Overflow.COALESCE);
        POLICY.put(StreamClass.HIGH_RATE_PRESENTATION, BoundedQueue.Overflow.DROP_OLDEST);
        POLICY.put(StreamClass.CAUSAL_EVENT, BoundedQueue.Overflow.REJECT_NEW);
        POLICY.put(StreamClass.TOPOLOGY_SUMMARY, BoundedQueue.Overflow.COALESCE);
        POLICY.put(StreamClass.SENSOR_KNOWLEDGE, BoundedQueue.Overflow.COALESCE);
    }

    private final Map<Long, Observer> observers = new TreeMap<>();
    private final Map<Long, Map<StreamClass, BoundedQueue<Payload>>> outbound = new TreeMap<>();
    private final Map<Long, BoundedQueue<Payload>> resyncBuffer = new TreeMap<>();
    private final Set<Long> snapshotInProgress = new LinkedHashSet<>();
    private final Set<Long> resyncRequired = new LinkedHashSet<>();
    private final int outboundCapacity;
    private final int resyncBufferCapacity;
    private final int replayBudgetPerTick;
    private final int maxObservers;
    private long hiddenFieldAttempts;
    private long causalEventsRefused;
    private long resyncRestarts;
    private long payloadsSkippedAsUnchanged;

    public ReplicationBuilder(int outboundCapacity, int resyncBufferCapacity, int replayBudgetPerTick,
                              int maxObservers) {
        if (outboundCapacity <= 0 || resyncBufferCapacity <= 0 || replayBudgetPerTick <= 0 || maxObservers <= 0) {
            throw new SpecViolation("replication capacities and replay budget must be bounded and positive");
        }
        this.outboundCapacity = outboundCapacity;
        this.resyncBufferCapacity = resyncBufferCapacity;
        this.replayBudgetPerTick = replayBudgetPerTick;
        this.maxObservers = maxObservers;
    }

    public boolean subscribe(TickEngine engine, Observer observer) {
        if (!observers.containsKey(observer.id()) && observers.size() >= maxObservers) {
            engine.record("OBSERVER_SUBSCRIPTION_REFUSED", "observer=" + observer.id()
                    + " reason=observer-limit capacity=" + maxObservers);
            return false;
        }
        observers.put(observer.id(), observer);
        Map<StreamClass, BoundedQueue<Payload>> queues = new EnumMap<>(StreamClass.class);
        for (StreamClass streamClass : StreamClass.values()) {
            BoundedQueue.Overflow policy = POLICY.get(streamClass);
            queues.put(streamClass, new BoundedQueue<Payload>(
                    "outbound:" + observer.id() + ":" + streamClass, outboundCapacity, policy,
                    policy == BoundedQueue.Overflow.COALESCE ? Payload::stream : null));
        }
        outbound.put(observer.id(), queues);
        engine.record("OBSERVER_SUBSCRIBED", "observer=" + observer.id() + " ship=" + observer.shipId()
                + " station=" + observer.station());
        return true;
    }

    public void disconnect(TickEngine engine, long observerId) {
        Observer removed = observers.remove(observerId);
        Map<StreamClass, BoundedQueue<Payload>> queues = outbound.remove(observerId);
        int discarded = 0;
        if (queues != null) {
            for (BoundedQueue<Payload> queue : queues.values()) {
                discarded += queue.drain().size();
            }
        }
        BoundedQueue<Payload> buffer = resyncBuffer.remove(observerId);
        if (buffer != null) {
            discarded += buffer.drain().size();
        }
        snapshotInProgress.remove(observerId);
        resyncRequired.remove(observerId);
        engine.record("OBSERVER_DISCONNECTED", "observer=" + observerId
                + " droppedQueued=" + discarded + " known=" + (removed != null));
    }

    public boolean isSubscribed(long observerId) {
        return observers.containsKey(observerId);
    }

    /** Begins a chunked baseline snapshot; deltas that arrive meanwhile are buffered. */
    /**
     * Begins a resync baseline for an observer that is <em>already subscribed</em>.
     *
     * <p>Revision 6 allocated a resync queue for whatever id it was handed. That
     * made the admission cap on {@link #subscribe} decorative: a caller could
     * skip subscription entirely and grow {@code resyncBuffer} and
     * {@code snapshotInProgress} without bound, which is the same
     * allocate-then-notice failure the cap was added to close (review J, J-02).
     * Membership is the bound here — an observer that is not subscribed has no
     * stream to resynchronise.</p>
     */
    public boolean beginSnapshot(TickEngine engine, long observerId) {
        if (!observers.containsKey(observerId)) {
            engine.record("RESYNC_SNAPSHOT_REFUSED", "observer=" + observerId
                    + " reason=not-subscribed");
            return false;
        }
        snapshotInProgress.add(observerId);
        resyncRequired.remove(observerId);
        resyncBuffer.put(observerId, new BoundedQueue<>("resync:" + observerId, resyncBufferCapacity,
                BoundedQueue.Overflow.REJECT_NEW, null));
        engine.record("RESYNC_SNAPSHOT_BEGIN", "observer=" + observerId
                + " bufferCapacity=" + resyncBufferCapacity);
        return true;
    }

    /**
     * Replays buffered deltas within a per-tick budget. Returns the number
     * replayed; a caller keeps calling until {@link #snapshotComplete(long)}
     * reports the buffer is empty.
     *
     * <p>The observer stays in the replaying state until the buffer has fully
     * drained. Revision 4 marked it live on the first call, so a delta produced
     * while older deltas were still replaying was enqueued directly and the
     * older buffered delta then coalesced over it — the outbound queue ended
     * newest-behind-oldest, which is a rewind on the client. While replaying,
     * a freshly derived delta joins the back of the buffer, so delivery order
     * is the derivation order.</p>
     */
    public int completeSnapshot(TickEngine engine, long observerId) {
        BoundedQueue<Payload> buffer = resyncBuffer.get(observerId);
        if (buffer == null) {
            return 0;
        }
        int replayed = 0;
        while (replayed < replayBudgetPerTick) {
            Payload payload = buffer.poll();
            if (payload == null) {
                break;
            }
            enqueue(engine, payload);
            replayed++;
        }
        if (buffer.isEmpty()) {
            resyncBuffer.remove(observerId);
            snapshotInProgress.remove(observerId);
        }
        engine.record("RESYNC_SNAPSHOT_REPLAY", "observer=" + observerId + " replayed=" + replayed
                + " remaining=" + buffer.size());
        return replayed;
    }

    public boolean snapshotComplete(long observerId) {
        return !snapshotInProgress.contains(observerId) && !resyncBuffer.containsKey(observerId);
    }

    public boolean resyncRequired(long observerId) {
        return resyncRequired.contains(observerId);
    }

    /**
     * Flags every observer of a ship for resync because a client-facing causal
     * entry was lost before derivation could see it. The observers' views are
     * stale in a way no delta will ever correct, so they must resync rather than
     * be left believing nothing happened.
     */
    public void flagResyncForShip(TickEngine engine, long shipId) {
        for (Observer observer : observers.values()) {
            if (observer.shipId() == shipId && resyncRequired.add(observer.id())) {
                engine.record("CAUSAL_TICK_OVERFLOW_RESYNC", "observer=" + observer.id()
                        + " ship=" + shipId + " action=request-resync");
            }
        }
    }

    /**
     * Builds payloads for observers whose ship changed this tick or who have
     * causal events waiting. An unchanged observer costs a set lookup, not a
     * rebuilt payload.
     */
    public List<Payload> derive(TickEngine engine,
                                AuthoritativeState state,
                                Set<String> dirtyAggregates,
                                List<CausalJournal.Entry> tickEntries) {
        engine.requirePhase("deriving replication", Phase.P9_DERIVE_REPLICATION);
        Map<Long, List<Long>> presentationByShip = new LinkedHashMap<>();
        for (CausalJournal.Entry entry : tickEntries) {
            if (entry.consumers().contains(CausalJournal.Consumer.PRESENTATION)) {
                presentationByShip.computeIfAbsent(entry.shipId(), id -> new ArrayList<>())
                        .add(entry.sequence());
            }
        }

        List<Payload> produced = new ArrayList<>();
        for (Observer observer : observers.values()) {
            String aggregate = "ship:" + observer.shipId();
            boolean stateChanged = dirtyAggregates.contains(aggregate)
                    || dirtyAggregates.contains("hull:" + observer.shipId());
            List<Long> sequences = presentationByShip.getOrDefault(observer.shipId(), List.of());
            if (!stateChanged && sequences.isEmpty()) {
                payloadsSkippedAsUnchanged++;
                continue;
            }

            if (stateChanged) {
                produced.add(emit(engine, observer, state, StreamClass.DURABLE_DELTA, List.of()));
            }
            if (!sequences.isEmpty()) {
                produced.add(emit(engine, observer, state, StreamClass.CAUSAL_EVENT, sequences));
            }
        }
        return List.copyOf(produced);
    }

    private Payload emit(TickEngine engine,
                         Observer observer,
                         AuthoritativeState state,
                         StreamClass streamClass,
                         List<Long> sequences) {
        Map<String, Long> fields = new LinkedHashMap<>();
        String aggregate = "ship:" + observer.shipId();
        String structural = "hull:" + observer.shipId();
        // Entitled fields are projected from both the system and the structural
        // aggregate. Revision 2 marked an observer changed when the structural
        // aggregate moved but only ever read the system one, so a structural
        // value could never actually reach a client.
        for (String field : observer.entitledFields()) {
            long value = state.committedRead(engine, aggregate, field, Long.MIN_VALUE);
            if (value == Long.MIN_VALUE) {
                value = state.committedRead(engine, structural, field, Long.MIN_VALUE);
            }
            if (value != Long.MIN_VALUE) {
                fields.put(field, value);
            }
        }
        Map<String, Long> versions = Map.of(aggregate, state.version(aggregate),
                structural, state.version(structural));
        Payload payload = new Payload(observer.id(), streamClass,
                aggregate + ":" + observer.station() + ":" + streamClass,
                Map.copyOf(fields), List.copyOf(sequences), versions);
        assertNoHiddenFields(observer, payload);
        if (snapshotInProgress.contains(observer.id())) {
            BoundedQueue<Payload> buffer = resyncBuffer.get(observer.id());
            if (buffer == null || !buffer.offer(payload)) {
                abandonSnapshot(engine, observer.id());
            } else {
                engine.record("REPLICATION_BUFFERED", "observer=" + observer.id()
                        + " stream=" + payload.stream());
            }
        } else {
            enqueue(engine, payload);
        }
        return payload;
    }

    private void abandonSnapshot(TickEngine engine, long observerId) {
        snapshotInProgress.remove(observerId);
        BoundedQueue<Payload> buffer = resyncBuffer.remove(observerId);
        if (buffer != null) {
            buffer.drain();
        }
        resyncRequired.add(observerId);
        resyncRestarts++;
        engine.record("RESYNC_BUFFER_OVERFLOW", "observer=" + observerId
                + " action=abandon-and-restart-baseline");
    }

    private void enqueue(TickEngine engine, Payload payload) {
        Map<StreamClass, BoundedQueue<Payload>> queues = outbound.get(payload.observerId());
        if (queues == null) {
            engine.record("REPLICATION_DROPPED", "observer=" + payload.observerId() + " reason=not-subscribed");
            return;
        }
        BoundedQueue<Payload> queue = queues.get(payload.streamClass());
        boolean accepted = queue.offer(payload);
        if (!accepted && payload.streamClass() == StreamClass.CAUSAL_EVENT) {
            // A causal event may never be silently coalesced or dropped: if it
            // cannot be delivered, the observer's view is stale and must resync.
            causalEventsRefused++;
            resyncRequired.add(payload.observerId());
            engine.record("CAUSAL_EVENT_BACKPRESSURE", "observer=" + payload.observerId()
                    + " action=request-resync");
            return;
        }
        engine.record(accepted ? "REPLICATION_ENQUEUED" : "REPLICATION_REJECTED",
                "observer=" + payload.observerId() + " class=" + payload.streamClass()
                        + " stream=" + payload.stream()
                        + " journalRefs=" + payload.journalSequences().size());
    }

    /**
     * The serialisation gate. A field the observer has not earned must never
     * reach a payload, whatever convenience argues for it. On the production path
     * fields are built from the entitlement set, so this is a backstop against a
     * future projector that reads a truth object instead.
     */
    public void assertNoHiddenFields(Observer observer, Payload payload) {
        for (String field : payload.fields().keySet()) {
            if (!observer.entitledFields().contains(field)) {
                hiddenFieldAttempts++;
                throw new SpecViolation("payload for observer " + observer.id() + " carries unentitled field '"
                        + field + "'; per-observer projection is the only permitted serialisation source");
            }
        }
    }

    public long hiddenFieldAttempts() {
        return hiddenFieldAttempts;
    }

    public long causalEventsRefused() {
        return causalEventsRefused;
    }

    public long resyncRestarts() {
        return resyncRestarts;
    }

    public long payloadsSkippedAsUnchanged() {
        return payloadsSkippedAsUnchanged;
    }

    public int queued(long observerId, StreamClass streamClass) {
        Map<StreamClass, BoundedQueue<Payload>> queues = outbound.get(observerId);
        return queues == null ? 0 : queues.get(streamClass).size();
    }

    /** Read-only view of one outbound stream, oldest first; diagnostics-class access. */
    public List<Payload> queuedFor(long observerId, StreamClass streamClass) {
        Map<StreamClass, BoundedQueue<Payload>> queues = outbound.get(observerId);
        return queues == null ? List.of() : queues.get(streamClass).view();
    }

    public int queued(long observerId) {
        Map<StreamClass, BoundedQueue<Payload>> queues = outbound.get(observerId);
        if (queues == null) {
            return 0;
        }
        int total = 0;
        for (BoundedQueue<Payload> queue : queues.values()) {
            total += queue.size();
        }
        return total;
    }

    public int bufferedForResync(long observerId) {
        BoundedQueue<Payload> buffer = resyncBuffer.get(observerId);
        return buffer == null ? 0 : buffer.size();
    }

    public int outboundCapacity() {
        return outboundCapacity;
    }

    public int maxObservers() {
        return maxObservers;
    }

    public int observerCount() {
        return observers.size();
    }

    public int outboundQueueSetCount() {
        return outbound.size();
    }

    public int totalOutboundQueueCount() {
        int total = 0;
        for (Map<StreamClass, BoundedQueue<Payload>> queues : outbound.values()) {
            total += queues.size();
        }
        return total;
    }

    public boolean allQueuesWithinCapacity() {
        for (Map<StreamClass, BoundedQueue<Payload>> queues : outbound.values()) {
            for (BoundedQueue<Payload> queue : queues.values()) {
                if (queue.size() > queue.capacity()) {
                    return false;
                }
            }
        }
        for (BoundedQueue<Payload> buffer : resyncBuffer.values()) {
            if (buffer.size() > buffer.capacity()) {
                return false;
            }
        }
        return true;
    }

    public List<String> metrics() {
        List<String> lines = new ArrayList<>();
        for (Map<StreamClass, BoundedQueue<Payload>> queues : outbound.values()) {
            for (BoundedQueue<Payload> queue : queues.values()) {
                if (queue.accepted() > 0 || queue.coalesced() > 0 || queue.rejected() > 0
                        || queue.dropped() > 0) {
                    lines.add(queue.metrics());
                }
            }
        }
        for (BoundedQueue<Payload> buffer : resyncBuffer.values()) {
            lines.add(buffer.metrics());
        }
        lines.add("skippedUnchanged=" + payloadsSkippedAsUnchanged
                + " causalRefused=" + causalEventsRefused
                + " resyncRestarts=" + resyncRestarts);
        return List.copyOf(lines);
    }
}
