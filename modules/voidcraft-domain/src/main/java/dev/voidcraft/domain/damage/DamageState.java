package dev.voidcraft.domain.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;

/**
 * Authoritative durable damage state: partial block integrity, replay watermarks, and queued work.
 *
 * <p>Only non-pristine integrity is retained. Authored replacements clear the exact cell. A type
 * or maximum mismatch also reads as pristine, including when loading older saves.
 */
public final class DamageState {

    private static final Comparator<BlockCell> CELL_ORDER = Comparator
            .comparingInt(BlockCell::x)
            .thenComparingInt(BlockCell::y)
            .thenComparingInt(BlockCell::z);
    private static final Comparator<ShipKey> SHIP_ORDER =
            Comparator.comparingLong(ShipKey::value);

    private final DamageRuntimeConfig config;
    private final Map<ShipKey, ShipState> ships = new LinkedHashMap<>();
    private final NavigableSet<ShipKey> dirty = new java.util.TreeSet<>(SHIP_ORDER);
    private final NavigableSet<ShipKey> retired = new java.util.TreeSet<>(SHIP_ORDER);
    private int queuedTotal;

    public DamageState(DamageRuntimeConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public DamageRuntimeConfig config() {
        return config;
    }

    /** Enqueues a server-authored primary request after a persistent replay check. */
    public DamageResult<QueuedDamage> enqueue(
            DamageRequest request,
            ModelPoint localImpact,
            ModelPoint localOrigin,
            Optional<ModelVector> localIncoming,
            TickStamp now) {
        return enqueue(request, localImpact, localOrigin, localIncoming, Optional.empty(), now);
    }

    /**
     * Enqueues a primary request with the ship-local centre of a banded blast.
     *
     * @param localBlastCentre the blast centre in the target's own space; present only for a banded blast
     */
    public DamageResult<QueuedDamage> enqueue(
            DamageRequest request,
            ModelPoint localImpact,
            ModelPoint localOrigin,
            Optional<ModelVector> localIncoming,
            Optional<ModelPoint> localBlastCentre,
            TickStamp now) {
        return enqueue(request, localImpact, localOrigin, localIncoming, localBlastCentre, Optional.empty(), now);
    }

    /**
     * Enqueues a primary request with the ship-local forms of its banded blast's centre and of the hull point a round
     * carries behind the face it struck (ADR-0108 Amendment 2).
     *
     * @param localBlastCentre the blast centre in the target's own space; present only for a banded blast
     * @param localCarryCentre the carried hull point in the target's own space; present exactly when the request
     *     carries one
     */
    public DamageResult<QueuedDamage> enqueue(
            DamageRequest request,
            ModelPoint localImpact,
            ModelPoint localOrigin,
            Optional<ModelVector> localIncoming,
            Optional<ModelPoint> localBlastCentre,
            Optional<ModelPoint> localCarryCentre,
            TickStamp now) {
        if (request.ingress() == DamageIngress.INTERNAL_RAY_SUFFIX) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN, request.ship()));
        }
        return admit(request, localImpact, localOrigin, localIncoming, localBlastCentre, localCarryCentre, now);
    }

    /** Replaces a retired queue entry. The suffix enters the ordinary FIFO and all admission budgets. */
    DamageResult<QueuedDamage> continueRay(DamageRequest request, ModelPoint localImpact,
            ModelPoint localOrigin, ModelVector heading, TickStamp now) {
        if (request.ingress() != DamageIngress.INTERNAL_RAY_SUFFIX) {
            throw new IllegalArgumentException("expected a ray continuation");
        }
        return admit(request, localImpact, localOrigin, Optional.of(heading), Optional.empty(), Optional.empty(), now);
    }

    private DamageResult<QueuedDamage> admit(DamageRequest request, ModelPoint localImpact, ModelPoint localOrigin,
            Optional<ModelVector> localIncoming, Optional<ModelPoint> localBlastCentre,
            Optional<ModelPoint> localCarryCentre, TickStamp now) {
        Objects.requireNonNull(localBlastCentre, "localBlastCentre");
        Objects.requireNonNull(localCarryCentre, "localCarryCentre");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localOrigin, "localOrigin");
        Objects.requireNonNull(localIncoming, "localIncoming");
        Objects.requireNonNull(now, "now");
        if (request.ingress() == DamageIngress.INTERNAL_SECONDARY) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN, request.ship()));
        }
        ShipState state = state(request.ship().ship());
        if (request.sequence() <= state.lastAcceptedSequence) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.STALE_SEQUENCE, request.ship()));
        }
        if (state.queue.size() >= config.maxQueuedPerShip()
                || queuedTotal >= config.maxQueuedServer()) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.RATE_LIMITED, request.ship()));
        }
        requireQueueIdentity(state);
        QueuedDamage queued = new QueuedDamage(
                state.nextQueueId++,
                request,
                localImpact,
                localOrigin,
                localIncoming,
                Optional.empty(),
                now.tick(),
                0,
                localBlastCentre,
                localCarryCentre);
        state.lastAcceptedSequence = request.sequence();
        state.queue.put(queued.id(), queued);
        queuedTotal++;
        changed(request.ship().ship(), state);
        return DamageResult.of(queued);
    }

    /** Enqueues an already-authoritative secondary without opening another replay surface. */
    DamageResult<QueuedDamage> enqueueSecondary(
            DamageRequest request,
            ModelPoint localImpact,
            Optional<ModelVector> localIncoming,
            BlockCell sourceCell,
            TickStamp eligible) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localIncoming, "localIncoming");
        Objects.requireNonNull(sourceCell, "sourceCell");
        Objects.requireNonNull(eligible, "eligible");
        if (request.ingress() != DamageIngress.INTERNAL_SECONDARY) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN, request.ship()));
        }
        ShipState state = state(request.ship().ship());
        if (state.queue.size() >= config.maxQueuedPerShip()
                || queuedTotal >= config.maxQueuedServer()) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.RATE_LIMITED, request.ship()));
        }
        requireQueueIdentity(state);
        QueuedDamage queued = new QueuedDamage(
                state.nextQueueId++,
                request,
                localImpact,
                localImpact,
                localIncoming,
                Optional.of(sourceCell),
                eligible.tick(),
                0);
        state.queue.put(queued.id(), queued);
        queuedTotal++;
        changed(request.ship().ship(), state);
        return DamageResult.of(queued);
    }

    public Optional<QueuedDamage> nextEligible(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ShipState state = ships.get(ship);
        if (state == null || state.queue.isEmpty()) {
            return Optional.empty();
        }
        QueuedDamage next = state.queue.firstEntry().getValue();
        return next.eligibleTick() <= tick.tick() ? Optional.of(next) : Optional.empty();
    }

    /** Marks the head as attempted, preserving its stable id and FIFO position. */
    public QueuedDamage markAttempt(ShipKey ship, long id) {
        ShipState state = requireHead(ship, id);
        QueuedDamage current = state.queue.firstEntry().getValue();
        QueuedDamage attempted = current.attempted(config.maxAttempts());
        state.queue.put(id, attempted);
        if (!attempted.equals(current)) {
            changed(ship, state);
        }
        return attempted;
    }

    /** Removes exactly the committed head and advances the durable idempotence watermark. */
    public void committed(ShipKey ship, long id) {
        ShipState state = requireHead(ship, id);
        state.queue.pollFirstEntry();
        queuedTotal--;
        state.lastCommittedQueueId = Math.max(state.lastCommittedQueueId, id);
        changed(ship, state);
    }

    /** Drops one terminally refused head without claiming it committed. */
    public void discard(ShipKey ship, long id) {
        ShipState state = requireHead(ship, id);
        state.queue.pollFirstEntry();
        queuedTotal--;
        changed(ship, state);
    }

    /**
     * Mints the sequence a fresh server-authored primary request against one ship carries.
     *
     * <p>Issue #31's live restart run found why producers must not supply this themselves. The
     * replay watermark {@link #enqueue} checks is per <em>target</em> ship and durable across a
     * restart (ADR-0027 D1), while the sequences weapons and projectiles used to carry were their
     * <em>attacker's</em> station command sequences — per session, and back at 1 in a new process. So
     * after a restart every round fired at a ship that had already been hit was refused as
     * {@code STALE_SEQUENCE} and silently lost, and even without one, two attackers with different
     * counters refused each other. Minting here, strictly above both the durable watermark and every
     * sequence already minted this process, keeps the guard ADR-0027 wants — a request already
     * accepted is refused when submitted again — without letting a producer's own counter decide
     * whether a new hit happens at all.
     *
     * @param ship the target ship
     * @return a sequence no request against that ship has been accepted with
     */
    public long mintRequestSequence(ShipKey ship) {
        ShipState state = state(ship);
        long floor = Math.max(state.lastAcceptedSequence, state.lastMintedRequestSequence);
        if (floor == Long.MAX_VALUE) {
            throw new IllegalStateException("damage request sequence exhausted for " + ship);
        }
        state.lastMintedRequestSequence = floor + 1;
        return floor + 1;
    }

    /** Mints the strictly increasing sequence used for each fresh re-resolution. */
    public long nextAttemptSequence(ShipKey ship) {
        ShipState state = state(ship);
        if (state.nextAttemptSequence == Long.MAX_VALUE) {
            throw new IllegalStateException("damage attempt sequence exhausted for " + ship);
        }
        long sequence = state.nextAttemptSequence++;
        changed(ship, state);
        return sequence;
    }

    /** Current integrity. An entry for a different block identity or maximum never applies. */
    public int remainingIntegrity(
            ShipKey ship,
            BlockCell cell,
            BlockTypeId type,
            int maximum) {
        ShipState state = ships.get(Objects.requireNonNull(ship, "ship"));
        DamageIntegrityEntry entry = state == null ? null : state.integrity.get(cell);
        if (entry == null || !entry.type().equals(type) || entry.maximum() != maximum) {
            return maximum;
        }
        return entry.remaining();
    }

    /** Clears stale wear after a successful authored type change or physical repair. */
    public void replaced(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(cell, "cell");
        ShipState state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state != null && state.integrity.remove(cell) != null) {
            changed(ship, state);
        }
    }

    /** Applies a bounded plan's integrity changes and returns the exact prior entries for rollback. */
    public List<IntegrityUndo> applyIntegrity(
            ShipKey ship, List<BlockIntegrityChange> changes) {
        Objects.requireNonNull(changes, "changes");
        ShipState state = state(ship);
        if (!canApplyIntegrity(ship, changes)) {
            throw new IllegalStateException(
                    "damage integrity capacity exceeded for " + ship);
        }
        List<IntegrityUndo> undo = new ArrayList<>(changes.size());
        for (BlockIntegrityChange change : changes) {
            DamageIntegrityEntry previous = state.integrity.get(change.cell());
            boolean sameMaterial = previous != null
                    && previous.type().equals(change.type())
                    && previous.maximum() == change.maximum();
            int live = sameMaterial ? previous.remaining() : change.maximum();
            if (live != change.before()) {
                throw new IllegalStateException(
                        "stale integrity at " + change.cell() + ": expected "
                                + change.before() + " but found " + live);
            }
            undo.add(new IntegrityUndo(change.cell(), Optional.ofNullable(previous)));
        }
        for (BlockIntegrityChange change : changes) {
            if (change.after() == 0 || change.after() == change.maximum()) {
                state.integrity.remove(change.cell());
            } else {
                state.integrity.put(change.cell(), new DamageIntegrityEntry(
                        change.cell(), change.type(), change.maximum(), change.after()));
            }
        }
        if (!changes.isEmpty()) {
            changed(ship, state);
        }
        return List.copyOf(undo);
    }

    /**
     * Whether an atomic plan's final sparse-integrity footprint fits the configured durable cap.
     * Removals in the same plan are credited, and duplicate cells are rejected as malformed.
     */
    public boolean canApplyIntegrity(ShipKey ship, List<BlockIntegrityChange> changes) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(changes, "changes");
        ShipState state = ships.get(ship);
        int projected = state == null ? 0 : state.integrity.size();
        Set<BlockCell> seen = new java.util.HashSet<>();
        for (BlockIntegrityChange change : changes) {
            Objects.requireNonNull(change, "integrity change");
            if (!seen.add(change.cell())) {
                throw new IllegalArgumentException(
                        "duplicate integrity change cell " + change.cell());
            }
            boolean storedBefore = state != null && state.integrity.containsKey(change.cell());
            boolean storedAfter = change.after() != 0 && change.after() != change.maximum();
            projected += (storedAfter ? 1 : 0) - (storedBefore ? 1 : 0);
        }
        return projected <= config.maxIntegrityEntriesPerShip();
    }

    public void rollbackIntegrity(ShipKey ship, List<IntegrityUndo> undo) {
        ShipState state = state(ship);
        for (int i = undo.size() - 1; i >= 0; i--) {
            IntegrityUndo entry = undo.get(i);
            if (entry.previous().isPresent()) {
                state.integrity.put(entry.cell(), entry.previous().orElseThrow());
            } else {
                state.integrity.remove(entry.cell());
            }
        }
        if (!undo.isEmpty()) {
            changed(ship, state);
        }
    }

    public int queuedCount(ShipKey ship) {
        ShipState state = ships.get(ship);
        return state == null ? 0 : state.queue.size();
    }

    public int queuedTotal() {
        return queuedTotal;
    }

    public Set<ShipKey> dirtyShips() {
        return Set.copyOf(dirty);
    }

    public List<DamageStateSnapshot> snapshotDirty() {
        List<DamageStateSnapshot> snapshots = new ArrayList<>(dirty.size());
        for (ShipKey ship : dirty) {
            snapshots.add(snapshot(ship, ships.get(ship)));
        }
        return List.copyOf(snapshots);
    }

    public void acknowledge(List<DamageStateSnapshot> snapshots) {
        for (DamageStateSnapshot snapshot : snapshots) {
            ShipState state = ships.get(snapshot.ship());
            if (state != null && state.generation == snapshot.generation()) {
                dirty.remove(snapshot.ship());
            }
        }
    }

    /** Installs one persisted ship into an otherwise unpopulated slot. */
    public void install(DamageStateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (ships.containsKey(snapshot.ship())) {
            throw new IllegalArgumentException("damage state already exists for " + snapshot.ship());
        }
        if (snapshot.queued().size() > config.maxQueuedPerShip()
                || Math.addExact(queuedTotal, snapshot.queued().size())
                        > config.maxQueuedServer()) {
            throw new IllegalArgumentException("persisted damage queue exceeds configured caps");
        }
        if (snapshot.integrity().size() > config.maxIntegrityEntriesPerShip()) {
            throw new IllegalArgumentException(
                    "persisted damage integrity exceeds the configured cap");
        }
        for (QueuedDamage queued : snapshot.queued()) {
            if (queued.attempts() > config.maxAttempts()) {
                throw new IllegalArgumentException(
                        "persisted damage retry counter exceeds the configured cap");
            }
        }
        ShipState state = new ShipState();
        state.generation = snapshot.generation();
        state.nextQueueId = snapshot.nextQueueId();
        state.nextAttemptSequence = snapshot.nextAttemptSequence();
        state.lastAcceptedSequence = snapshot.lastAcceptedSequence();
        state.lastCommittedQueueId = snapshot.lastCommittedQueueId();
        for (DamageIntegrityEntry entry : snapshot.integrity()) {
            if (state.integrity.putIfAbsent(entry.cell(), entry) != null) {
                throw new IllegalArgumentException("duplicate persisted integrity cell " + entry.cell());
            }
        }
        for (QueuedDamage queued : snapshot.queued()) {
            state.queue.put(queued.id(), queued);
        }
        ships.put(snapshot.ship(), state);
        queuedTotal += state.queue.size();
    }

    public void uninstall(ShipKey ship) {
        ShipState removed = ships.remove(ship);
        if (removed != null) {
            queuedTotal -= removed.queue.size();
        }
        dirty.remove(ship);
    }

    /** Retires an identity, dropping work that can never safely target a successor by inference. */
    public void retire(ShipKey ship) {
        uninstall(Objects.requireNonNull(ship, "ship"));
        retired.add(ship);
    }

    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    public void acknowledgeRetired(Set<ShipKey> ships) {
        retired.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    /** Selects one dirty or retired ship without copying its damage state. */
    public Optional<PersistenceTarget> nextPersistenceTarget(Optional<ShipKey> after) {
        Objects.requireNonNull(after, "after");
        ShipKey selected = after
                .map(ship -> earlier(dirty.higher(ship), retired.higher(ship)))
                .orElseGet(() -> earlier(first(dirty), first(retired)));
        if (selected == null && after.isPresent()) {
            selected = earlier(first(dirty), first(retired));
        }
        return selected == null ? Optional.empty() : persistenceTarget(selected);
    }

    /** Current immutable header for an incremental P10 capture. */
    public Optional<PersistenceTarget> persistenceTarget(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (retired.contains(ship)) {
            return Optional.of(PersistenceTarget.deleted(ship));
        }
        if (!dirty.contains(ship)) {
            return Optional.empty();
        }
        ShipState state = ships.get(ship);
        if (state == null) {
            throw new IllegalStateException("dirty damage ship has no state: " + ship);
        }
        return Optional.of(new PersistenceTarget(
                ship,
                state.generation,
                false,
                state.nextQueueId,
                state.nextAttemptSequence,
                state.lastAcceptedSequence,
                state.lastCommittedQueueId,
                state.integrity.size(),
                state.queue.size()));
    }

    /**
     * How many cells of one ship hold partial integrity, in constant time.
     *
     * @param ship the ship
     * @return the entry count; zero for a ship this state does not hold
     */
    public int integrityCount(ShipKey ship) {
        ShipState state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? 0 : state.integrity.size();
    }

    /** Captures at most {@code limit} sorted immutable integrity entries after one cell. */
    public IntegrityPage snapshotIntegrityAfter(
            ShipKey ship, Optional<BlockCell> after, int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(after, "after");
        if (limit < 1) {
            throw new IllegalArgumentException("integrity capture limit must be positive");
        }
        ShipState state = ships.get(ship);
        if (state == null) {
            return new IntegrityPage(List.of(), after, true);
        }
        NavigableMap<BlockCell, DamageIntegrityEntry> remaining = after
                .map(cell -> state.integrity.tailMap(cell, false))
                .orElse(state.integrity);
        var iterator = remaining.values().iterator();
        List<DamageIntegrityEntry> entries = new ArrayList<>(Math.min(limit, remaining.size()));
        while (iterator.hasNext() && entries.size() < limit) {
            entries.add(iterator.next());
        }
        Optional<BlockCell> last = entries.isEmpty()
                ? after : Optional.of(entries.get(entries.size() - 1).cell());
        return new IntegrityPage(entries, last, !iterator.hasNext());
    }

    /** Captures at most {@code limit} FIFO entries after one stable queue id. */
    public QueuePage snapshotQueueAfter(
            ShipKey ship, OptionalLong afterId, int limit) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(afterId, "afterId");
        if (limit < 1) {
            throw new IllegalArgumentException("queue capture limit must be positive");
        }
        ShipState state = ships.get(ship);
        if (state == null) {
            return new QueuePage(List.of(), afterId, true);
        }
        NavigableMap<Long, QueuedDamage> remaining = afterId.isPresent()
                ? state.queue.tailMap(afterId.getAsLong(), false) : state.queue;
        var iterator = remaining.values().iterator();
        List<QueuedDamage> entries = new ArrayList<>(Math.min(limit, remaining.size()));
        while (iterator.hasNext() && entries.size() < limit) {
            entries.add(iterator.next());
        }
        OptionalLong last = entries.isEmpty()
                ? afterId : OptionalLong.of(entries.get(entries.size() - 1).id());
        return new QueuePage(entries, last, !iterator.hasNext());
    }

    /**
     * Rebinds persisted queue delays to this process's tick timeline.
     *
     * <p>Primary work is immediately eligible. A persisted internal secondary waits the configured
     * delay again, so a restart can never turn a later-tick explosion into same-tick recursion.
     */
    public void rebaseEligibility(TickStamp now) {
        Objects.requireNonNull(now, "now");
        for (Map.Entry<ShipKey, ShipState> shipEntry : ships.entrySet()) {
            ShipState state = shipEntry.getValue();
            if (state.queue.isEmpty()) {
                continue;
            }
            NavigableMap<Long, QueuedDamage> rebased = new TreeMap<>();
            boolean changed = false;
            for (QueuedDamage queued : state.queue.values()) {
                long eligible = queued.request().ingress()
                        == dev.voidcraft.model.damage.DamageIngress.INTERNAL_SECONDARY
                        ? Math.addExact(now.tick(), config.secondaryDelayTicks())
                        : now.tick();
                QueuedDamage next = queued.eligibleAt(eligible);
                rebased.put(next.id(), next);
                changed |= !next.equals(queued);
            }
            if (changed) {
                state.queue.clear();
                state.queue.putAll(rebased);
                changed(shipEntry.getKey(), state);
            }
        }
    }

    private DamageStateSnapshot snapshot(ShipKey ship, ShipState state) {
        List<DamageIntegrityEntry> integrity = List.copyOf(state.integrity.values());
        return new DamageStateSnapshot(
                DamageStateSnapshot.SCHEMA_VERSION,
                ship,
                state.generation,
                state.nextQueueId,
                state.nextAttemptSequence,
                state.lastAcceptedSequence,
                state.lastCommittedQueueId,
                integrity,
                List.copyOf(state.queue.values()));
    }

    private ShipState requireHead(ShipKey ship, long id) {
        ShipState state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || state.queue.isEmpty()
                || state.queue.firstKey().longValue() != id) {
            throw new IllegalArgumentException("damage queue head does not match id " + id);
        }
        return state;
    }

    private ShipState state(ShipKey ship) {
        ShipKey key = Objects.requireNonNull(ship, "ship");
        return ships.computeIfAbsent(key, ignored -> new ShipState());
    }

    private static void requireQueueIdentity(ShipState state) {
        if (state.nextQueueId == Long.MAX_VALUE) {
            throw new IllegalStateException("damage queue identity exhausted");
        }
    }

    private void changed(ShipKey ship, ShipState state) {
        state.generation = Math.addExact(state.generation, 1L);
        dirty.add(ship);
    }

    private static ShipKey first(NavigableSet<ShipKey> ships) {
        return ships.isEmpty() ? null : ships.first();
    }

    private static ShipKey earlier(ShipKey left, ShipKey right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return SHIP_ORDER.compare(left, right) <= 0 ? left : right;
    }

    /** Immutable header captured before incremental persistence pages. */
    public record PersistenceTarget(
            ShipKey ship,
            long generation,
            boolean deleted,
            long nextQueueId,
            long nextAttemptSequence,
            long lastAcceptedSequence,
            long lastCommittedQueueId,
            int integrityCount,
            int queueCount) {

        public PersistenceTarget {
            Objects.requireNonNull(ship, "ship");
            if (generation < 0L || nextQueueId <= 0L || nextAttemptSequence <= 0L
                    || lastAcceptedSequence < 0L || lastCommittedQueueId < 0L
                    || lastCommittedQueueId >= nextQueueId
                    || integrityCount < 0 || queueCount < 0) {
                throw new IllegalArgumentException("damage persistence target is invalid");
            }
            if (deleted && (integrityCount != 0 || queueCount != 0)) {
                throw new IllegalArgumentException("a deleted target cannot carry records");
            }
        }

        static PersistenceTarget deleted(ShipKey ship) {
            return new PersistenceTarget(ship, 0L, true, 1L, 1L, 0L, 0L, 0, 0);
        }

        public DamageStateSnapshot snapshot(
                List<DamageIntegrityEntry> integrity, List<QueuedDamage> queue) {
            if (deleted || integrity.size() != integrityCount || queue.size() != queueCount) {
                throw new IllegalArgumentException("captured damage records do not match target");
            }
            return new DamageStateSnapshot(
                    DamageStateSnapshot.SCHEMA_VERSION,
                    ship,
                    generation,
                    nextQueueId,
                    nextAttemptSequence,
                    lastAcceptedSequence,
                    lastCommittedQueueId,
                    integrity,
                    queue);
        }
    }

    /** One bounded sorted page of immutable integrity state. */
    public record IntegrityPage(
            List<DamageIntegrityEntry> entries,
            Optional<BlockCell> last,
            boolean exhausted) {

        public IntegrityPage {
            entries = List.copyOf(entries);
            Objects.requireNonNull(last, "last");
        }
    }

    /** One bounded FIFO page of immutable queued work. */
    public record QueuePage(
            List<QueuedDamage> entries,
            OptionalLong last,
            boolean exhausted) {

        public QueuePage {
            entries = List.copyOf(entries);
            Objects.requireNonNull(last, "last");
        }
    }

    /** Exact previous value for bounded transaction rollback. */
    public record IntegrityUndo(
            BlockCell cell, Optional<DamageIntegrityEntry> previous) {

        public IntegrityUndo {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(previous, "previous");
        }
    }

    private static final class ShipState {
        private final NavigableMap<BlockCell, DamageIntegrityEntry> integrity =
                new TreeMap<>(CELL_ORDER);
        private final NavigableMap<Long, QueuedDamage> queue = new TreeMap<>();
        private long generation;
        private long nextQueueId = 1L;
        private long nextAttemptSequence = 1L;
        private long lastAcceptedSequence;
        private long lastCommittedQueueId;
        /**
         * The highest request sequence {@link #mintRequestSequence} handed out this process. Not
         * persisted: a restart resumes above the durable {@code lastAcceptedSequence} instead.
         */
        private long lastMintedRequestSequence;
    }
}
