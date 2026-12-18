package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.collision.ContactMath;
import dev.voidcraft.model.collision.ContactSolution;
import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.collision.CrushProgress;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeReason;
import dev.voidcraft.model.collision.EpisodeRecord.Mark;
import dev.voidcraft.model.collision.EpisodeRecord.Slice;
import dev.voidcraft.model.collision.EpisodeRecord.SliceState;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.WorkLedger.ReleaseReason;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The server's contact episodes and their joule ledgers (Issue #647, A4; ADR-0169). Game thread only: every method
 * runs on the server thread, and what other threads may read is the immutable {@link Snapshot}.
 *
 * <p><b>Episodes and pulses.</b> A2's tracker reports, per physics step, validated impacts, touching contacts and
 * the poses of the ships this book {@linkplain #watched watches}. An impact for a pair with no live episode opens one
 * and admits <i>one</i> impact pulse, whose joules A3's contact mathematics authorizes and which is fixed at
 * admission. Every later impact or touch of the same pair while it is not separated continues the episode and mints
 * nothing: resting contact, solver correction, gravity support, sleep and wake cannot create work. The pair separates
 * only on positive evidence: both bodies' poses on {@link #SEPARATION_STEPS} consecutive physics steps put every
 * contact anchor more than {@link #SEPARATION_METRES} apart along the contact normal, or the entire observed hull
 * is clear of terrain by that margin on a terrain episode. A step whose poses are missing
 * (a skipped tick's overrun ring, an unloaded body) neither separates nor touches. A separated pair's next impact is a
 * new episode with a new identity.
 *
 * <p><b>The ledger.</b> {@link WorkLedger}: generated work is pending until P7 {@linkplain #reserve reserves} a slice,
 * and a reserved slice is settled only by P8's {@linkplain #acknowledge acknowledgment} or by reconciliation at boot.
 * Nothing is ever marked consumed without a receipt saying so. Work no consumer may take (its gate is off), work above
 * the episode cap, work refused for backpressure, work a protection refused and work left too long is released by
 * name, so {@code generated == pending + reserved + consumed + released} always.
 *
 * <p><b>Idempotence.</b> Every fact is applied in (callback, pair) order and only when it is later than the episode's
 * watermark; a duplicate, a replayed report, an earlier boot's step and an older ship epoch change nothing. A slice's
 * acknowledgment is applied once; a repeat answers {@link Ack.Outcome#DUPLICATE}.
 */
public final class ContactEpisodeBook {

    /** The most live (non-terminal) episodes on the server. */
    public static final int MAX_OPEN = 1_024;
    /** The most live episodes one ship takes part in. */
    public static final int MAX_OPEN_PER_SHIP = 16;
    /** Consecutive physics steps apart before a pair counts as separated. */
    public static final int SEPARATION_STEPS = 3;
    /** How far apart along the normal the anchors must be. */
    public static final double SEPARATION_METRES = 0.10;
    /** Simulation ticks pending work may wait for a planner before it is released as expired. */
    public static final long PENDING_HORIZON_TICKS = 1_200;
    /** Simulation ticks an episode may stay nonresident before it is cancelled. */
    public static final long DORMANT_HORIZON_TICKS = 72_000;
    /** The most outstanding reservations one episode holds. */
    public static final int MAX_OUTSTANDING_SLICES = 4;
    /** Terminal episodes kept for the inspector and for duplicate acknowledgments. */
    public static final int MAX_RECENT = 64;
    /** Closed episodes retained for each of the most recently encountered ships. */
    public static final int MAX_RECENT_PER_SHIP = 16;
    /** Upper bound on ship histories held in memory. */
    public static final int MAX_HISTORY_SHIPS = 256;
    /** Ships for which the latest witness decision is retained. */
    public static final int MAX_WITNESS_SHIPS = 1_024;
    /** Pair floors kept so that a late fact of a closed episode cannot open another. */
    public static final int MAX_FLOORS = 4_096;
    /** The most events the trace keeps. */
    public static final int MAX_EVENTS = 256;
    /**
     * Issue #666 (B8): ticks after a separation during which the same pair touching again is the same crash going one
     * layer deeper, not a new one, when the separated episode's work removed (or is removing) the contacted cells.
     */
    public static final long CONTINUATION_TICKS = 40;
    /** The candidate restitution handed to A3: zero, so the measured loss decides whenever it is lower. */
    public static final double RESTITUTION = 0.0;

    /** What the trace records. */
    public enum EventKind {
        OPENED, PULSE_PENDING, PULSE_GATED, PULSE_CAPPED, PULSE_BACKPRESSURE, PULSE_SUPPRESSED, MATH_REFUSED,
        REFUSED_SHIP_CAP, REFUSED_SERVER_CAP, REFUSED_FENCED, RESERVED, RESERVE_REFUSED, COMMITTED, ROLLED_BACK,
        REFUSED_COMMIT, DEFERRED, RESUMED, SEPARATED, CLOSED, CANCELLED, EXPIRED, DUPLICATE_FACT, STALE_EPOCH,
        DUPLICATE_ACK, ACK_REJECTED, REHYDRATED, RECONCILED_COMMITTED, RECONCILED_ROLLED_BACK, RECONCILED_UNSEEN,
        RECONCILE_REJECTED, REHYDRATE_SKIPPED, RETIRED, LEDGER_MISMATCH,
        /**
         * Issue #666 (B8): a re-contact within {@link #CONTINUATION_TICKS} of a separation whose work removed the
         * contacted cells; only closing speed above the earlier contact's admits work.
         */
        CONTINUATION,
        /** Issue #664 (B6): the episode opened as an authorized soft contact and admits no impact work. */
        AUTHORIZED_SOFT_CONTACT,
        /** Issue #664 (B6): a grant applied but the closing speed exceeded its tolerance: an impact. */
        AUTHORIZATION_EXCEEDED,
        /** Issue #664 (B6): a server system or A2 granted a soft contact. */
        AUTHORIZATION_GRANTED,
        /** Issue #676 (C9): a continuing contact slipped this step and its measured sliding work was admitted. */
        SLIDE_PENDING,
        /** Issue #676 (C9): sliding work was measured but the scrapeDamage gate is off; released. */
        SLIDE_GATED
    }

    /** One line of the backpressure trace. */
    public record Event(long tick, EventKind kind, Optional<EpisodeId> episode, long joules, String detail) {
        public Event {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(episode, "episode");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /** The original evidence and selected solution, retained without recalculating contact physics. */
    public record Diagnostic(CollisionWitness witness, Optional<ContactTrace> trace,
            Optional<ContactSolution.Refused> refusal, int totalPatches, ImpactBudget.Limit limit,
            List<CollisionWitness> terrainWave) {
        public Diagnostic {
            terrainWave = List.copyOf(terrainWave);
        }
    }

    /** A transition carries the stable identity even when no episode snapshot has been published yet. */
    public record TransitionNotice(EpisodeId episode, EpisodeRecord.Transition transition) { }

    /** A reserved slice's reference: the cause a damage request carries ({@code collision:<id>:<slice>}). */
    public record SliceRef(EpisodeId episode, long slice) {
        public SliceRef {
            Objects.requireNonNull(episode, "episode");
            if (slice <= 0) {
                throw new IllegalArgumentException("slice must be positive");
            }
        }

        /** @return the damage request's cause */
        public String causeRef() {
            return "collision:" + episode.text() + ":" + slice;
        }
    }

    /** What {@link #reserve} answered. */
    public sealed interface Reservation permits Reserved, ReserveRefused { }

    /** The slice is reserved for P8. */
    public record Reserved(SliceRef slice, long toA, long toB) implements Reservation { }

    /** Nothing was reserved. */
    public record ReserveRefused(String reason) implements Reservation { }

    /**
     * What P8 reports about one reserved slice: both participants at once, so C1's coordinator settles a pair with one
     * call (ADR-0169).
     *
     * @param slice the slice
     * @param outcome what happened
     * @param consumedA joules A's commit consumed (COMMITTED only)
     * @param consumedB joules B's commit consumed (COMMITTED only)
     * @param refused joules a protection refused (COMMITTED or REFUSED)
     * @param euA EU A was granted
     * @param euB EU B was granted
     * @param calibrationVersion the calibration that converted them, {@code 0} for none
     */
    public record Receipt(SliceRef slice, Outcome outcome, long consumedA, long consumedB, long refused, long euA,
            long euB, int calibrationVersion) {
        /** What happened to the slice. */
        public enum Outcome { COMMITTED, ROLLED_BACK, REFUSED }

        public Receipt {
            Objects.requireNonNull(slice, "slice");
            Objects.requireNonNull(outcome, "outcome");
            if (consumedA < 0 || consumedB < 0 || refused < 0 || euA < 0 || euB < 0 || calibrationVersion < 0
                    || outcome != Outcome.COMMITTED && (consumedA != 0 || consumedB != 0 || euA != 0 || euB != 0)
                    || outcome == Outcome.ROLLED_BACK && refused != 0) {
                throw new IllegalArgumentException("inconsistent receipt");
            }
        }
    }

    /** What {@link #acknowledge} answered. */
    public record Ack(Outcome outcome, String detail, long version) {
        /** Applied once, a repeat of an applied one, or refused without a change. */
        public enum Outcome { APPLIED, DUPLICATE, REJECTED }
    }

    /**
     * What the damage side durably knows about a slice it may have committed before a crash (ADR-0169): asked at
     * boot for every slice still reserved. An empty answer means it did not commit, and the slice's work returns to
     * pending; nothing is ever assumed committed.
     */
    @FunctionalInterface
    public interface CommitProbe {
        /** No damage consumer exists yet (Issue #647): nothing can have committed. */
        CommitProbe NOTHING_COMMITS = slice -> Optional.empty();

        /** @param slice the slice @return the receipt the damage side recorded, if it committed */
        Optional<Receipt> settled(SliceRef slice);

        /**
         * Slices of an episode the ledger never saved: reserved and committed between two shard writes (ADR-0169
         * D6). The damage side answers from its own durable cause log, every cause {@code collision:<id>:<n>} with
         * {@code n >= fromSlice}; the book applies each once and never reuses its sequence.
         *
         * @param episode the episode
         * @param fromSlice the first slice number the ledger does not know
         * @return the receipts, any order
         */
        default List<Receipt> unseen(EpisodeId episode, long fromSlice) {
            return List.of();
        }
    }

    /** One shard to write: every live episode whose participant A is {@code ship}; empty means delete the file. */
    public record ShardWrite(ShipKey ship, List<EpisodeRecord> episodes, Map<EpisodeId, Long> versions) {
        public ShardWrite {
            Objects.requireNonNull(ship, "ship");
            episodes = List.copyOf(episodes);
            versions = Map.copyOf(versions);
        }
    }

    /** What every thread may read: immutable, replaced after every change. */
    public record Snapshot(long generation, long tick, List<EpisodeRecord> open, List<EpisodeRecord> recent,
            Map<EventKind, Long> counts, List<Event> events, Set<ShipKey> fenced, long lastObserveNanos,
            long maxObserveNanos, int unsettledEpisodes) {
        public Snapshot {
            open = List.copyOf(open);
            recent = List.copyOf(recent);
            counts = Map.copyOf(counts);
            events = List.copyOf(events);
            fenced = Set.copyOf(fenced);
        }
    }

    private record PairKey(ShipKey a, Optional<ShipKey> b) {
        static final Comparator<PairKey> ORDER = Comparator.comparingLong((PairKey key) -> key.a.value())
                .thenComparingLong(key -> key.b.map(ShipKey::value).orElse(0L));
    }

    private enum Kind { IMPACT, TOUCH }

    private record Fact(long callback, PairKey pair, ShipHandle a, Optional<ShipHandle> b, Kind kind,
            Optional<CollisionWitness> witness) { }

    private final long generation;
    private final Map<EpisodeId, Live> episodes = new TreeMap<>(Comparator.comparingLong(EpisodeId::generation)
            .thenComparingLong(EpisodeId::ordinal));
    private final Map<PairKey, Live> live = new HashMap<>();
    private final LinkedHashMap<PairKey, Mark> floors = new LinkedHashMap<>();
    private final Deque<EpisodeRecord> recent = new ArrayDeque<>();
    private final Map<EpisodeId, Diagnostic> diagnostics = new HashMap<>();
    private record RecentDiagnostic(EpisodeRecord episode, Diagnostic diagnostic) { }
    private final LinkedHashMap<ShipKey, Deque<RecentDiagnostic>> recentByShip = new LinkedHashMap<>();
    private final LinkedHashMap<ShipKey, CollisionWitnessTracker.Result> latestWitness = new LinkedHashMap<>();
    private Consumer<Event> eventObserver = event -> { };
    private Consumer<TransitionNotice> transitionObserver = notice -> { };
    private final Deque<Event> events = new ArrayDeque<>();
    private final Map<EventKind, Long> counts = new EnumMap<>(EventKind.class);
    private final Set<ShipKey> fenced;
    private final Set<ShipKey> dirty = new TreeSet<>(Comparator.comparingLong(ShipKey::value));
    /** Records read at boot this book may not own (a fenced participant, a later generation): written back as is. */
    private final Map<ShipKey, List<EpisodeRecord>> passThrough = new TreeMap<>(
            Comparator.comparingLong(ShipKey::value));
    private long stateVersion;
    private long publishedVersion = -1;
    private long nextOrdinal = 1;
    private long tick;
    private long lastObserveNanos;
    private long maxObserveNanos;
    private volatile Snapshot snapshot;
    private final ContactAuthorizations authorizations = new ContactAuthorizations();
    /**
     * Ships already granted recovery for an overlap they were never seen to reach, this boot (Issue #664): an overlap
     * that persists, or one a player can recreate by placing blocks, is granted once, not again and again. A teleport,
     * a dimension change or a new incarnation clears it. Bounded by {@link ContactAuthorizations#MAX_SHIPS}.
     */
    /** Issue #666 (B8): the pair's last separation, for the deeper-layer re-contact rule; bounded like the floors. */
    private record Continuation(EpisodeId episode, double closingSpeed, boolean removing, long untilTick,
            Optional<Departure> departure) { }

    // A pair can part and turn back under thrust before the deeper-layer memory expires.
    // Require a growing gap at the original material anchors AND empty space between the
    // entire ships. Removing a layer or moving the centre of mass cannot by itself do both.
    private static final class Departure {
        private final ShipHandle a;
        private final ShipHandle b;
        private final EpisodeRecord.Patch anchor;
        private long lastStep = -1;
        private int clear;
        private double gap;
        private double start;
        private long callback = -1;

        Departure(ShipHandle a, ShipHandle b, EpisodeRecord.Patch anchor) {
            this.a = a;
            this.b = b;
            this.anchor = anchor;
        }

        boolean observed(Map<ShipKey, CollisionWitnessTracker.Pose> poses, DimensionKey dimension) {
            var left = poses.get(a.ship());
            var right = poses.get(b.ship());
            if (left == null || right == null || left.callback() <= callback) { return false; }
            callback = left.callback();
            if (!valid(left, a, dimension) || !valid(right, b, dimension)
                    || left.dimensionStep() != right.dimensionStep()
                    || !apart(left.hull().orElseThrow(), right.hull().orElseThrow())) {
                clear = 0;
                return false;
            }
            double distance = left.frame().toWorld(anchor.pointA())
                    .minus(right.frame().toWorld(anchor.pointB().orElseThrow())).dot(anchor.normal());
            boolean opening = lastStep + 1 == left.dimensionStep() && distance > gap + CollisionSweep.EPSILON;
            if (clear == 0 || !opening) {
                start = distance;
                clear = 0;
            }
            clear = distance > SEPARATION_METRES ? clear + 1 : 0;
            gap = distance;
            lastStep = left.dimensionStep();
            return clear >= SEPARATION_STEPS && distance - start > SEPARATION_METRES;
        }

        private static boolean valid(CollisionWitnessTracker.Pose pose, ShipHandle ship, DimensionKey dimension) {
            return pose.ship().equals(ship) && !pose.separationOnly()
                    && dimension.equals(pose.dimension()) && dimension.equals(pose.frame().dimension())
                    && pose.hull().isPresent() && dimension.equals(pose.hull().orElseThrow().dimension());
        }

        private static boolean apart(WorldAabb a, WorldAabb b) {
            return a.max().x() + SEPARATION_METRES < b.min().x() || b.max().x() + SEPARATION_METRES < a.min().x()
                    || a.max().y() + SEPARATION_METRES < b.min().y() || b.max().y() + SEPARATION_METRES < a.min().y()
                    || a.max().z() + SEPARATION_METRES < b.min().z() || b.max().z() + SEPARATION_METRES < a.min().z();
        }
    }

    private final LinkedHashMap<PairKey, Continuation> continuations = new LinkedHashMap<>();
    private final Set<ShipKey> overlapGranted = new java.util.LinkedHashSet<>();

    /**
     * @param generation this boot's generation, one or more, above every generation an earlier boot used
     * @param fenced ships whose shard a newer build wrote: no episode involving them is opened or written this boot
     */
    public ContactEpisodeBook(long generation, Set<ShipKey> fenced) {
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be positive");
        }
        this.generation = generation;
        this.fenced = Set.copyOf(fenced);
        publish();
    }

    /**
     * Read back what an earlier boot saved, before any fact of this boot. Every reserved slice is reconciled through
     * {@code probe}: a receipt settles it, no receipt returns its work to pending. Nothing is replayed as new work.
     *
     * @param loaded the episodes read from disk
     * @param probe what the damage side durably knows
     * @param now the simulation tick
     */
    public void rehydrate(List<EpisodeRecord> loaded, CommitProbe probe, long now) {
        Objects.requireNonNull(probe, "probe");
        tick = now;
        for (EpisodeRecord record : loaded) {
            if (record.id().generation() >= generation || episodes.containsKey(record.id())
                    || fenced.contains(record.id().a()) || record.id().b().map(fenced::contains).orElse(false)) {
                // Never dropped: written back unchanged with the rest of its shard (a fenced A's shard is not written).
                passThrough.computeIfAbsent(record.id().a(), key -> new ArrayList<>()).add(record);
                event(EventKind.REHYDRATE_SKIPPED, record.id(), record.ledger().pending(),
                        "kept as it is: a participant is fenced or the record is from a later generation");
                continue;
            }
            Live episode = new Live(record);
            // The server's tick count restarts at every boot: every clock an earlier boot started starts again now.
            episode.progressTick = Math.min(episode.progressTick, now);
            episode.openedTick = Math.min(episode.openedTick, episode.progressTick);
            if (episode.dormantSince > now) {
                episode.dormantSince = now;
            }
            episodes.put(record.id(), episode);
            event(EventKind.REHYDRATED, record.id(), record.ledger().pending(), record.state().name());
            for (Slice slice : List.copyOf(episode.slices)) {
                if (slice.state() != SliceState.RESERVED) {
                    continue;
                }
                SliceRef ref = new SliceRef(record.id(), slice.sequence());
                Optional<Receipt> receipt = probe.settled(ref);
                Receipt rollback = new Receipt(ref, Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0);
                Ack ack = settle(episode, slice, receipt.orElse(rollback), EpisodeReason.REHYDRATED);
                if (ack.outcome() != Ack.Outcome.APPLIED) {
                    // A receipt that does not fit its reservation is not believed; the slice is rolled back, by name.
                    event(EventKind.RECONCILE_REJECTED, record.id(), slice.reserved(), ack.detail());
                    settle(episode, slice, rollback, EpisodeReason.REHYDRATED);
                } else {
                    event(receipt.isPresent() ? EventKind.RECONCILED_COMMITTED : EventKind.RECONCILED_ROLLED_BACK,
                            record.id(), slice.reserved(), ack.detail());
                }
            }
            applyUnseen(episode, probe);
            if (!episode.state.terminal() && !episode.separated) {
                PairKey pair = new PairKey(record.id().a(), record.id().b());
                Live other = live.put(pair, episode);
                if (other != null) {
                    // Two unseparated episodes of one pair cannot both hold it: the later keeps it (loaded in order).
                    other.separated = true;
                    durable(other);
                    finishIfDone(other, EpisodeReason.REHYDRATED, Mark.NONE);
                }
            }
            finishIfDone(episode, EpisodeReason.REHYDRATED, Mark.NONE);
            dirty.add(record.id().a());
        }
        dirty.addAll(passThrough.keySet());
        publish();
    }

    /** Settle, once each and in order, slices the damage side committed that the saved ledger never saw. */
    private void applyUnseen(Live episode, CommitProbe probe) {
        List<Receipt> receipts = new ArrayList<>(probe.unseen(episode.id, episode.nextSlice));
        receipts.sort(Comparator.comparingLong(receipt -> receipt.slice().slice()));
        for (Receipt receipt : receipts) {
            long sequence = receipt.slice().slice();
            if (!receipt.slice().episode().equals(episode.id) || sequence < episode.nextSlice) {
                continue;
            }
            // Whatever happens, the sequence is spent: no later reservation may reuse a cause the damage side holds.
            episode.nextSlice = sequence + 1;
            if (receipt.outcome() == Receipt.Outcome.ROLLED_BACK) {
                durable(episode);
                continue;
            }
            long consumed = receipt.consumedA() + receipt.consumedB();
            long refused = receipt.refused();
            long total = consumed + refused;
            WorkLedger reserved = episode.ledger.reserve(total).orElse(null);
            WorkLedger next = reserved == null ? null : reserved.settle(total, consumed, refused).orElse(null);
            if (next == null || episode.state.terminal() && consumed > 0) {
                event(EventKind.RECONCILE_REJECTED, episode.id, total, "an unseen receipt exceeds the pending work");
                durable(episode);
                continue;
            }
            episode.ledger = next;
            episode.slices.add(new Slice(sequence, receipt.consumedA(), receipt.consumedB() + refused,
                    receipt.outcome() == Receipt.Outcome.COMMITTED ? SliceState.COMMITTED : SliceState.REFUSED,
                    receipt.consumedA(), receipt.consumedB(), refused, receipt.euA(), receipt.euB(),
                    receipt.calibrationVersion(), tick));
            trimSlices(episode);
            event(EventKind.RECONCILED_UNSEEN, episode.id, consumed, receipt.slice().causeRef());
            if (!episode.state.terminal() && episode.state != EpisodeState.DEFERRED && consumed > 0) {
                EpisodeState target = settledTarget(episode, Receipt.Outcome.COMMITTED);
                if (episode.state != target && episode.state.canMoveTo(target)) {
                    move(episode, target, EpisodeReason.REHYDRATED, Mark.NONE);
                }
            }
            durable(episode);
        }
    }

    /** @return the participants of every live episode, for the tracker's {@code watch} */
    public Set<ShipKey> watched() {
        Set<ShipKey> ships = new HashSet<>();
        for (Live episode : episodes.values()) {
            if (!episode.state.terminal()) {
                ships.add(episode.id.a());
                episode.id.b().ifPresent(ships::add);
            }
        }
        // Keep both poses available even after the old budget has been settled.
        continuations.forEach((pair, memory) -> {
            if (memory.departure().isPresent() && tick <= memory.untilTick()) {
                ships.add(pair.a);
                pair.b.ifPresent(ships::add);
            }
        });
        // A ship holding a recovery or support grant is watched too: the grant ends only when her poses show her
        // clear of everything, and unwatched she sent none, so a launched hull kept it its whole 200 ticks and a
        // graze two seconds out was taken for a soft landing (the live C9 graze, Issue #676).
        ships.addAll(authorizations.ships());
        return ships;
    }

    /** @return the authorized soft contacts this book consults when an episode opens (Issue #664, B6) */
    public ContactAuthorizations authorizations() {
        return authorizations;
    }

    /**
     * P3, right after the witness tracker: apply one report's facts and poses, then residency and horizons.
     *
     * @param report the tracker's report for this tick
     * @param now the simulation tick
     * @param config the collision configuration in force
     * @param resident whether a ship is loaded and active
     */
    public void observe(CollisionWitnessTracker.Report report, long now, CollisionConfig config,
            Predicate<ShipKey> resident) {
        long started = System.nanoTime();
        tick = now;
        continuations.values().removeIf(memory -> tick > memory.untilTick());
        TreeMap<Long, List<Fact>> facts = new TreeMap<>();
        TreeMap<Long, List<CollisionWitnessTracker.Result>> grants = new TreeMap<>();
        for (CollisionWitnessTracker.Result result : report.results()) {
            if (recoveryCause(result).isPresent()) {
                grants.computeIfAbsent(result.callback(), key -> new ArrayList<>()).add(result);
            }
            rememberWitness(result.bodyA().ship(), result);
            result.shipB().ifPresent(ship -> rememberWitness(ship.ship(), result));
            fact(result).ifPresent(fact -> facts.computeIfAbsent(fact.callback, key -> new ArrayList<>()).add(fact));
        }
        TreeMap<Long, Map<ShipKey, CollisionWitnessTracker.Pose>> poses = new TreeMap<>();
        for (CollisionWitnessTracker.Pose pose : report.poses()) {
            poses.computeIfAbsent(pose.callback(), key -> new HashMap<>()).put(pose.ship().ship(), pose);
        }
        TreeSet<Long> callbacks = new TreeSet<>(facts.keySet());
        callbacks.addAll(poses.keySet());
        callbacks.addAll(grants.keySet());
        for (long callback : callbacks) {
            Mark at = new Mark(generation, callback);
            for (CollisionWitnessTracker.Result result : grants.getOrDefault(callback, List.of())) {
                grantRecovery(result);
            }
            Set<PairKey> touched = new HashSet<>();
            TreeMap<PairKey, List<Fact>> byPair = new TreeMap<>(PairKey.ORDER);
            for (Fact fact : facts.getOrDefault(callback, List.of())) {
                byPair.computeIfAbsent(fact.pair, key -> new ArrayList<>()).add(fact);
            }
            var limits = sharedLimits(byPair);
            for (var group : byPair.entrySet()) {
                var pair = group.getKey();
                if (applyFacts(pair, group.getValue(), at, config,
                        limits.getOrDefault(pair, ImpactBudget.Limit.SINGLE))) {
                    touched.add(group.getKey());
                }
            }
            Map<ShipKey, CollisionWitnessTracker.Pose> stepPoses = poses.getOrDefault(callback, Map.of());
            if (!stepPoses.isEmpty() && !authorizations.isEmpty()) {
                Set<ShipKey> touching = new HashSet<>();
                for (Fact fact : facts.getOrDefault(callback, List.of())) {
                    touching.add(fact.pair.a);
                    fact.pair.b.ifPresent(touching::add);
                }
                for (PairKey pair : live.keySet()) {
                    touching.add(pair.a);
                    pair.b.ifPresent(touching::add);
                }
                for (ShipKey ship : List.copyOf(authorizations.ships())) {
                    var pose = stepPoses.get(ship);
                    if (pose != null && !pose.separationOnly()) {
                        authorizations.stepObserved(ship, touching.contains(ship), tick);
                    }
                }
            }
            if (!stepPoses.isEmpty()) {
                confirmDepartures(stepPoses, at, byPair.keySet());
                // Only untouched pairs need a separation check. Snapshot in deterministic
                // order before judging them, since a confirmed departure removes a live pair.
                for (PairKey pair : live.keySet().stream().filter(key -> !touched.contains(key))
                        .sorted(PairKey.ORDER).toList()) {
                    judgeSeparation(live.get(pair), stepPoses, at);
                }
            }
        }
        Map<ShipKey, CollisionWitnessTracker.Pose> latest = new HashMap<>();
        poses.values().forEach(batch -> batch.forEach((ship, pose) -> {
            if (!pose.separationOnly()) { latest.put(ship, pose); }
        }));
        for (Live episode : List.copyOf(episodes.values())) {
            if (episode.progress.isPresent() && !episode.state.terminal()) {
                refreshParticipants(episode, latest);
            }
            housekeep(episode, resident);
        }
        lastObserveNanos = System.nanoTime() - started;
        maxObserveNanos = Math.max(maxObserveNanos, lastObserveNanos);
        publish();
    }

    /**
     * What A2 saw that makes a contact at the next steps a recovery rather than an impact (Issue #664, B6): a body
     * that moved without a physics step, changed dimension, came back as a new incarnation, or began a step already
     * overlapping something it had not been seen to reach.
     */
    private static Optional<ContactAuthorization.Cause> recoveryCause(CollisionWitnessTracker.Result result) {
        return switch (result.reason()) {
            case TELEPORTED -> Optional.of(ContactAuthorization.Cause.TELEPORTED);
            case CROSS_DIMENSION -> Optional.of(ContactAuthorization.Cause.DIMENSION_CHANGED);
            case STALE_INCARNATION -> Optional.of(ContactAuthorization.Cause.NEW_INCARNATION);
            case INITIAL_OVERLAP -> result.classification() == CollisionWitnessTracker.Classification.VALIDATED
                    ? Optional.empty() : Optional.of(ContactAuthorization.Cause.INITIAL_OVERLAP);
            default -> Optional.empty();
        };
    }

    private void grantRecovery(CollisionWitnessTracker.Result result) {
        ContactAuthorization.Cause cause = recoveryCause(result).orElseThrow();
        ShipKey ship = result.bodyA().ship();
        boolean recorded;
        if (cause == ContactAuthorization.Cause.INITIAL_OVERLAP) {
            // An overlap the ship was seen to reach is a contact already in an episode; only one it never reached
            // (a spawn or a teleport into something) is recovery, and then only against that body.
            Optional<ShipKey> other = result.shipB().map(ShipHandle::ship);
            if (liveCountOf(ship) > 0 || other.isPresent() && liveCountOf(other.get()) > 0
                    || other.isPresent() && other.get().equals(ship)) {
                return;
            }
            if (overlapGranted.contains(ship)) {
                return;
            }
            ContactAuthorizations.Scope scope = other.<ContactAuthorizations.Scope>map(ContactAuthorizations.Ship::new)
                    .orElseGet(ContactAuthorizations.World::new);
            recorded = authorizations.grantIfAbsent(ship, scope, cause, ContactAuthorizations.RECOVERY_TOLERANCE,
                    tick, ContactAuthorizations.MAX_RECOVERY_TICKS);
            if (recorded) {
                overlapGranted.add(ship);
                while (overlapGranted.size() > ContactAuthorizations.MAX_SHIPS) {
                    overlapGranted.remove(overlapGranted.iterator().next());
                }
            }
        } else {
            overlapGranted.remove(ship);
            recorded = authorizations.grantIfAbsent(ship, new ContactAuthorizations.AnyBody(), cause,
                    ContactAuthorizations.RECOVERY_TOLERANCE, tick, ContactAuthorizations.MAX_RECOVERY_TICKS);
        }
        if (recorded) {
            event(EventKind.AUTHORIZATION_GRANTED, null, 0, ship + " " + cause);
        }
    }

    private Optional<Fact> fact(CollisionWitnessTracker.Result result) {
        Optional<CollisionWitness> witness = result.witness();
        Kind kind;
        if (result.classification() == CollisionWitnessTracker.Classification.VALIDATED && witness.isPresent()) {
            kind = Kind.IMPACT;
        } else if (result.classification() == CollisionWitnessTracker.Classification.NON_DAMAGING_REST
                || result.classification() == CollisionWitnessTracker.Classification.UNCERTAIN_DEFERRED
                && (result.shipB().isPresent() || result.reason() == CollisionWitnessTracker.Reason.SUPPORT_LOST)) {
            kind = Kind.TOUCH;
        } else {
            return Optional.empty();
        }
        ShipHandle first = result.bodyA();
        Optional<ShipHandle> second = result.shipB();
        if (second.isPresent() && second.get().ship().value() < first.ship().value()) {
            ShipHandle swap = first;
            first = second.get();
            second = Optional.of(swap);
        }
        if (second.isPresent() && second.get().ship().equals(first.ship())) {
            return Optional.empty();
        }
        PairKey pair = new PairKey(first.ship(), second.map(ShipHandle::ship));
        return Optional.of(new Fact(result.callback(), pair, first, second, kind, witness));
    }

    private static Map<PairKey, ImpactBudget.Limit> sharedLimits(Map<PairKey, List<Fact>> groups) {
        if (groups.size() < 2) { return Map.of(); }
        Map<ShipKey, List<PairKey>> touching = new HashMap<>();
        for (var entry : groups.entrySet()) {
            boolean measured = false;
            for (Fact fact : entry.getValue()) {
                if (fact.witness.isPresent()) {
                    measured = true;
                    break;
                }
            }
            if (!measured) { continue; }
            var pair = entry.getKey();
            touching.computeIfAbsent(pair.a, key -> new ArrayList<>()).add(pair);
            pair.b.ifPresent(b -> touching.computeIfAbsent(b, key -> new ArrayList<>()).add(pair));
        }
        if (touching.isEmpty()) { return Map.of(); }
        Map<PairKey, ImpactBudget.Limit> limits = new HashMap<>();
        for (var root : groups.keySet()) {
            if (limits.containsKey(root) || !touching.containsKey(root.a)) { continue; }
            var connected = new java.util.LinkedHashSet<PairKey>();
            var queue = new ArrayDeque<ShipKey>();
            queue.add(root.a);
            while (!queue.isEmpty()) {
                var edges = touching.remove(queue.removeFirst());
                if (edges == null) { continue; }
                for (var pair : edges) {
                    if (connected.add(pair)) {
                        queue.add(pair.a);
                        pair.b.ifPresent(queue::add);
                    }
                }
            }
            if (connected.size() < 2) { continue; }
            var witnesses = connected.stream().flatMap(pair -> groups.get(pair).stream())
                    .flatMap(f -> f.witness.stream()).toList();
            var limit = ImpactBudget.shared(witnesses, connected.size());
            for (var pair : connected) { limits.put(pair, limit); }
        }
        return limits;
    }

    /** @return whether the pair is touching at this step */
    private boolean applyFacts(PairKey pair, List<Fact> group, Mark at, CollisionConfig config,
            ImpactBudget.Limit sharing) {
        Live episode = live.get(pair);
        Fact head = group.get(0);
        Mark floor = floors.get(pair);
        if (episode != null) {
            if (!at.after(episode.watermark)) {
                event(EventKind.DUPLICATE_FACT, episode.id, 0, "step " + at.callback() + " already applied");
                return false;
            }
            // Ship epochs restart at every boot: they are compared only within the generation that bound them.
            if (episode.epochGeneration == generation && (head.a.epoch().value() < episode.a.epoch().value()
                    || head.b.isPresent() && episode.b.isPresent()
                    && head.b.get().epoch().value() < episode.b.get().epoch().value())) {
                event(EventKind.STALE_EPOCH, episode.id, 0, "fact from an older ship epoch");
                return false;
            }
            Optional<DimensionKey> dimension = group.stream().flatMap(fact -> fact.witness.stream())
                    .map(CollisionWitness::dimension).findFirst();
            if (dimension.isPresent() && !dimension.get().equals(episode.id.dimension())) {
                cancel(episode, EpisodeReason.DIMENSION_CHANGED, at);
                episode = null;
            } else {
                episode.a = head.a;
                if (head.b.isPresent()) {
                    episode.b = head.b;
                }
                episode.epochGeneration = generation;
                episode.watermark = at;
                episode.last = at;
                episode.apart = 0;
                episode.lastJudgedStep = -1;
                List<CollisionWitness> impacts = impacts(group);
                if (!impacts.isEmpty() && episode.authorization.kind().soft() && !authorizations.classify(pair.a,
                        pair.b, impacts.get(0).closingSpeed(), tilt(impacts.get(0)), tick).kind().soft()) {
                    // Issue #664 (B6): the grant that made this contact soft no longer covers what is happening now
                    // (it ended, or this hit is above its tolerance). The soft episode, which holds no work, ends,
                    // and this step opens an episode of its own: a soft classification never hides a real impact.
                    cancel(episode, EpisodeReason.AUTHORIZATION_ENDED, Mark.NONE);
                    return openEpisode(pair, group, head, at, config, sharing);
                }
                slide(episode, group, at, config, sharing);
                if (!impacts.isEmpty()) {
                    episode.continuing += impacts.size();
                    event(EventKind.PULSE_SUPPRESSED, episode.id, 0,
                            impacts.size() + " validated witness(es) while the pair has not separated");
                    durable(episode);
                } else {
                    episode.touch();
                }
                return true;
            }
        }
        if (floor != null && !at.after(floor)) {
            event(EventKind.DUPLICATE_FACT, null, 0, "step " + at.callback() + " is at or before a closed episode");
            return false;
        }
        return openEpisode(pair, group, head, at, config, sharing);
    }

    /**
     * Issue #664 section 3.2: the angle between the two ships' up axes at first contact, for a controlled contact's
     * alignment. Empty against terrain.
     */
    static java.util.OptionalDouble tilt(CollisionWitness witness) {
        if (!(witness.bodyB() instanceof CollisionWitness.Body other)) {
            return java.util.OptionalDouble.empty();
        }
        dev.voidcraft.model.space.ModelVector up = new dev.voidcraft.model.space.ModelVector(0, 1, 0);
        dev.voidcraft.model.space.WorldVector upA = witness.bodyA().before().kinematics().frame().rotation().rotate(up);
        dev.voidcraft.model.space.WorldVector upB = other.before().kinematics().frame().rotation().rotate(up);
        double cosine = upA.dot(upB) / Math.max(1.0e-12, upA.length() * upB.length());
        return java.util.OptionalDouble.of(Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine)))));
    }

    private static final List<ModelVector> AXES = List.of(new ModelVector(1, 0, 0),
            new ModelVector(0, 1, 0), new ModelVector(0, 0, 1));

    /** A sweep can touch both sides of a shared voxel edge. Prefer the pair with a bearing face.
     * An isolated edge is still a witness. This only orders candidates from the same callback.
     */
    static boolean seam(CollisionWitness witness) {
        if (!(witness.bodyB() instanceof CollisionWitness.Body b)) { return false; }
        var a = witness.bodyA();
        return tangentGap(a, b) || tangentGap(b, a);
    }

    private static boolean tangentGap(CollisionWitness.Body a, CollisionWitness.Body b) {
        var half = new ModelVector(0.5, 0.5, 0.5);
        var centre = a.contactFrame().toWorld(a.cell().cornerInModel().plus(half));
        var other = b.contactFrame().toWorld(b.cell().cornerInModel().plus(half));
        for (var axis : AXES) {
            if (Math.abs(axis.dot(a.normal())) > 1e-6) { continue; }
            var world = a.contactFrame().toWorld(axis);
            var local = b.contactFrame().toModel(world);
            double radius = (Math.abs(local.x()) + Math.abs(local.y()) + Math.abs(local.z())) / 2;
            if (Math.abs(world.dot(other.minus(centre))) >= 0.5 + radius - 1e-6) { return true; }
        }
        return false;
    }

    private boolean openEpisode(PairKey pair, List<Fact> group, Fact head, Mark at, CollisionConfig config,
            ImpactBudget.Limit sharing) {
        List<CollisionWitness> impacts = impacts(group);
        if (impacts.isEmpty()) {
            return false;
        }
        CollisionWitness opening = impacts.get(0);
        if (fenced.contains(pair.a) || pair.b.map(fenced::contains).orElse(false)) {
            event(EventKind.REFUSED_FENCED, null, 0, "a participant's shard was written by a newer build");
            return false;
        }
        if (liveCount() >= MAX_OPEN) {
            event(EventKind.REFUSED_SERVER_CAP, null, 0, MAX_OPEN + " live episodes");
            return false;
        }
        if (liveCountOf(pair.a) >= MAX_OPEN_PER_SHIP
                || pair.b.isPresent() && liveCountOf(pair.b.get()) >= MAX_OPEN_PER_SHIP) {
            event(EventKind.REFUSED_SHIP_CAP, null, 0, MAX_OPEN_PER_SHIP + " live episodes for one ship");
            return false;
        }
        List<EpisodeRecord.Patch> patches = new ArrayList<>();
        List<CollisionWitness> terrainWave = new ArrayList<>();
        long best = -1;
        boolean edge = true;
        ContactTrace.Basis basis = ContactTrace.Basis.NOT_CLOSING;
        CollisionWitness selected = opening;
        ContactSolution selectedSolution = null;
        for (CollisionWitness witness : impacts) {
            boolean retained = patches.size() < EpisodeRecord.MAX_PATCHES;
            if (retained) { patches.add(patch(witness)); }
            ContactSolution solution = ContactMath.solve(witness, RESTITUTION);
            if (selectedSolution == null) {
                selectedSolution = solution;
            }
            if (solution instanceof ContactSolution.Solved solved) {
                long work = solved.trace().ledger().authorizedJoules().value();
                if (work > 0 && pair.b.isEmpty() && retained) {
                    terrainWave.add(witness);
                }
                boolean onEdge = seam(witness);
                boolean preferFace = work > 0 && best > 0 && edge != onEdge;
                if (preferFace ? onEdge : work <= best) { continue; }
                edge = onEdge;
                best = work;
                basis = solved.trace().ledger().basis();
                selected = witness;
                selectedSolution = solution;
            }
        }
        // The witness the work was measured on must be one of the episode's patches, or the crash drivers cannot
        // bind a patch to it: a flat hull meets the ground with more cells than MAX_PATCHES, and the most loaded one
        // is as likely past the cap as inside it. It takes the last kept slot; the opening patch stays first.
        EpisodeRecord.Patch chosen = patch(selected);
        if (!patches.contains(chosen)) {
            var evicted = patches.set(patches.size() - 1, chosen);
            if (pair.b.isEmpty()) {
                terrainWave.removeIf(hit -> patch(hit).equals(evicted));
                terrainWave.add(selected);
            }
        }
        EpisodeId id = new EpisodeId(opening.dimension(), pair.a, pair.b, generation, nextOrdinal++,
                at.callback(), opening.bodyA().cell());
        Live opened = new Live(id, head.a, head.b, patches, at, tick);
        diagnostics.put(id, new Diagnostic(selected,
                selectedSolution instanceof ContactSolution.Solved solved ? Optional.of(solved.trace())
                        : Optional.empty(),
                selectedSolution instanceof ContactSolution.Refused refused ? Optional.of(refused) : Optional.empty(),
                impacts.size(), sharing, terrainWave));
        opened.epochGeneration = generation;
        opened.authorization = authorizations.classify(pair.a, pair.b, selected.closingSpeed(), tilt(selected), tick);
        opened.closingSpeed = selected.closingSpeed();
        episodes.put(id, opened);
        live.put(pair, opened);
        dirty.add(id.a());
        notifyTransition(id, opened.history.getLast());
        event(EventKind.OPENED, id, 0, impacts.size() + " patch(es)");
        if (opened.authorization.kind().soft()) {
            // Issue #664 (B6): an authorized soft contact admits no pulse; it stays open until the bodies separate,
            // so nothing in the same contact can admit one either.
            opened.armed = false;
            event(EventKind.AUTHORIZED_SOFT_CONTACT, id, 0, opened.authorization.describe());
            durable(opened);
            return true;
        }
        if (opened.authorization.exceeded()) {
            event(EventKind.AUTHORIZATION_EXCEEDED, id, 0, opened.authorization.describe());
        }
        if (best < 0) {
            opened.armed = false;
            event(EventKind.MATH_REFUSED, id, 0, "no patch's contact mathematics authorized work");
            durable(opened);
            return true;
        }
        Continuation continuation = continuations.remove(pair);
        if (continuation != null && tick <= continuation.untilTick() && removing(continuation)
                && !rollingToNewGround(continuation, impacts, selected, sharing)) {
            // Issue #666 (B8): the earlier contact's work took away the cells it touched, the bodies parted by a
            // few centimetres and met again one layer deeper. That is the same crash: the earlier pulse already
            // holds the work of the speed it was admitted at, so only closing speed above it is new work. A change
            // of mass or centre of mass alone can therefore never add joules.
            double before = continuation.closingSpeed();
            double now = selected.closingSpeed();
            opened.closingSpeed = Math.max(before, now);
            double share = now > before ? 1 - (before / now) * (before / now) : 0;
            long joules = (long) Math.floor(best * share);
            event(EventKind.CONTINUATION, id, joules, String.format(java.util.Locale.ROOT,
                    "re-contact %.2f m/s after %s at %.2f m/s", now, continuation.episode(), before));
            if (joules <= 0) {
                opened.armed = false;
                // This identity has no generated work, so its separation cannot seed the next layer.
                // Keep the original deadline and budget source across any number of such contacts.
                continuations.put(pair, continuation);
                event(EventKind.PULSE_SUPPRESSED, id, 0, "re-contact adds no closing speed");
                durable(opened);
                return true;
            }
            admitPulse(opened, joules, basis, impacts.size(), at, config);
            crewPulses(opened, selected);
            return true;
        }
        admitPulse(opened, best, basis, impacts.size(), at, config);
        crewPulses(opened, selected);
        // Issue #676 (C9): a glancing first contact slides in the very step it opens. A graze that parts the hulls
        // in that step has no continuing step to admit it in, so its slip is admitted here, as the first slide.
        slide(opened, group, at, config, sharing);
        return true;
    }

    // After confirmed separation, a rolling hull can land on a different edge.
    // A new depth on the same column must still use the speed-difference rule.
    private boolean rollingToNewGround(Continuation previous, List<CollisionWitness> impacts,
            CollisionWitness selected, ImpactBudget.Limit sharing) {
        if (!(selected.bodyB() instanceof CollisionWitness.Terrain)
                || impacts.size() > EpisodeRecord.MAX_PATCHES || sharing.pairs() != 1) {
            return false;
        }
        Diagnostic old = diagnostics.get(previous.episode());
        if (old == null || old.terrainWave().isEmpty() || old.totalPatches() != old.terrainWave().size()
                || !old.witness().dimension().equals(selected.dimension())
                || ImpactBudget.measure(selected, Long.MAX_VALUE, sharing).normal() <= 0) {
            return false;
        }
        for (var first : old.terrainWave()) {
            for (var next : impacts) {
                if (!differentGroundBearing(first, next)) { return false; }
            }
        }
        return true;
    }

    private static boolean differentGroundBearing(CollisionWitness first, CollisionWitness next) {
        var old = first.bodyA();
        var body = next.bodyA();
        var state = body.before().kinematics();
        if (!old.before().kinematics().ship().equals(state.ship())
                || old.after().callback() >= body.before().callback()) { return false; }

        // The bounding spheres of both unit cells must be disjoint in the plane
        // of the first contact, on both the terrain and ship sides.
        var ground = cellOfB(next).centreInModel().minus(cellOfB(first).centreInModel());
        var normal = first.normal();
        var hull = body.cell().centreInModel().minus(old.cell().centreInModel());
        if (ground.cross(new ModelVector(normal.x(), normal.y(), normal.z())).length() <= Math.sqrt(3)
                || hull.cross(old.normal()).length() <= Math.sqrt(3)) {
            return false;
        }
        var anchor = body.contactFrame().toWorld(old.point());
        var offset = anchor.minus(next.point());
        var velocity = body.preContactPointVelocity().plus(state.angularVelocityRadiansPerSecond().cross(offset));
        return anchor.minus(first.point()).dot(normal) > SEPARATION_METRES
                && velocity.dot(normal) > CollisionResponse.REST_SPEED;
    }

    private boolean removing(Continuation continuation) {
        Live earlier = episodes.get(continuation.episode());
        if (earlier == null) {
            return continuation.removing();
        }
        WorkLedger ledger = earlier.ledger;
        return ledger.consumed() > 0 || ledger.pending() > 0 || ledger.reserved() > 0;
    }

    private static List<CollisionWitness> impacts(List<Fact> group) {
        if (group.size() == 1 && group.get(0).kind != Kind.IMPACT) { return List.of(); }
        List<CollisionWitness> impacts = new ArrayList<>();
        for (Fact fact : group) {
            // A witness delivered twice in one report is one patch, not two.
            if (fact.kind == Kind.IMPACT && !impacts.contains(fact.witness.orElseThrow())) {
                impacts.add(fact.witness.orElseThrow());
            }
        }
        impacts.sort(Comparator.comparing((CollisionWitness w) -> w.bodyA().cell(), ContactEpisodeBook::compareCells)
                .thenComparing(ContactEpisodeBook::cellOfB, ContactEpisodeBook::compareCells)
                .thenComparingDouble(w -> w.point().x()).thenComparingDouble(w -> w.point().y())
                .thenComparingDouble(w -> w.point().z()));
        return impacts;
    }

    private static BlockCell cellOfB(CollisionWitness witness) {
        return witness.bodyB() instanceof CollisionWitness.Body body ? body.cell()
                : ((CollisionWitness.Terrain) witness.bodyB()).cell();
    }

    private static int compareCells(BlockCell left, BlockCell right) {
        int x = Integer.compare(left.x(), right.x());
        if (x != 0) {
            return x;
        }
        int y = Integer.compare(left.y(), right.y());
        return y != 0 ? y : Integer.compare(left.z(), right.z());
    }

    private static EpisodeRecord.Patch patch(CollisionWitness witness) {
        CollisionWitness.Body a = witness.bodyA();
        if (witness.bodyB() instanceof CollisionWitness.Body b) {
            return new EpisodeRecord.Patch(a.cell(), a.point(), b.cell(), Optional.of(b.point()), witness.point(),
                    witness.normal());
        }
        return new EpisodeRecord.Patch(a.cell(), a.point(), cellOfB(witness), Optional.empty(), witness.point(),
                witness.normal());
    }

    /** Issue #681 (D5): the most crew pulses held between drains. */
    public static final int MAX_CREW_PULSES = 256;

    /**
     * One hull's measured pulse, for the crew aboard her (Issue #681, D5).
     *
     * @param ship the hull
     * @param handle her incarnation
     * @param pulse what changed and where
     * @param source the contact as her damage protection reads it (C3): a protected hull's crew take nothing
     */
    public record CrewPulse(ShipKey ship, ShipHandle handle, CrewJolt.Pulse pulse,
            dev.voidcraft.model.damage.ContactSource source) {
    }

    private final Deque<CrewPulse> crewPulses = new ArrayDeque<>();

    private void crewPulses(Live episode, CollisionWitness witness) {
        if (episode.pulses <= 0 || !episode.entries.stream().anyMatch(entry -> entry.pulse() == episode.pulses
                && entry.type() == EpisodeRecord.EntryType.IMPACT)) {
            return;
        }
        if (witness.bodyB() instanceof CollisionWitness.Body other) {
            queueCrewPulse(episode, witness.bodyA(), dev.voidcraft.model.damage.ContactSource.ship(
                    witness.dimension(), other.before().kinematics().ship(), ContactResponsibility.of(witness, true)));
            queueCrewPulse(episode, other, dev.voidcraft.model.damage.ContactSource.ship(witness.dimension(),
                    witness.bodyA().before().kinematics().ship(), ContactResponsibility.of(witness, false)));
        } else if (witness.bodyB() instanceof CollisionWitness.Terrain ground) {
            queueCrewPulse(episode, witness.bodyA(),
                    dev.voidcraft.model.damage.ContactSource.terrain(witness.dimension(), ground.cell()));
        }
    }

    private void queueCrewPulse(Live episode, CollisionWitness.Body body,
            dev.voidcraft.model.damage.ContactSource source) {
        CrewJolt.Pulse.of(episode.id, episode.pulses, body).ifPresent(pulse -> {
            if (crewPulses.size() >= MAX_CREW_PULSES) {
                crewPulses.removeFirst();
            }
            ShipHandle handle = body.before().kinematics().ship();
            crewPulses.addLast(new CrewPulse(handle.ship(), handle, pulse, source));
        });
    }

    /** @return the pulses admitted since the last drain, oldest first, and forgets them */
    public List<CrewPulse> drainCrewPulses() {
        List<CrewPulse> drained = List.copyOf(crewPulses);
        crewPulses.clear();
        return drained;
    }

    private void admitPulse(Live episode, long joules, ContactTrace.Basis basis, int patchCount, Mark at,
            CollisionConfig config) {
        long ceiling = config.caps().maxJoulesPerEpisode();
        WorkLedger admitted = episode.ledger.admit(joules, ceiling).orElse(null);
        if (admitted == null) {
            event(EventKind.LEDGER_MISMATCH, episode.id, joules, "admission arithmetic refused");
            event(EventKind.MATH_REFUSED, episode.id, joules, "the ledger refused the arithmetic");
            episode.armed = false;
            return;
        }
        long capped = admitted.released(ReleaseReason.EPISODE_CAP) - episode.ledger.released(ReleaseReason.EPISODE_CAP);
        episode.ledger = admitted;
        episode.pulses++;
        episode.armed = false;
        episode.entries.add(new EpisodeRecord.Entry(EpisodeRecord.EntryType.IMPACT, episode.pulses, at, joules,
                capped, basis, patchCount));
        episode.progressTick = tick;
        move(episode, EpisodeState.VALIDATED, EpisodeReason.WITNESS_VALIDATED, at);
        if (capped > 0) {
            event(EventKind.PULSE_CAPPED, episode.id, capped, "above caps.max_joules_per_episode " + ceiling);
        }
        CollisionGate gate = episode.id.terrain() ? CollisionGate.SHIP_TERRAIN_DAMAGE : CollisionGate.SHIP_SHIP_DAMAGE;
        long pending = episode.ledger.pending();
        if (!config.allows(gate, episode.id.dimension())) {
            episode.ledger = episode.ledger.release(pending, ReleaseReason.GATE_OFF).orElseThrow();
            event(EventKind.PULSE_GATED, episode.id, pending, "gate " + gate.key() + " is off");
        } else if (atCapacity(episode, config)) {
            episode.ledger = episode.ledger.release(pending, ReleaseReason.BACKPRESSURE).orElseThrow();
            event(EventKind.PULSE_BACKPRESSURE, episode.id, pending, "pending caps are full; refused, not queued");
        } else {
            event(EventKind.PULSE_PENDING, episode.id, pending, "pulse " + episode.pulses + " pending");
        }
        durable(episode);
    }

    private boolean atCapacity(Live episode, CollisionConfig config) {
        return unsettledCountOf(episode.id.a(), episode) >= config.caps().maxPendingEpisodesPerShip()
                || episode.id.b().isPresent()
                && unsettledCountOf(episode.id.b().get(), episode) >= config.caps().maxPendingEpisodesPerShip()
                || unsettledCount(episode) >= config.caps().maxPendingEpisodesServer();
    }

    /**
     * Issue #676 (C9): a continuing contact that slipped this step does sliding work, measured from A2's witness alone
     * (slip, measured normal impulse, measured tangential energy loss). It is the one case where a continuing contact
     * legitimately admits new work every step: zero slip, or nothing measurably lost, admits nothing, so a resting hull
     * under static friction never does. Soft (authorized) contacts admit no slide either.
     */
    private void slide(Live episode, List<Fact> group, Mark at, CollisionConfig config,
            ImpactBudget.Limit sharing) {
        if (episode.authorization.kind().soft()) {
            return;
        }
        long best = 0;
        CollisionWitness sliding = null;
        for (Fact fact : group) {
            if (fact.witness.isPresent()) {
                var witness = fact.witness.orElseThrow();
                var opening = diagnostics.get(episode.id);
                if (episode.first.equals(at) && opening != null && witness != opening.witness()) { continue; }
                long work = ImpactBudget.measure(witness, 0, sharing).slide();
                if (work > best) {
                    best = work;
                    sliding = fact.witness.orElseThrow();
                }
            }
        }
        if (best <= 0) {
            return;
        }
        episode.slideWitness = sliding;
        WorkLedger admitted = episode.ledger.admit(best, config.caps().maxJoulesPerEpisode()).orElse(null);
        if (admitted == null) {
            event(EventKind.LEDGER_MISMATCH, episode.id, best, "slide admission arithmetic refused");
            return;
        }
        long capped = admitted.released(ReleaseReason.EPISODE_CAP) - episode.ledger.released(ReleaseReason.EPISODE_CAP);
        episode.ledger = admitted;
        // The entries must always sum to the ledger: consecutive slides accumulate in one rolling SLIDE entry.
        EpisodeRecord.Entry last = episode.entries.isEmpty() ? null : episode.entries.get(episode.entries.size() - 1);
        if (last != null && last.type() == EpisodeRecord.EntryType.SLIDE
                || episode.entries.size() == EpisodeRecord.MAX_ENTRIES) {
            EpisodeRecord.Entry into = last;
            episode.entries.set(episode.entries.size() - 1, new EpisodeRecord.Entry(into.type(), into.pulse(),
                    into.source(), Math.addExact(into.joules(), best), Math.addExact(into.capped(), capped),
                    into.basis(), into.patches()));
        } else {
            episode.pulses++;
            episode.entries.add(new EpisodeRecord.Entry(EpisodeRecord.EntryType.SLIDE, episode.pulses, at, best,
                    capped, ContactTrace.Basis.MEASURED_BELOW_IDEAL, group.size()));
        }
        episode.progressTick = tick;
        long kept = best - capped;
        var parent = episode.id.terrain() ? CollisionGate.SHIP_TERRAIN_DAMAGE : CollisionGate.SHIP_SHIP_DAMAGE;
        if (!config.allows(CollisionGate.SCRAPE_DAMAGE, episode.id.dimension())
                || !config.allows(parent, episode.id.dimension())) {
            episode.ledger = episode.ledger.release(kept, ReleaseReason.GATE_OFF).orElseThrow();
            event(EventKind.SLIDE_GATED, episode.id, kept, "slide or parent damage gate disabled");
        } else if (atCapacity(episode, config)) {
            episode.ledger = episode.ledger.release(kept, ReleaseReason.BACKPRESSURE).orElseThrow();
            event(EventKind.PULSE_BACKPRESSURE, episode.id, kept, "slide refused at pending cap");
        } else {
            event(EventKind.SLIDE_PENDING, episode.id, kept, "slide " + episode.pulses + " pending");
            // A measured slide validates an episode whose impact pulse was suppressed: its pending work may be
            // reserved, and only a validated episode may plan (the live Strake drop refused OBSERVED -> PLANNED).
            if (episode.state == EpisodeState.OBSERVED) {
                move(episode, EpisodeState.VALIDATED, EpisodeReason.WITNESS_VALIDATED, at);
            } else if (episode.state == EpisodeState.DEFERRED && episode.held == EpisodeState.OBSERVED) {
                episode.held = EpisodeState.VALIDATED;
            }
        }
        durable(episode);
    }

    private void confirmDepartures(Map<ShipKey, CollisionWitnessTracker.Pose> poses, Mark at, Set<PairKey> hits) {
        var entries = continuations.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var pair = entry.getKey();
            var departure = entry.getValue().departure();
            if (departure.isEmpty() || hits.contains(pair) || live.containsKey(pair)) { continue; }
            Mark since = floors.get(pair);
            if (since == null || !at.after(since)) { continue; }
            if (departure.orElseThrow().observed(poses, entry.getValue().episode().dimension())) {
                floor(pair, at);
                entries.remove();
            }
        }
    }

    private void judgeSeparation(Live episode, Map<ShipKey, CollisionWitnessTracker.Pose> poses, Mark at) {
        if (episode == null || episode.state.terminal() || !at.after(episode.watermark)) {
            return;
        }
        CollisionWitnessTracker.Pose poseA = poses.get(episode.id.a());
        CollisionWitnessTracker.Pose poseB = episode.id.b().map(poses::get).orElse(null);
        if (poseA == null || episode.id.b().isPresent() && poseB == null) {
            return;
        }
        // A removal-only pose may measure an existing anchor. It cannot rebind an episode after a
        // reload or across an incarnation change, or supply a quiet step for soft-contact recovery.
        if ((poseA.separationOnly() || poseB != null && poseB.separationOnly())
                && (episode.epochGeneration != generation || !episode.a.equals(poseA.ship())
                || poseB != null && !episode.b.orElseThrow().equals(poseB.ship()))) {
            return;
        }
        if (!poseA.dimension().equals(episode.id.dimension())
                || poseB != null && !poseB.dimension().equals(episode.id.dimension())) {
            cancel(episode, EpisodeReason.DIMENSION_CHANGED, at);
            return;
        }
        if (episode.epochGeneration == generation && (poseA.ship().epoch().value() < episode.a.epoch().value()
                || poseB != null && poseB.ship().epoch().value() < episode.b.orElseThrow().epoch().value())) {
            return;
        }
        if (episode.epochGeneration != generation) {
            // An episode read back from an earlier boot binds this boot's epochs at its first pose.
            episode.a = poseA.ship();
            if (poseB != null) {
                episode.b = Optional.of(poseB.ship());
            }
            episode.epochGeneration = generation;
        }
        double gap = Double.POSITIVE_INFINITY;
        for (EpisodeRecord.Patch patch : episode.patches) {
            WorldPoint onA = poseA.frame().toWorld(patch.pointA());
            WorldPoint onB = patch.pointB().isPresent() ? poseB.frame().toWorld(patch.pointB().get()) : patch.world();
            gap = Math.min(gap, onA.minus(onB).dot(patch.normal()));
        }
        boolean consecutive = episode.lastJudgedStep >= 0 && poseA.dimensionStep() == episode.lastJudgedStep + 1;
        episode.lastJudgedStep = poseA.dimensionStep();
        episode.watermark = at;
        boolean clearOfGround = poseB == null && !poseA.separationOnly() && poseA.terrainClear();
        if (clearOfGround || gap > SEPARATION_METRES) {
            episode.apart = consecutive ? episode.apart + 1 : 1;
        } else {
            episode.apart = 0;
        }
        if (episode.apart >= SEPARATION_STEPS) {
            episode.separated = true;
            PairKey pair = new PairKey(episode.id.a(), episode.id.b());
            live.remove(pair, episode);
            floor(pair, at);
            if (!Double.isNaN(episode.closingSpeed) && episode.entries.stream()
                    .anyMatch(entry -> entry.type() == EpisodeRecord.EntryType.IMPACT && entry.joules() > 0)) {
                WorkLedger ledger = episode.ledger;
                continuations.remove(pair);
                continuations.put(pair, new Continuation(episode.id, episode.closingSpeed,
                        ledger.consumed() > 0 || ledger.pending() > 0 || ledger.reserved() > 0,
                        tick + CONTINUATION_TICKS, episode.b.map(other ->
                                new Departure(episode.a, other, episode.patches.get(0)))));
                while (continuations.size() > MAX_FLOORS) {
                    continuations.remove(continuations.keySet().iterator().next());
                }
            }
            event(EventKind.SEPARATED, episode.id, episode.ledger.pending(),
                    String.format(java.util.Locale.ROOT, "anchors %.3f m apart", gap));
            finishIfDone(episode, EpisodeReason.SEPARATED, at);
            durable(episode);
        } else {
            episode.touch();
        }
    }

    /** Separated fronts also survive unloading and reboot, when the old live pair no longer receives facts. */
    private void refreshParticipants(Live episode, Map<ShipKey, CollisionWitnessTracker.Pose> poses) {
        var a = poses.get(episode.id.a());
        var b = episode.id.b().map(poses::get).orElse(null);
        if (a == null || episode.id.b().isPresent() && b == null) { return; }
        if (!episode.id.dimension().equals(a.dimension()) || b != null && !a.dimension().equals(b.dimension())) {
            cancel(episode, EpisodeReason.DIMENSION_CHANGED, Mark.NONE);
            return;
        }
        if (episode.epochGeneration == generation && (a.ship().epoch().value() < episode.a.epoch().value()
                || b != null && b.ship().epoch().value() < episode.b.orElseThrow().epoch().value())) {
            return;
        }
        if (!a.ship().equals(episode.a) || b != null && !b.ship().equals(episode.b.orElseThrow())) {
            episode.a = a.ship();
            episode.b = Optional.ofNullable(b).map(CollisionWitnessTracker.Pose::ship);
            durable(episode);
        }
        episode.epochGeneration = generation;
    }

    private void housekeep(Live episode, Predicate<ShipKey> resident) {
        if (episode.state.terminal()) {
            return;
        }
        boolean present = resident.test(episode.id.a()) && episode.id.b().map(resident::test).orElse(true);
        if (!present) {
            if (episode.dormantSince < 0) {
                episode.dormantSince = tick;
                if (episode.state != EpisodeState.DEFERRED) {
                    defer(episode, EpisodeReason.NONRESIDENT, Mark.NONE);
                }
                durable(episode);
            } else if (tick - episode.dormantSince > DORMANT_HORIZON_TICKS) {
                cancel(episode, EpisodeReason.DORMANT_EXPIRED, Mark.NONE);
            }
            return;
        }
        if (episode.dormantSince >= 0) {
            // Only loaded ticks count against the planning horizon.
            long elapsed = Math.max(0, episode.dormantSince - episode.progressTick);
            episode.progressTick = tick - elapsed;
            episode.dormantSince = -1;
            // A ship that comes back may have moved while unloaded: separation starts again from fresh poses.
            episode.apart = 0;
            episode.lastJudgedStep = -1;
            if (episode.state == EpisodeState.DEFERRED && episode.deferReason == EpisodeReason.NONRESIDENT) {
                resume(episode);
            }
            durable(episode);
        }
        if (episode.ledger.pending() > 0 && episode.ledger.reserved() == 0
                && tick - episode.progressTick > PENDING_HORIZON_TICKS) {
            long expired = episode.ledger.pending();
            episode.ledger = episode.ledger.release(expired, ReleaseReason.EXPIRED).orElseThrow();
            event(EventKind.EXPIRED, episode.id, expired, "no planner within " + PENDING_HORIZON_TICKS + " ticks");
            finishIfDone(episode, EpisodeReason.EXPIRED, Mark.NONE);
            durable(episode);
        }
    }

    /**
     * P7: reserve a slice of an episode's pending work for one coordinated P8 commit of both participants.
     *
     * @param id the episode
     * @param toA joules for A
     * @param toB joules for B (the world's blocks when B is terrain)
     * @param now the simulation tick
     * @return the reservation or why there is none
     */
    public Reservation reserve(EpisodeId id, long toA, long toB, long now) {
        tick = now;
        Live episode = find(id);
        String refusal = null;
        if (episode == null || episode.state.terminal()) {
            refusal = "no live episode " + id;
        } else if (episode.state == EpisodeState.DEFERRED) {
            refusal = "deferred: " + episode.deferReason;
        } else if (toA < 0 || toB < 0 || toA + toB <= 0 || toA > episode.ledger.pending()
                || toB > episode.ledger.pending() - toA) {
            refusal = "asked " + toA + " + " + toB + " J of " + episode.ledger.pending() + " J pending";
        } else if (outstanding(episode) >= MAX_OUTSTANDING_SLICES) {
            refusal = MAX_OUTSTANDING_SLICES + " slices already outstanding";
        }
        if (refusal != null) {
            event(EventKind.RESERVE_REFUSED, episode == null ? null : id, toA + toB, refusal);
            publish();
            return new ReserveRefused(refusal);
        }
        episode.ledger = episode.ledger.reserve(toA + toB).orElseThrow();
        long sequence = episode.nextSlice++;
        episode.slices.add(new Slice(sequence, toA, toB, SliceState.RESERVED, 0, 0, 0, 0, 0, 0, now));
        trimSlices(episode);
        episode.progressTick = now;
        if (episode.state != EpisodeState.PLANNED) {
            move(episode, EpisodeState.PLANNED, EpisodeReason.RESERVED, Mark.NONE);
        }
        SliceRef ref = new SliceRef(id, sequence);
        event(EventKind.RESERVED, id, toA + toB, ref.causeRef());
        durable(episode);
        publish();
        return new Reserved(ref, toA, toB);
    }

    /**
     * P8: what became of a reserved slice. Applied exactly once; a repeat is {@link Ack.Outcome#DUPLICATE} and an
     * acknowledgment that does not fit its reservation is {@link Ack.Outcome#REJECTED}, both without any change.
     *
     * @param receipt the receipt
     * @param now the simulation tick
     * @return the answer
     */
    public Ack acknowledge(Receipt receipt, long now) {
        Objects.requireNonNull(receipt, "receipt");
        tick = now;
        Live episode = find(receipt.slice().episode());
        Ack ack;
        if (episode == null) {
            Optional<EpisodeRecord> ended = recent.stream()
                    .filter(record -> record.id().equals(receipt.slice().episode())).findFirst();
            ack = ended.isPresent() && receipt.slice().slice() < ended.get().nextSlice()
                    ? new Ack(Ack.Outcome.DUPLICATE, "episode already ended", 0)
                    : new Ack(Ack.Outcome.REJECTED, "unknown episode or slice", 0);
        } else {
            Optional<Slice> slice = episode.slices.stream()
                    .filter(candidate -> candidate.sequence() == receipt.slice().slice()).findFirst();
            if (receipt.slice().slice() >= episode.nextSlice) {
                ack = new Ack(Ack.Outcome.REJECTED, "slice was never reserved", episode.version);
            } else if (slice.isEmpty() || slice.get().state() != SliceState.RESERVED) {
                ack = new Ack(Ack.Outcome.DUPLICATE, "slice already settled", episode.version);
            } else {
                ack = settle(episode, slice.get(), receipt, null);
            }
        }
        event(switch (ack.outcome()) {
            case DUPLICATE -> EventKind.DUPLICATE_ACK;
            case REJECTED -> EventKind.ACK_REJECTED;
            case APPLIED -> switch (receipt.outcome()) {
                case COMMITTED -> EventKind.COMMITTED;
                case ROLLED_BACK -> EventKind.ROLLED_BACK;
                case REFUSED -> EventKind.REFUSED_COMMIT;
            };
        }, episode == null ? null : episode.id, receipt.consumedA() + receipt.consumedB(), ack.detail());
        if (episode != null && ack.outcome() == Ack.Outcome.APPLIED) {
            finishIfDone(episode, EpisodeReason.COMMITTED, Mark.NONE);
            ack = new Ack(ack.outcome(), ack.detail(), episode.version);
        }
        publish();
        return ack;
    }

    private Ack settle(Live episode, Slice slice, Receipt receipt, EpisodeReason override) {
        long consumed = receipt.consumedA() + receipt.consumedB();
        long refused = receipt.outcome() == Receipt.Outcome.REFUSED
                ? slice.reserved() - consumed : receipt.refused();
        if (receipt.consumedA() > slice.toA() || receipt.consumedB() > slice.toB()
                || refused > slice.reserved() - consumed) {
            event(EventKind.LEDGER_MISMATCH, episode.id, consumed, "receipt exceeds its reservation");
            return new Ack(Ack.Outcome.REJECTED, "receipt exceeds its reservation", episode.version);
        }
        WorkLedger next = episode.ledger.settle(slice.reserved(), consumed, refused).orElse(null);
        if (next == null) {
            event(EventKind.LEDGER_MISMATCH, episode.id, consumed, "ledger refused the settlement");
            return new Ack(Ack.Outcome.REJECTED, "the ledger refused the settlement", episode.version);
        }
        episode.ledger = next;
        if (episode.state.terminal() && next.pending() > 0) {
            // A cancelled episode's slice that did not commit is released, never pending in a terminal record.
            episode.ledger = next.release(next.pending(), ReleaseReason.CANCELLED).orElseThrow();
        }
        SliceState state = switch (receipt.outcome()) {
            case COMMITTED -> SliceState.COMMITTED;
            case ROLLED_BACK -> SliceState.ROLLED_BACK;
            case REFUSED -> SliceState.REFUSED;
        };
        episode.slices.set(episode.slices.indexOf(slice), new Slice(slice.sequence(), slice.toA(), slice.toB(), state,
                receipt.consumedA(), receipt.consumedB(), refused, receipt.euA(), receipt.euB(),
                receipt.calibrationVersion(), slice.tick()));
        episode.progressTick = Math.max(episode.progressTick, tick);
        if (!episode.state.terminal() && episode.state != EpisodeState.DEFERRED) {
            EpisodeReason reason = override != null ? override : switch (receipt.outcome()) {
                case COMMITTED -> episode.ledger.pending() > 0 ? EpisodeReason.PARTIAL_COMMIT : EpisodeReason.COMMITTED;
                case ROLLED_BACK -> EpisodeReason.ROLLED_BACK;
                case REFUSED -> EpisodeReason.REFUSED;
            };
            EpisodeState target = settledTarget(episode, receipt.outcome());
            if (episode.state != target) {
                move(episode, target, reason, Mark.NONE);
            }
        } else if (episode.state == EpisodeState.DEFERRED) {
            episode.held = settledTarget(episode, receipt.outcome());
        }
        durable(episode);
        return new Ack(Ack.Outcome.APPLIED, receipt.outcome().name().toLowerCase(java.util.Locale.ROOT),
                episode.version);
    }

    /**
     * P7 or P8 could not proceed safely: hold the episode and its work until {@link #resumeDeferred}.
     *
     * @param id the episode
     * @param reason {@link EpisodeReason#BUDGET} or {@link EpisodeReason#REVISION}
     * @param now the simulation tick
     */
    public void defer(EpisodeId id, EpisodeReason reason, long now) {
        if (reason != EpisodeReason.BUDGET && reason != EpisodeReason.REVISION) {
            throw new IllegalArgumentException("a planner defers for BUDGET or REVISION; residency is the book's");
        }
        tick = now;
        Live episode = find(id);
        if (episode != null && !episode.state.terminal()) {
            defer(episode, reason, Mark.NONE);
            durable(episode);
            publish();
        }
    }

    /**
     * Clear a planner's deferral.
     *
     * @param id the episode
     * @param now the simulation tick
     */
    public void resumeDeferred(EpisodeId id, long now) {
        tick = now;
        Live episode = find(id);
        if (episode != null && episode.state == EpisodeState.DEFERRED
                && episode.deferReason != EpisodeReason.NONRESIDENT) {
            resume(episode);
            durable(episode);
            publish();
        }
    }

    /**
     * A ship retired (despawned, deleted, a match reset, a hangar recovery): every episode it takes part in ends
     * CANCELLED with its pending work released. A slice already reserved stays until P8 or reconciliation settles it.
     *
     * @param ship the ship
     * @param now the simulation tick
     */
    public void retire(ShipKey ship, long now) {
        authorizations.forget(ship);
        overlapGranted.remove(ship);
        end(ship, now, EpisodeReason.RETIRED);
    }

    /**
     * Forget a ship that is gone without a lifecycle event (the match crash sweep, an operator).
     *
     * @param ship the ship
     * @param now the simulation tick
     */
    public void forget(ShipKey ship, long now) {
        authorizations.forget(ship);
        end(ship, now, EpisodeReason.FORGOTTEN);
    }

    private void end(ShipKey ship, long now, EpisodeReason reason) {
        tick = now;
        continuations.keySet().removeIf(pair -> pair.a.equals(ship) || pair.b.map(ship::equals).orElse(false));
        boolean changed = false;
        for (Live episode : List.copyOf(episodes.values())) {
            if (episode.id.a().equals(ship) || episode.id.b().map(ship::equals).orElse(false)) {
                if (!episode.state.terminal()) {
                    cancel(episode, reason, Mark.NONE);
                    changed = true;
                }
            }
        }
        if (changed) {
            publish();
        }
    }

    /**
     * P10: the shards whose contents changed since they were last written.
     *
     * @return one write per changed shard; an empty one means delete it
     */
    public List<ShardWrite> drainDirty() {
        List<ShardWrite> writes = new ArrayList<>();
        for (ShipKey shard : dirty) {
            if (fenced.contains(shard)) {
                continue;
            }
            List<EpisodeRecord> records = new ArrayList<>(passThrough.getOrDefault(shard, List.of()));
            Map<EpisodeId, Long> versions = new HashMap<>();
            for (Live episode : episodes.values()) {
                if (episode.id.a().equals(shard)) {
                    records.add(episode.record());
                    versions.put(episode.id, episode.version);
                }
            }
            writes.add(new ShardWrite(shard, records, versions));
        }
        dirty.clear();
        return writes;
    }

    /**
     * A shard write failed: write it again next time.
     *
     * @param write the write
     */
    public void writeFailed(ShardWrite write) {
        dirty.add(write.ship());
    }

    /**
     * A shard write reached storage.
     *
     * @param write the write
     */
    public void written(ShardWrite write) {
        for (Map.Entry<EpisodeId, Long> entry : write.versions().entrySet()) {
            Live episode = episodes.get(entry.getKey());
            if (episode != null) {
                episode.persisted = Math.max(episode.persisted, entry.getValue());
            }
        }
    }

    /**
     * @param id an episode
     * @return the latest version of it that is on storage, {@code -1} when none is
     */
    public long durableVersion(EpisodeId id) {
        Live episode = find(id);
        return episode == null ? -1 : episode.persisted;
    }

    /** @return the immutable view other threads read */
    public Snapshot snapshot() {
        return snapshot;
    }

    /** @return retained opening evidence, or empty for an evicted or rehydrated episode */
    public Optional<Diagnostic> diagnostic(EpisodeId id) {
        Diagnostic diagnostic = diagnostics.get(id);
        if (diagnostic != null) {
            return Optional.of(diagnostic);
        }
        Optional<Diagnostic> fromA = diagnosticIn(recentByShip.get(id.a()), id);
        return fromA.isPresent() || id.b().isEmpty() ? fromA : diagnosticIn(recentByShip.get(id.b().get()), id);
    }

    private static Optional<Diagnostic> diagnosticIn(Deque<RecentDiagnostic> history, EpisodeId id) {
        if (history != null) {
            for (RecentDiagnostic item : history) {
                if (item.episode().id().equals(id)) {
                    return Optional.ofNullable(item.diagnostic());
                }
            }
        }
        return Optional.empty();
    }

    /** The bounded closed-episode history of a ship, oldest first. */
    public List<EpisodeRecord> recentOf(ShipKey ship) {
        Deque<RecentDiagnostic> history = recentByShip.get(ship);
        if (history == null) {
            return List.of();
        }
        return history.stream().map(RecentDiagnostic::episode).toList();
    }

    /**
     * Issue #676 (C9): the witness whose slip admitted an episode's newest slide work. A graze can part in the step
     * it slid, so by P7 the ship's latest witness may no longer be the sliding one; a scrape binds this one instead.
     *
     * @param id an episode
     * @return its newest sliding witness, empty when it has slid nowhere or is not live
     */
    public Optional<CollisionWitness> slideWitness(EpisodeId id) {
        Live episode = find(id);
        return episode == null ? Optional.empty() : Optional.ofNullable(episode.slideWitness);
    }

    /** The latest discovery decision for this ship, including refusals that opened no episode. */
    public Optional<CollisionWitnessTracker.Result> latestWitness(ShipKey ship) {
        return Optional.ofNullable(latestWitness.get(ship));
    }

    private void rememberWitness(ShipKey ship, CollisionWitnessTracker.Result result) {
        if (!latestWitness.containsKey(ship) && latestWitness.size() == MAX_WITNESS_SHIPS) {
            latestWitness.remove(latestWitness.keySet().iterator().next());
        }
        latestWitness.put(ship, result);
    }

    /** Register a server-thread observer. It observes decisions and must never affect them. */
    public void useEventObserver(Consumer<Event> observer) {
        eventObserver = Objects.requireNonNull(observer, "observer");
    }

    /** Register an observer for actual state transitions, not physics steps. */
    public void useTransitionObserver(Consumer<TransitionNotice> observer) {
        transitionObserver = Objects.requireNonNull(observer, "observer");
    }

    /** @return this boot's generation */
    public long generation() {
        return generation;
    }

    // --- internals -----------------------------------------------------------------------------------------------

    /** The live episode with exactly this identity (the map orders by generation and ordinal only). */
    private Live find(EpisodeId id) {
        Live episode = episodes.get(id);
        return episode != null && episode.id.equals(id) ? episode : null;
    }

    /** A change that must reach storage: the episode's shard is written at the next write. */
    private void durable(Live episode) {
        episode.touch();
        dirty.add(episode.id.a());
    }

    /** The state a settlement leaves, from the ledger alone. */
    private static EpisodeState settledTarget(Live episode, Receipt.Outcome outcome) {
        if (episode.ledger.reserved() > 0) {
            return EpisodeState.PLANNED;
        }
        if (episode.ledger.pending() == 0) {
            return episode.ledger.consumed() > 0 ? EpisodeState.COMMITTED : EpisodeState.VALIDATED;
        }
        return episode.ledger.consumed() > 0 ? EpisodeState.PARTIALLY_PENDING : EpisodeState.VALIDATED;
    }

    private void cancel(Live episode, EpisodeReason reason, Mark at) {
        long pending = episode.ledger.pending();
        if (pending > 0) {
            episode.ledger = episode.ledger.release(pending, reason == EpisodeReason.DORMANT_EXPIRED
                    ? ReleaseReason.DORMANT_EXPIRED : ReleaseReason.CANCELLED).orElseThrow();
        }
        if (episode.state == EpisodeState.DEFERRED) {
            episode.held = EpisodeState.CANCELLED;
        }
        move(episode, EpisodeState.CANCELLED, reason, at);
        PairKey pair = new PairKey(episode.id.a(), episode.id.b());
        if (live.remove(pair, episode)) {
            floor(pair, episode.watermark);
        }
        event(EventKind.CANCELLED, episode.id, pending, reason.name());
        durable(episode);
        retireIfFinished(episode);
    }

    /** A policy veto is neither hull damage nor evidence of energy drained from a shield bank. */
    public void refusePending(EpisodeId id) {
        releasePending(id, ReleaseReason.REFUSED);
    }

    void overloaded(EpisodeId id) {
        releasePending(id, ReleaseReason.BACKPRESSURE);
    }

    /** The original surface no longer exists. Never carry its friction credit onto a different surface. */
    void lostSlide(EpisodeRecord record, long spent) {
        retireSlide(record, spent, ReleaseReason.RESISTED);
    }

    /** A separated contact whose resident faces have no valid shear quote must not carry
     * its credit over to another encounter. The missing measurement is an explicit refusal.
     */
    void refuseSeparatedSlide(EpisodeRecord record, long spent) {
        if (record.separated()) { retireSlide(record, spent, ReleaseReason.REFUSED); }
    }

    private void retireSlide(EpisodeRecord record, long spent, ReleaseReason reason) {
        var episode = episodes.get(record.id());
        if (episode == null || !episode.ledger.equals(record.ledger()) || episode.progress.isPresent()
                || record.entries().stream().filter(e -> e.type() == EpisodeRecord.EntryType.IMPACT).count() > 1
                || spent < 0 || record.ledger().pending() > ImpactBudget.slideAdmitted(record) - spent) {
            return;
        }
        releasePending(record.id(), reason);
    }

    private void releasePending(EpisodeId id, ReleaseReason reason) {
        var episode = episodes.get(id);
        if (episode == null || episode.state.terminal() || episode.ledger.reserved() != 0) { return; }
        episode.progress = Optional.empty();
        episode.ledger = episode.ledger.release(episode.ledger.pending(), reason).orElseThrow();
        durable(episode);
        finishIfDone(episode, EpisodeReason.SEPARATED, Mark.NONE);
        publish();
    }

    void checkpoint(EpisodeId id, CrushProgress progress) {
        var episode = episodes.get(id);
        if (episode == null || episode.state.terminal() || episode.ledger.reserved() != 0) { return; }
        // Validate before changing the live object. A later publish must never be the first check.
        episode.record().withProgress(progress);
        episode.progress = Optional.of(progress);
        durable(episode);
    }

    /** End only this normal pulse. The independently admitted sliding credit stays available for shear. */
    void finishNormal(EpisodeId id, long allowance) {
        Live episode = episodes.get(id);
        if (episode == null || episode.state.terminal() || episode.ledger.reserved() != 0) { return; }
        var ledger = episode.ledger;
        long impact = episode.entries.stream().filter(e -> e.type() == EpisodeRecord.EntryType.IMPACT)
                .findFirst().map(e -> e.joules() - e.capped()).orElse(0L);
        episode.progress = Optional.empty();
        long returned = Math.max(0, impact - allowance - ledger.released(ReleaseReason.RESPONSE_LIMIT));
        long resisted = Math.max(0, Math.min(impact, allowance) - ledger.consumed()
                - ledger.released(ReleaseReason.RESISTED) - ledger.released(ReleaseReason.REFUSED));
        if (returned + resisted > ledger.pending()) { return; }
        episode.ledger = ledger.release(returned, ReleaseReason.RESPONSE_LIMIT).orElseThrow()
                .release(resisted, ReleaseReason.RESISTED).orElseThrow();
        durable(episode);
        finishIfDone(episode, EpisodeReason.SEPARATED, Mark.NONE);
        publish();
    }

    private void finishIfDone(Live episode, EpisodeReason reason, Mark at) {
        if (episode.state.terminal()) {
            retireIfFinished(episode);
            return;
        }
        if (episode.separated && episode.ledger.settled()) {
            if (episode.state == EpisodeState.DEFERRED) {
                episode.held = EpisodeState.CLOSED;
            }
            move(episode, EpisodeState.CLOSED, reason == EpisodeReason.SEPARATED ? reason : EpisodeReason.SEPARATED,
                    at);
            event(EventKind.CLOSED, episode.id, episode.ledger.consumed(), "every joule accounted for");
            durable(episode);
            retireIfFinished(episode);
        }
    }

    private void retireIfFinished(Live episode) {
        if (episode.state.terminal() && episode.ledger.reserved() == 0 && episodes.remove(episode.id) != null) {
            PairKey pair = new PairKey(episode.id.a(), episode.id.b());
            live.remove(pair, episode);
            // A reservation can be refused after separation. Do not let its provisional flag
            // suppress a real crash, or clear the newer continuation of another episode.
            if (episode.ledger.consumed() == 0) {
                continuations.computeIfPresent(pair, (key, value) -> value.episode().equals(episode.id) ? null : value);
            }
            EpisodeRecord record = episode.record();
            RecentDiagnostic item = new RecentDiagnostic(record, diagnostics.get(episode.id));
            remember(episode.id.a(), item);
            episode.id.b().ifPresent(ship -> remember(ship, item));
            recent.addLast(record);
            while (recent.size() > MAX_RECENT) {
                diagnostics.remove(recent.removeFirst().id());
            }
            dirty.add(episode.id.a());
            event(EventKind.RETIRED, episode.id, episode.ledger.consumed(), episode.state.name());
        }
    }

    private void remember(ShipKey ship, RecentDiagnostic item) {
        Deque<RecentDiagnostic> history = recentByShip.remove(ship);
        if (history == null) {
            if (recentByShip.size() == MAX_HISTORY_SHIPS) {
                recentByShip.remove(recentByShip.keySet().iterator().next());
            }
            history = new ArrayDeque<>();
        }
        recentByShip.put(ship, history);
        history.addLast(item);
        while (history.size() > MAX_RECENT_PER_SHIP) {
            history.removeFirst();
        }
    }

    private void defer(Live episode, EpisodeReason reason, Mark at) {
        if (episode.state == EpisodeState.DEFERRED) {
            episode.deferReason = reason;
            return;
        }
        EpisodeState held = episode.state;
        move(episode, EpisodeState.DEFERRED, reason, at);
        episode.held = held;
        episode.deferReason = reason;
        event(EventKind.DEFERRED, episode.id, episode.ledger.pending() + episode.ledger.reserved(), reason.name());
    }

    private void resume(Live episode) {
        EpisodeState target = episode.held;
        if (target == EpisodeState.PLANNED && episode.ledger.reserved() == 0) {
            target = episode.ledger.pending() > 0 ? EpisodeState.VALIDATED : EpisodeState.COMMITTED;
        }
        if (target == EpisodeState.DEFERRED || target.terminal()
                || target == EpisodeState.OBSERVED && episode.ledger.pending() > 0) {
            target = EpisodeState.VALIDATED;
        }
        move(episode, target, EpisodeReason.RESUMED, Mark.NONE);
        episode.deferReason = null;
        event(EventKind.RESUMED, episode.id, episode.ledger.pending(), target.name());
        finishIfDone(episode, EpisodeReason.SEPARATED, Mark.NONE);
    }

    private void move(Live episode, EpisodeState to, EpisodeReason reason, Mark at) {
        EpisodeState from = episode.state;
        if (from == to) {
            return;
        }
        if (!from.canMoveTo(to)) {
            throw new IllegalStateException(episode.id + " cannot move " + from + " -> " + to + " (" + reason + ")");
        }
        episode.state = to;
        if (to != EpisodeState.DEFERRED) {
            episode.held = to;
        }
        episode.sequence++;
        EpisodeRecord.Transition transition = new EpisodeRecord.Transition(
                episode.sequence, from, to, reason, tick, at);
        episode.history.addLast(transition);
        while (episode.history.size() > EpisodeRecord.MAX_HISTORY) {
            episode.history.removeFirst();
        }
        dirty.add(episode.id.a());
        episode.touch();
        notifyTransition(episode.id, transition);
    }

    private void notifyTransition(EpisodeId id, EpisodeRecord.Transition transition) {
        try {
            transitionObserver.accept(new TransitionNotice(id, transition));
        } catch (RuntimeException ignored) {
            // Diagnostics never decide the transaction.
        }
    }

    private void floor(PairKey pair, Mark mark) {
        floors.remove(pair);
        floors.put(pair, mark);
        while (floors.size() > MAX_FLOORS) {
            PairKey oldest = floors.keySet().iterator().next();
            floors.remove(oldest);
        }
    }

    private static int outstanding(Live episode) {
        int count = 0;
        for (Slice slice : episode.slices) {
            if (slice.state() == SliceState.RESERVED) {
                count++;
            }
        }
        return count;
    }

    private static void trimSlices(Live episode) {
        while (episode.slices.size() > EpisodeRecord.MAX_SLICES) {
            for (int i = 0; i < episode.slices.size(); i++) {
                if (episode.slices.get(i).state() != SliceState.RESERVED) {
                    episode.slices.remove(i);
                    break;
                }
            }
        }
    }

    private int liveCount() {
        int count = 0;
        for (Live episode : episodes.values()) {
            if (!episode.state.terminal()) {
                count++;
            }
        }
        return count;
    }

    private int liveCountOf(ShipKey ship) {
        int count = 0;
        for (Live episode : episodes.values()) {
            if (!episode.state.terminal()
                    && (episode.id.a().equals(ship) || episode.id.b().map(ship::equals).orElse(false))) {
                count++;
            }
        }
        return count;
    }

    private int unsettledCountOf(ShipKey ship, Live except) {
        int count = 0;
        for (Live episode : episodes.values()) {
            if (episode != except && !episode.ledger.settled()
                    && (episode.id.a().equals(ship) || episode.id.b().map(ship::equals).orElse(false))) {
                count++;
            }
        }
        return count;
    }

    private int unsettledCount(Live except) {
        int count = 0;
        for (Live episode : episodes.values()) {
            if (episode != except && !episode.ledger.settled()) {
                count++;
            }
        }
        return count;
    }

    private void event(EventKind kind, EpisodeId id, long joules, String detail) {
        stateVersion++;
        counts.merge(kind, 1L, Long::sum);
        Event event = new Event(tick, kind, Optional.ofNullable(id), joules, detail);
        events.addLast(event);
        while (events.size() > MAX_EVENTS) {
            events.removeFirst();
        }
        try {
            eventObserver.accept(event);
        } catch (RuntimeException ignored) {
            // An observer cannot break the authoritative collision transaction.
        }
    }

    private void publish() {
        Snapshot previous = snapshot;
        if (stateVersion == publishedVersion && previous != null) {
            // Nothing changed since the last snapshot: its immutable lists are reused, not copied.
            snapshot = new Snapshot(generation, tick, previous.open(), previous.recent(), previous.counts(),
                    previous.events(), fenced, lastObserveNanos, maxObserveNanos, previous.unsettledEpisodes());
            return;
        }
        publishedVersion = stateVersion;
        List<EpisodeRecord> open = new ArrayList<>(episodes.size());
        int unsettled = 0;
        for (Live episode : episodes.values()) {
            open.add(episode.record());
            if (!episode.ledger.settled()) {
                unsettled++;
            }
        }
        snapshot = new Snapshot(generation, tick, open, List.copyOf(recent), counts, List.copyOf(events), fenced,
                lastObserveNanos, maxObserveNanos, unsettled);
    }

    /** One episode's mutable working state; {@link #record()} is its immutable, validated value. */
    private final class Live {
        final EpisodeId id;
        ShipHandle a;
        Optional<ShipHandle> b;
        EpisodeState state;
        EpisodeState held;
        EpisodeReason deferReason;
        final List<EpisodeRecord.Patch> patches;
        final Mark first;
        Mark last;
        Mark watermark;
        int apart;
        long lastJudgedStep = -1;
        boolean separated;
        boolean armed = true;
        long pulses;
        long continuing;
        final List<EpisodeRecord.Entry> entries = new ArrayList<>();
        final List<Slice> slices = new ArrayList<>();
        long nextSlice = 1;
        WorkLedger ledger = WorkLedger.EMPTY;
        long sequence;
        final Deque<EpisodeRecord.Transition> history = new ArrayDeque<>();
        long openedTick;
        long progressTick;
        long dormantSince = -1;
        long version;
        long persisted = -1;
        /** The generation whose ship epochs {@link #a} and {@link #b} hold; 0 until this boot binds them. */
        long epochGeneration;
        /** How the episode was classified when it opened (Issue #664, B6); never reclassified. */
        Optional<CrushProgress> progress = Optional.empty();
        ContactAuthorization authorization = ContactAuthorization.LEGACY;
        /** Issue #676 (C9): the witness whose slip admitted the newest slide work; never persisted. */
        CollisionWitness slideWitness;
        /**
         * The closing speed whose work the episode holds (Issue #666, B8); NaN when not known (read back from a
         * save), which keeps a later re-contact a crash of its own.
         */
        double closingSpeed = Double.NaN;

        Live(EpisodeId id, ShipHandle a, Optional<ShipHandle> b, List<EpisodeRecord.Patch> patches, Mark at,
                long tick) {
            this.id = id;
            this.a = a;
            this.b = b;
            this.state = EpisodeState.OBSERVED;
            this.held = EpisodeState.OBSERVED;
            this.patches = List.copyOf(patches);
            this.first = at;
            this.last = at;
            this.watermark = at;
            this.openedTick = tick;
            this.progressTick = tick;
            this.sequence = 1;
            this.history.add(new EpisodeRecord.Transition(1, EpisodeState.OBSERVED, EpisodeState.OBSERVED,
                    EpisodeReason.OPENED, tick, at));
        }

        Live(EpisodeRecord record) {
            this.id = record.id();
            this.a = record.a();
            this.b = record.b();
            this.state = record.state();
            this.held = record.held();
            this.patches = record.patches();
            this.first = record.first();
            this.last = record.last();
            this.watermark = record.watermark();
            this.apart = 0;
            this.separated = record.separated();
            this.armed = record.armed();
            this.pulses = record.pulses();
            this.continuing = record.continuing();
            this.entries.addAll(record.entries());
            this.slices.addAll(record.slices());
            this.nextSlice = record.nextSlice();
            this.ledger = record.ledger();
            this.sequence = record.sequence();
            this.history.addAll(record.history());
            this.openedTick = record.openedTick();
            this.progressTick = record.progressTick();
            this.dormantSince = record.dormantSince();
            this.progress = record.progress();
            this.authorization = record.authorization();
            if (state == EpisodeState.DEFERRED) {
                deferReason = record.history().isEmpty() ? EpisodeReason.NONRESIDENT
                        : record.history().get(record.history().size() - 1).reason();
            }
        }

        void touch() {
            version++;
            stateVersion++;
        }

        /** Built afresh every time, so no view of the episode can be stale; its constructor checks every identity. */
        EpisodeRecord record() {
            return new EpisodeRecord(id, a, b, state, held, patches, first, last, watermark, apart, separated, armed,
                    pulses, continuing, entries, slices, nextSlice, ledger, sequence, List.copyOf(history),
                    openedTick, progressTick, dormantSince, authorization, progress);
        }
    }
}
