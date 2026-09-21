package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldClassification;
import dev.voidcraft.model.shield.ShieldDebugFace;
import dev.voidcraft.model.shield.ShieldDebugView;
import dev.voidcraft.model.shield.ShieldFault;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative six-region shield banks, versioned-frame hit classification, and dirty snapshots.
 *
 * <p>Classification is {@link ShieldClassifier}: bounded math against a cached frame. This class
 * owns frame bind after the P1 view is readable, the P7 plan, the P8 commit, and independent
 * per-region state. Clients never enter here through {@link ShieldCommands}.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldSystem implements ShipLifecycleListener, ShipStructureListener {

    /**
     * Unpowered default capacity until Issue #21 allocates real generation. One unit, not a
     * demo-looking 100 percent.
     */
    public static final double DEFAULT_CAPACITY = 1.0;

    private final ComponentRegistry emitters;
    private final Optional<BoundedCausalJournal> journal;
    private final Optional<ShipBlockPort> blocks;
    private final Map<ShipKey, ShieldBankSnapshot> banks = new LinkedHashMap<>();
    private final Map<ShipKey, BoundView> views = new LinkedHashMap<>();
    private final Map<ShipKey, ShieldHitResult> lastHit = new LinkedHashMap<>();
    private final Map<ShipKey, Long> nextHitSequence = new LinkedHashMap<>();
    private final Map<ShipKey, Long> bindVersions = new LinkedHashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    // Issue #109: ships whose block extent may have moved since their bank's field box was last
    // fitted. Populated from onStructureChanged (never sampling a block there, only recording the
    // key) and drained in ensureBank, so a stable ship's steady-state tick cost stays exactly the
    // containsKey/remove checks it already paid — refitting is bounded to ships a real structure
    // event actually named, never a per-tick scan.
    private final Set<ShipKey> needsGeometryRefit = new LinkedHashSet<>();
    private final List<ShieldHitResult> committedThisTick = new ArrayList<>();
    private Optional<TickStamp> currentTick = Optional.empty();
    private long publicationFailures;

    /**
     * @param emitters the live component registry used to validate emitter associations
     */
    public ShieldSystem(ComponentRegistry emitters) {
        this(emitters, Optional.empty());
    }

    /**
     * @param emitters the live component registry used to validate emitter associations
     * @param journal optional causal journal; empty skips appends
     */
    public ShieldSystem(ComponentRegistry emitters, Optional<BoundedCausalJournal> journal) {
        this(emitters, journal, Optional.empty());
    }

    /**
     * @param emitters the live component registry used to validate emitter associations
     * @param journal optional causal journal; empty skips appends
     * @param blocks optional block port; empty keeps every bank on {@link
     *     dev.voidcraft.model.shield.ShieldFieldGeometry#standard()} exactly as before Issue #109,
     *     present lets a bank's field box fit itself to the ship's own hull automatically
     */
    public ShieldSystem(
            ComponentRegistry emitters,
            Optional<BoundedCausalJournal> journal,
            Optional<ShipBlockPort> blocks) {
        this.emitters = Objects.requireNonNull(emitters, "emitters");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    /**
     * Installs or replaces a ship's bank from a snapshot (load, fixture). Does not bind a frame.
     * Emitter keys that fail live validation are dropped so a reload cannot resurrect a probe or
     * a missing component as an emitter.
     *
     * @param snapshot the bank
     */
    public void install(ShieldBankSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        ShieldBankSnapshot sanitized = sanitizeEmitters(snapshot);
        banks.put(sanitized.ship(), sanitized);
        dirty.add(sanitized.ship());
        retired.remove(sanitized.ship());
    }

    /**
     * Drops live state for a ship. Persisted files are the caller's problem.
     *
     * @param ship the ship
     */
    public void uninstall(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        banks.remove(ship);
        views.remove(ship);
        lastHit.remove(ship);
        nextHitSequence.remove(ship);
        bindVersions.remove(ship);
        dirty.remove(ship);
        needsGeometryRefit.remove(ship);
        retired.add(ship);
    }

    /**
     * Binds the P1-fixed frame this tick's classification must use.
     *
     * @param ship the incarnation
     * @param frameVersion the physics frame version
     * @param frame the transform
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void bindFrame(ShipHandle ship, long frameVersion, ShipFrame frame) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        views.put(ship.ship(), new BoundView(ship, frameVersion, frame));
    }

    /**
     * Drops the bound view, as unload or an epoch fence does.
     *
     * @param ship the ship
     */
    public void unbind(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        views.remove(ship);
    }

    /**
     * Classify an impact against the bound frame. Commits nothing.
     *
     * @param ship the incarnation the caller holds
     * @param expectedFrameVersion the version the interaction was computed against
     * @param impact world-space impact
     * @param incoming world-space incoming vector
     * @param normal world-space surface normal
     * @param cause why the hit is being resolved
     * @param causeRef compact provenance
     * @return a P7 plan, or a named fault
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public ShieldResult<ShieldHitPlan> resolve(
            ShipHandle ship,
            long expectedFrameVersion,
            WorldPoint impact,
            Optional<WorldVector> incoming,
            Optional<WorldVector> normal,
            ShieldHitCause cause,
            String causeRef) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(normal, "normal");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(causeRef, "causeRef");
        ShieldResult<BoundView> bound = boundView(ship, expectedFrameVersion);
        if (!bound.isAvailable()) {
            return ShieldResult.unavailable(bound.fault().orElseThrow());
        }
        if (!banks.containsKey(ship.ship())) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIELD_UNKNOWN, ship));
        }
        BoundView view = bound.orElseThrow();
        ShieldResult<ShieldClassification> classified = ShieldClassifier.classify(
                banks.get(ship.ship()).geometry(), view.frame(), impact, incoming, normal);
        if (!classified.isAvailable()) {
            return ShieldResult.unavailable(classified.fault().orElseThrow());
        }
        return ShieldResult.of(new ShieldHitPlan(
                ship, classified.orElseThrow(), view.frameVersion(), cause, causeRef));
    }

    /**
     * Commits a P7 plan: records the hit, journals it, and retains it for P9 projection.
     *
     * @param ship the incarnation
     * @param plan the P7 plan
     * @param tick the committing tick
     * @return the committed result
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ShieldHitResult> commit(ShipHandle ship, ShieldHitPlan plan, TickStamp tick) {
        ShieldResult<HitTransaction> applied = applyHitTransaction(ship, plan, tick);
        if (!applied.isAvailable()) {
            return ShieldResult.unavailable(applied.fault().orElseThrow());
        }
        HitTransaction transaction = applied.orElseThrow();
        publishHitTransaction(transaction);
        return ShieldResult.of(transaction.result());
    }

    /** Applies reversible hit state without publishing causal feedback. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<HitTransaction> applyHitTransaction(
            ShipHandle ship, ShieldHitPlan plan, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        ShieldResult<Boolean> valid = validateCommit(ship, plan);
        if (!valid.isAvailable()) {
            return ShieldResult.unavailable(valid.fault().orElseThrow());
        }
        Optional<Long> previousSequence = Optional.ofNullable(nextHitSequence.get(ship.ship()));
        if (previousSequence.orElse(0L) == Long.MAX_VALUE) {
            throw new IllegalStateException("shield hit sequence exhausted for " + ship.ship());
        }
        Optional<ShieldHitResult> previousLast = Optional.ofNullable(lastHit.get(ship.ship()));
        Optional<TickStamp> previousTick = currentTick;
        List<ShieldHitResult> previousCommitted = List.copyOf(committedThisTick);
        long sequence = previousSequence.orElse(0L) + 1L;
        ShieldClassification classification = plan.classification();
        ShieldHitResult result = new ShieldHitResult(
                ship,
                classification.region(),
                classification.localImpact(),
                plan.frameVersion(),
                tick,
                classification.localIncoming(),
                classification.localNormal(),
                classification.occupancy(),
                plan.cause(),
                plan.causeRef(),
                sequence);
        advanceTick(tick);
        nextHitSequence.put(ship.ship(), sequence);
        lastHit.put(ship.ship(), result);
        committedThisTick.add(result);
        return ShieldResult.of(new HitTransaction(
                this,
                plan,
                result,
                previousSequence,
                previousLast,
                previousTick,
                previousCommitted));
    }

    /** Restores a reversible hit application that has not been published. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void rollbackHitTransaction(HitTransaction transaction) {
        requireActive(transaction);
        ShipKey ship = transaction.result().ship().ship();
        if (!transaction.result().equals(lastHit.get(ship))
                || nextHitSequence.getOrDefault(ship, 0L) != transaction.result().sequence()) {
            throw new IllegalStateException("shield hit transaction is no longer the live head");
        }
        restore(nextHitSequence, ship, transaction.previousSequence);
        restore(lastHit, ship, transaction.previousLast);
        currentTick = transaction.previousTick;
        committedThisTick.clear();
        committedThisTick.addAll(transaction.previousCommitted);
        transaction.active = false;
    }

    /** Publishes feedback for a hit only after its enclosing composite transaction succeeds. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void publishHitTransaction(HitTransaction transaction) {
        requireActive(transaction);
        ShieldHitResult result = transaction.result();
        ShieldHitPlan plan = transaction.plan;
        try {
            journal.ifPresent(active -> active.append(new BoundedCausalJournal.Draft(
                    result.ship().ship(),
                    result.sourceTick(),
                    CausalKind.SHIELD_HIT,
                    plan.causeRef(),
                    InvalidationTopic.SHIELD_STATE,
                    Optional.empty(),
                    Optional.empty(),
                    0L,
                    result.sequence(),
                    new CausalOutcome.ShieldHit(
                            result.region(), plan.frameVersion(), result.occupancy()),
                    Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC,
                            CausalConsumer.TEST),
                    CausalSeverity.INFO)));
        } catch (RuntimeException failed) {
            publicationFailures = publicationFailures == Long.MAX_VALUE
                    ? Long.MAX_VALUE : publicationFailures + 1L;
        }
        transaction.active = false;
    }

    /** Pure P8 preflight used by an outer transaction before it changes hull state. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<Boolean> validateCommit(ShipHandle ship, ShieldHitPlan plan) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(plan, "plan");
        if (!plan.ship().equals(ship)) {
            if (plan.ship().ship().equals(ship.ship())) {
                return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EPOCH_SUPERSEDED, ship));
            }
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIELD_UNKNOWN, ship));
        }
        ShieldResult<BoundView> bound = boundView(ship, plan.frameVersion());
        if (!bound.isAvailable()) {
            return ShieldResult.unavailable(bound.fault().orElseThrow());
        }
        if (!banks.containsKey(ship.ship())) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIELD_UNKNOWN, ship));
        }
        return ShieldResult.of(Boolean.TRUE);
    }

    /**
     * Replaces one region's independent base state.
     *
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param state the new region state
     * @return the updated snapshot
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ShieldBankSnapshot> replaceRegion(
            ShipKey ship, long expectedRevision, ShieldRegionState state) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        ShieldResult<ShieldBankSnapshot> current = requireBank(ship, expectedRevision);
        if (!current.isAvailable()) {
            return current;
        }
        return replaceRegions(current.orElseThrow(), Map.of(state.region(), state));
    }

    /**
     * Replaces several regions' independent state under one revision bump.
     *
     * <p>Issue #21's power commit rewrites up to six regions per active ship per tick; six
     * separate {@link #replaceRegion} calls would burn six revisions and six dirty marks for one
     * coherent commit. Commands ingest desired state in P3; the power step commits in P8.
     *
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param replacements the new region states, keyed by their own region
     * @return the updated snapshot
     */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P8_COMMIT})
    public ShieldResult<ShieldBankSnapshot> replaceRegions(
            ShipKey ship, long expectedRevision, Map<ShieldRegion, ShieldRegionState> replacements) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(replacements, "replacements");
        for (Map.Entry<ShieldRegion, ShieldRegionState> entry : replacements.entrySet()) {
            if (entry.getValue().region() != entry.getKey()) {
                throw new IllegalArgumentException(
                        "region " + entry.getKey() + " carries state for "
                                + entry.getValue().region());
            }
        }
        ShieldResult<ShieldBankSnapshot> current = requireBank(ship, expectedRevision);
        if (!current.isAvailable()) {
            return current;
        }
        return replaceRegions(current.orElseThrow(), replacements);
    }

    /** Applies a reversible region replacement for an enclosing P8 transaction. */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<RegionTransaction> applyRegionTransaction(
            ShipKey ship, long expectedRevision, Map<ShieldRegion, ShieldRegionState> replacements) {
        boolean dirtyBefore = dirty.contains(Objects.requireNonNull(ship, "ship"));
        ShieldResult<ShieldBankSnapshot> previous = requireBank(ship, expectedRevision);
        if (!previous.isAvailable()) {
            return ShieldResult.unavailable(previous.fault().orElseThrow());
        }
        ShieldResult<ShieldBankSnapshot> replaced = replaceRegions(
                ship, expectedRevision, replacements);
        if (!replaced.isAvailable()) {
            return ShieldResult.unavailable(replaced.fault().orElseThrow());
        }
        return ShieldResult.of(new RegionTransaction(
                this, previous.orElseThrow(), replaced.orElseThrow(), dirtyBefore));
    }

    /** Restores a reversible bank replacement that has not been completed. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void rollbackRegionTransaction(RegionTransaction transaction) {
        requireActive(transaction);
        if (!transaction.after.equals(banks.get(transaction.after.ship()))) {
            throw new IllegalStateException("shield region transaction is no longer the live head");
        }
        banks.put(transaction.before.ship(), transaction.before);
        if (transaction.dirtyBefore) {
            dirty.add(transaction.before.ship());
        } else {
            dirty.remove(transaction.before.ship());
        }
        transaction.active = false;
    }

    /** Makes a reversible bank replacement final after the outer transaction commits. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void completeRegionTransaction(RegionTransaction transaction) {
        requireActive(transaction);
        transaction.active = false;
    }

    public long publicationFailures() {
        return publicationFailures;
    }

    /**
     * Associates emitters with a region. Each key must exist, belong to the ship, and declare
     * {@link ShieldEmitterTypes#SHIELD_EMITTER}.
     *
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param region the face
     * @param keys emitter keys
     * @return the updated snapshot
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ShieldBankSnapshot> setEmitters(
            ShipKey ship, long expectedRevision, ShieldRegion region, List<ComponentKey> keys) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(keys, "keys");
        ShieldResult<ShieldBankSnapshot> current = requireBank(ship, expectedRevision);
        if (!current.isAvailable()) {
            return current;
        }
        for (ComponentKey key : keys) {
            Objects.requireNonNull(key, "emitter");
            ComponentResult<ComponentRecord> found = emitters.get(key, ship);
            if (!found.isAvailable()) {
                return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EMITTER_INVALID));
            }
            ComponentRecord record = found.orElseThrow();
            if (!emitters.capabilitiesOf(record).contains(ShieldEmitterTypes.SHIELD_EMITTER)) {
                return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EMITTER_INVALID));
            }
            // An emitter feeding two regions would let one delivered watt charge both: the
            // Issue #21 power step reads each emitter's served watts once per associated region.
            for (ShieldRegion other : ShieldRegion.values()) {
                if (other != region
                        && current.orElseThrow().region(other).emitters().contains(key)) {
                    return ShieldResult.unavailable(
                            ShieldFault.of(ShieldFaultCode.EMITTER_INVALID));
                }
            }
        }
        ShieldRegionState previous = current.orElseThrow().region(region);
        ShieldRegionState next = new ShieldRegionState(
                region,
                previous.capacity(),
                previous.charge(),
                previous.enabled(),
                previous.collapsed(),
                previous.frequency(),
                keys,
                previous.heat(),
                previous.overcharge(),
                previous.overchargeStress(),
                previous.tripTicksRemaining(),
                previous.recoveryTicksRemaining(),
                previous.overchargeTargetPermille(),
                previous.targetFrequencyDeciGhz(),
                previous.modulationPhaseTicks(),
                previous.reinforcementPermille());
        return replaceRegions(current.orElseThrow(), Map.of(region, next));
    }

    /**
     * Replaces field geometry. Classification of later hits uses the new box; past hits are kept.
     *
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param geometry the new box
     * @return the updated snapshot
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ShieldResult<ShieldBankSnapshot> setGeometry(
            ShipKey ship, long expectedRevision, ShieldFieldGeometry geometry) {
        Objects.requireNonNull(geometry, "geometry");
        ShieldResult<ShieldBankSnapshot> current = requireBank(ship, expectedRevision);
        if (!current.isAvailable()) {
            return current;
        }
        ShieldBankSnapshot previous = current.orElseThrow();
        ShieldBankSnapshot next = new ShieldBankSnapshot(
                ship, previous.revision() + 1L, geometry, previous.regions());
        banks.put(ship, next);
        dirty.add(ship);
        return ShieldResult.of(next);
    }

    /**
     * The live bank, if installed.
     *
     * @param ship the ship
     * @return the snapshot or {@code SHIELD_UNKNOWN}
     */
    public ShieldResult<ShieldBankSnapshot> snapshot(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShieldBankSnapshot snapshot = banks.get(ship);
        if (snapshot == null) {
            return ShieldResult.unavailable(ShieldFaultCode.SHIELD_UNKNOWN);
        }
        return ShieldResult.of(snapshot);
    }

    /**
     * Derived debug faces from the bound frame. Not a source of region assignment.
     *
     * @param ship the incarnation
     * @return the view, or a bind/bank fault
     */
    public ShieldResult<ShieldDebugView> debugView(ShipHandle ship) {
        Objects.requireNonNull(ship, "ship");
        BoundView view = views.get(ship.ship());
        if (view == null) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIP_NOT_LOADED, ship));
        }
        if (!view.handle().equals(ship)) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EPOCH_SUPERSEDED, ship));
        }
        ShieldBankSnapshot bank = banks.get(ship.ship());
        if (bank == null) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIELD_UNKNOWN, ship));
        }
        List<ShieldDebugFace> faces = ShieldClassifier.debugFaces(bank.geometry(), view.frame());
        return ShieldResult.of(new ShieldDebugView(ship, view.frameVersion(), faces));
    }

    /**
     * The last committed hit for a ship, if any this process.
     *
     * @param ship the ship
     * @return the hit
     */
    public Optional<ShieldHitResult> lastHit(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return Optional.ofNullable(lastHit.get(ship));
    }

    /**
     * Hits committed on the current tick, for P9 projection. Empty when idle.
     *
     * @return committed hits in order
     */
    @CalledIn(TickPhase.P9_DERIVE_REPLICATION)
    public List<ShieldHitResult> committedThisTick() {
        return List.copyOf(committedThisTick);
    }

    /**
     * Dirty banks since the last acknowledgement. Idle ships are absent.
     *
     * @return snapshots to persist
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public List<ShieldBankSnapshot> snapshotDirty() {
        if (dirty.isEmpty()) {
            return List.of();
        }
        List<ShieldBankSnapshot> snapshots = new ArrayList<>(dirty.size());
        for (ShipKey ship : dirty) {
            ShieldBankSnapshot snapshot = banks.get(ship);
            if (snapshot != null) {
                snapshots.add(snapshot);
            }
        }
        return List.copyOf(snapshots);
    }

    /**
     * Clears dirty bits for ships whose snapshot revision still matches.
     *
     * @param acknowledged the snapshots that were written
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void acknowledge(List<ShieldBankSnapshot> acknowledged) {
        Objects.requireNonNull(acknowledged, "acknowledged");
        for (ShieldBankSnapshot snapshot : acknowledged) {
            ShieldBankSnapshot live = banks.get(snapshot.ship());
            if (live != null && live.revision() == snapshot.revision()) {
                dirty.remove(snapshot.ship());
            }
        }
    }

    /**
     * Clears per-tick committed hits when the server tick advances, including idle ticks that
     * commit nothing.
     *
     * @param tick the tick that is starting
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void beginTick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        if (currentTick.isEmpty() || !currentTick.get().equals(tick)) {
            committedThisTick.clear();
            currentTick = Optional.of(tick);
        }
    }

    /**
     * Ensures a default bank exists for every {@code ACTIVE} ship and binds {@code frameOf} for
     * this tick. Legal from P2 onward, after the P1 physics view is fixed.
     *
     * @param directory the active set
     * @param state the P1-fixed transforms
     * @param tick the current tick
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void bindActiveFrames(ShipDirectory directory, ShipStatePort state, TickStamp tick) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(state, "state");
        beginTick(tick);
        for (ShipHandle ship : directory.activeShips()) {
            ensureBank(ship);
            var frame = state.frameOf(ship);
            if (!frame.isAvailable()) {
                unbind(ship.ship());
                continue;
            }
            long version = bindVersions.merge(ship.ship(), 1L, Long::sum);
            bindFrame(ship, version, frame.orElseThrow());
        }
    }

    /**
     * The frame version last bound for this incarnation, if any.
     *
     * @param ship the incarnation
     * @return the version
     */
    public Optional<Long> boundFrameVersion(ShipHandle ship) {
        Objects.requireNonNull(ship, "ship");
        BoundView view = views.get(ship.ship());
        if (view == null || !view.handle().equals(ship)) {
            return Optional.empty();
        }
        return Optional.of(view.frameVersion());
    }

    /**
     * Ships whose banks were uninstalled and whose files should be deleted.
     *
     * @return retired keys since the last acknowledgement
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public Set<ShipKey> retired() {
        return Set.copyOf(retired);
    }

    /**
     * Clears retirement bits after the store deleted those files.
     *
     * @param acknowledged the ships whose files were removed
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void acknowledgeRetirement(Set<ShipKey> acknowledged) {
        Objects.requireNonNull(acknowledged, "acknowledged");
        retired.removeAll(acknowledged);
    }

    /**
     * Installs a default bank on discover, unbinds on the lifecycle fence, uninstalls on retire.
     * Does not call the Ship API.
     *
     * @param transition the observed movement
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey key = transition.after().ship();
        if (transition.to() == ShipLifecycleState.DISCOVERED
                || transition.to() == ShipLifecycleState.ACTIVE) {
            ensureBank(transition.after());
        }
        if (transition.runsLifecycleFence()) {
            unbind(key);
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            uninstall(key);
        }
    }

    private ShieldResult<BoundView> boundView(ShipHandle ship, long expectedFrameVersion) {
        BoundView view = views.get(ship.ship());
        if (view == null) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.SHIP_NOT_LOADED, ship));
        }
        if (!view.handle().equals(ship)) {
            return ShieldResult.unavailable(ShieldFault.of(ShieldFaultCode.EPOCH_SUPERSEDED, ship));
        }
        if (view.frameVersion() != expectedFrameVersion) {
            return ShieldResult.unavailable(
                    ShieldFault.of(ShieldFaultCode.FRAME_VERSION_MISMATCH, ship));
        }
        return ShieldResult.of(view);
    }

    private ShieldResult<ShieldBankSnapshot> requireBank(ShipKey ship, long expectedRevision) {
        ShieldBankSnapshot snapshot = banks.get(ship);
        if (snapshot == null) {
            return ShieldResult.unavailable(ShieldFaultCode.SHIELD_UNKNOWN);
        }
        if (snapshot.revision() != expectedRevision) {
            return ShieldResult.unavailable(ShieldFaultCode.STALE_REVISION);
        }
        return ShieldResult.of(snapshot);
    }

    private ShieldResult<ShieldBankSnapshot> replaceRegions(
            ShieldBankSnapshot previous, Map<ShieldRegion, ShieldRegionState> replacements) {
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(previous.regions());
        regions.putAll(replacements);
        ShieldBankSnapshot next = new ShieldBankSnapshot(
                previous.ship(), Math.addExact(previous.revision(), 1L), previous.geometry(), regions);
        banks.put(previous.ship(), next);
        dirty.add(previous.ship());
        return ShieldResult.of(next);
    }

    private void advanceTick(TickStamp tick) {
        beginTick(tick);
    }

    /**
     * Creates a ship's bank on first sight, fitted to its hull when the extent is already known,
     * and drains a pending refit for an existing bank whose hull changed since it was last fitted.
     *
     * <p>Issue #109: a newly created bank tries {@link #fittedGeometry} once; a hull not yet
     * resolved (no block port, or the extent genuinely unavailable) keeps {@link
     * dev.voidcraft.model.shield.ShieldFieldGeometry#standard()} and is queued for a retry exactly
     * like a structure-changed ship is, so it self-corrects the first tick its extent answers rather
     * than staying wrong forever. A ship whose fit already succeeded and whose hull has not changed
     * since costs one {@code Map#get} and one {@code Set#remove} that both return negatively — no
     * extent read, no allocation.
     */
    private void ensureBank(ShipHandle ship) {
        ShipKey key = ship.ship();
        ShieldBankSnapshot bank = banks.get(key);
        if (bank == null) {
            Optional<ShieldFieldGeometry> fitted = fittedGeometry(ship);
            ShieldBankSnapshot charged = ShieldBankSnapshot.charged(key, DEFAULT_CAPACITY);
            install(fitted
                    .map(geometry -> new ShieldBankSnapshot(
                            key, charged.revision(), geometry, charged.regions()))
                    .orElse(charged));
            if (fitted.isEmpty() && blocks.isPresent()) {
                needsGeometryRefit.add(key);
            }
            return;
        }
        if (needsGeometryRefit.remove(key)) {
            Optional<ShieldFieldGeometry> fitted = fittedGeometry(ship);
            if (fitted.isEmpty()) {
                needsGeometryRefit.add(key);
            } else if (!fitted.get().equals(bank.geometry())) {
                install(new ShieldBankSnapshot(key, bank.revision() + 1L, fitted.get(), bank.regions()));
            }
        }
    }

    /**
     * Fits a field box to {@code ship}'s current block extent, or empty when there is no block port
     * or the extent is not yet answerable — the same best-effort-by-design fallback {@code
     * DevFixtureRig}'s fitting used before this arithmetic moved to {@link
     * dev.voidcraft.model.shield.ShieldFieldGeometry#fittedTo}.
     */
    private Optional<ShieldFieldGeometry> fittedGeometry(ShipHandle ship) {
        if (blocks.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<BlockRegion> extent = blocks.get().extentOf(ship);
        if (!extent.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(ShieldFieldGeometry.fittedTo(extent.orElseThrow(), ShieldFieldGeometry.standard()));
    }

    /**
     * Records that a ship's hull may have moved since its bank's field box was fitted. Coalesces a
     * bounded obligation and returns; the actual refit happens from {@link #ensureBank}, never a
     * block sample here.
     *
     * @param change what changed, and where
     */
    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Objects.requireNonNull(change, "change");
        if (blocks.isPresent()) {
            needsGeometryRefit.add(change.ship().ship());
        }
    }

    private ShieldBankSnapshot sanitizeEmitters(ShieldBankSnapshot snapshot) {
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(snapshot.regions());
        boolean changed = false;
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = regions.get(region);
            List<ComponentKey> kept = new ArrayList<>(state.emitters().size());
            for (ComponentKey key : state.emitters()) {
                ComponentResult<ComponentRecord> found = emitters.get(key, snapshot.ship());
                if (!found.isAvailable()) {
                    changed = true;
                    continue;
                }
                if (!emitters.capabilitiesOf(found.orElseThrow()).contains(ShieldEmitterTypes.SHIELD_EMITTER)) {
                    changed = true;
                    continue;
                }
                kept.add(key);
            }
            if (kept.size() != state.emitters().size()) {
                regions.put(region, new ShieldRegionState(
                        region,
                        state.capacity(),
                        state.charge(),
                        state.enabled(),
                        state.collapsed(),
                        state.frequency(),
                        kept,
                        state.heat(),
                        state.overcharge(),
                        state.overchargeStress(),
                        state.tripTicksRemaining(),
                        state.recoveryTicksRemaining(),
                        state.overchargeTargetPermille(),
                        state.targetFrequencyDeciGhz(),
                        state.modulationPhaseTicks(),
                        state.reinforcementPermille()));
            }
        }
        if (!changed) {
            return snapshot;
        }
        return new ShieldBankSnapshot(
                snapshot.ship(), Math.addExact(snapshot.revision(), 1L), snapshot.geometry(), regions);
    }

    private record BoundView(ShipHandle handle, long frameVersion, ShipFrame frame) {
    }

    private void requireActive(HitTransaction transaction) {
        if (transaction == null || transaction.owner != this || !transaction.active) {
            throw new IllegalArgumentException("inactive or foreign shield hit transaction");
        }
    }

    private void requireActive(RegionTransaction transaction) {
        if (transaction == null || transaction.owner != this || !transaction.active) {
            throw new IllegalArgumentException("inactive or foreign shield region transaction");
        }
    }

    private static <T> void restore(Map<ShipKey, T> values, ShipKey ship, Optional<T> previous) {
        if (previous.isPresent()) {
            values.put(ship, previous.orElseThrow());
        } else {
            values.remove(ship);
        }
    }

    /** Opaque undo token for one applied, unpublished shield classification. */
    public static final class HitTransaction {
        private final ShieldSystem owner;
        private final ShieldHitPlan plan;
        private final ShieldHitResult result;
        private final Optional<Long> previousSequence;
        private final Optional<ShieldHitResult> previousLast;
        private final Optional<TickStamp> previousTick;
        private final List<ShieldHitResult> previousCommitted;
        private boolean active = true;

        private HitTransaction(
                ShieldSystem owner,
                ShieldHitPlan plan,
                ShieldHitResult result,
                Optional<Long> previousSequence,
                Optional<ShieldHitResult> previousLast,
                Optional<TickStamp> previousTick,
                List<ShieldHitResult> previousCommitted) {
            this.owner = owner;
            this.plan = plan;
            this.result = result;
            this.previousSequence = previousSequence;
            this.previousLast = previousLast;
            this.previousTick = previousTick;
            this.previousCommitted = previousCommitted;
        }

        public ShieldHitResult result() {
            return result;
        }
    }

    /** Opaque undo token for one applied shield-bank replacement. */
    public static final class RegionTransaction {
        private final ShieldSystem owner;
        private final ShieldBankSnapshot before;
        private final ShieldBankSnapshot after;
        private final boolean dirtyBefore;
        private boolean active = true;

        private RegionTransaction(
                ShieldSystem owner,
                ShieldBankSnapshot before,
                ShieldBankSnapshot after,
                boolean dirtyBefore) {
            this.owner = owner;
            this.before = before;
            this.after = after;
            this.dirtyBefore = dirtyBefore;
        }
    }
}
