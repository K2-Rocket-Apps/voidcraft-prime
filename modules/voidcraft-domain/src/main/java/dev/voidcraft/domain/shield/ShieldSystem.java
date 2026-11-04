package dev.voidcraft.domain.shield;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldBoundary;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldClassification;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldDebugFace;
import dev.voidcraft.model.shield.ShieldDebugView;
import dev.voidcraft.model.shield.ShieldEmitterMount;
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
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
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
public final class ShieldSystem
        implements ShipLifecycleListener, ShipStructureListener, ComponentListener {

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
    private ShieldBubbleBoundsIndex bubbleBounds = ShieldBubbleBoundsIndex.of(List.of());
    private boolean bubbleBoundsDirty = true;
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
    // Issue #131: ships with a physically-discovered emitter added, removed, or moved to another
    // ship since region membership was last reconciled. Populated only from onComponentEvent
    // (never sampling a component there, only recording the key) and drained in ensureBank
    // alongside a geometry refit, so a ship whose emitters are unchanged costs exactly the
    // containsKey/remove checks it already paid for geometry — reassociation is bounded to ships
    // an emitter event actually named, never a per-tick scan of every live emitter.
    private final Set<ShipKey> emittersDirty = new LinkedHashSet<>();
    // ADR-0048 Amendment 1: the face of the hull each physically placed emitter is on, by its cell, read from the
    // blocks around it when a player placed it; empty for one a player did not place (a generated hull's, an older
    // world's), which serves the face its position implies. Read once per emitter and kept until a structure change
    // within ShieldEmitterMount.RADIUS of it, so a reconcile a distant hull extension triggers reads no block again.
    // Bounded by the ship's own emitter count.
    private final Map<ShipKey, Map<BlockCell, Optional<ShieldRegion>>> emitterMounts = new LinkedHashMap<>();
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
        bubbleBoundsDirty = true;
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
        bubbleBoundsDirty = true;
        lastHit.remove(ship);
        nextHitSequence.remove(ship);
        bindVersions.remove(ship);
        dirty.remove(ship);
        needsGeometryRefit.remove(ship);
        emittersDirty.remove(ship);
        emitterMounts.remove(ship);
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
        bubbleBoundsDirty = true;
    }

    /**
     * Drops the bound view, as unload or an epoch fence does.
     *
     * @param ship the ship
     */
    public void unbind(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        views.remove(ship);
        bubbleBoundsDirty = true;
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
     * Resolves a physical primary interaction at the active field boundary.
     *
     * <p>Unlike {@link #resolve}, this accepts the interaction's origin as well as its damaging
     * point. The model boundary decides whether the segment actually entered the envelope and,
     * when it did, returns the exact face-entry classification. A missing bank or an origin inside
     * the field (inside both its bubble and its box, {@link ShieldBoundary}) is an ordinary
     * no-intercept answer, not a shield fault.</p>
     *
     * @param ship target incarnation
     * @param expectedFrameVersion frame used to author the interaction
     * @param origin physical source or blast origin in world space
     * @param impact damaging point on the target path
     * @param cause why the interaction is being resolved
     * @param causeRef compact provenance
     * @return a field-entry plan when the path crossed inward, otherwise empty
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public ShieldResult<Optional<ShieldHitPlan>> resolveBoundary(
            ShipHandle ship,
            long expectedFrameVersion,
            WorldPoint origin,
            WorldPoint impact,
            ShieldHitCause cause,
            String causeRef) {
        return resolveBoundary(ship, expectedFrameVersion, origin, impact, cause, causeRef, false);
    }

    /** Allows a physical explosion inside the visible bubble to bypass its collision surface. */
    public ShieldResult<Optional<ShieldHitPlan>> resolveBoundary(
            ShipHandle ship,
            long expectedFrameVersion,
            WorldPoint origin,
            WorldPoint impact,
            ShieldHitCause cause,
            String causeRef,
            boolean visibleBubbleInteriorBypasses) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(causeRef, "causeRef");
        ShieldResult<BoundView> bound = boundView(ship, expectedFrameVersion);
        if (!bound.isAvailable()) {
            return ShieldResult.unavailable(bound.fault().orElseThrow());
        }
        ShieldBankSnapshot bank = banks.get(ship.ship());
        if (bank == null) {
            return ShieldResult.of(Optional.empty());
        }
        BoundView view = bound.orElseThrow();
        ShieldResult<Optional<ShieldClassification>> crossing = ShieldBoundary.externalCrossing(
                bank.geometry(), view.frame(), origin, impact, visibleBubbleInteriorBypasses);
        if (!crossing.isAvailable()) {
            return ShieldResult.unavailable(crossing.fault().orElseThrow());
        }
        return ShieldResult.of(crossing.orElseThrow().map(classification -> new ShieldHitPlan(
                ship, classification, view.frameVersion(), cause, causeRef)));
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
                ship, previous.revision() + 1L, geometry, previous.regions(), previous.colour());
        banks.put(ship, next);
        bubbleBoundsDirty = true;
        dirty.add(ship);
        return ShieldResult.of(next);
    }

    /**
     * Sets the colour the crew has chosen for the ship's bubble (ADR-0063 D13).
     *
     * <p>A bank mutation like any other: the revision advances and the bank is marked dirty, so the
     * choice persists with the bank and the next impact carries it. Nothing that classifies,
     * absorbs or collapses reads the colour. Callers gate origin; see
     * {@link ShieldPowerSystem#setColour}.
     *
     * @param ship the ship
     * @param expectedRevision the revision last observed
     * @param colour the colour
     * @return the updated snapshot
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public ShieldResult<ShieldBankSnapshot> setColour(
            ShipKey ship, long expectedRevision, ShieldColour colour) {
        Objects.requireNonNull(colour, "colour");
        ShieldResult<ShieldBankSnapshot> current = requireBank(ship, expectedRevision);
        if (!current.isAvailable()) {
            return current;
        }
        ShieldBankSnapshot previous = current.orElseThrow();
        ShieldBankSnapshot next = new ShieldBankSnapshot(
                ship, Math.addExact(previous.revision(), 1L), previous.geometry(), previous.regions(), colour);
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
     * Where each ship's field stands and which of its faces would absorb a strike now, for a shot
     * deciding what its path meets first. A face holds while it has an emitter, is enabled, is not
     * collapsed and carries charge; a ship with no bank, or with no emitter on any face, has no field
     * a shot can meet.
     *
     * @return the lookup, reading the live banks each time it is asked
     */
    public dev.voidcraft.domain.ship.ShieldFieldLookup fieldLookup() {
        return new dev.voidcraft.domain.ship.ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                ShieldBankSnapshot bank = banks.get(ship);
                if (bank == null) {
                    return Optional.empty();
                }
                java.util.EnumSet<ShieldRegion> holding = java.util.EnumSet.noneOf(ShieldRegion.class);
                boolean shielded = false;
                for (ShieldRegionState state : bank.regions().values()) {
                    // A face without an emitter is an unpowered placeholder, not a field.
                    if (state.emitters().isEmpty()) {
                        continue;
                    }
                    shielded = true;
                    if (state.enabled() && !state.collapsed() && state.charge() > 0.0) {
                        holding.add(state.region());
                    }
                }
                return shielded ? Optional.of(new Field(bank.geometry(), holding)) : Optional.empty();
            }

            @Override
            public Optional<List<ShipHandle>> candidates(WorldAabb box) {
                if (bubbleBoundsDirty) {
                    rebuildBubbleBounds();
                }
                return Optional.of(bubbleBounds.intersecting(box));
            }
        };
    }

    private void rebuildBubbleBounds() {
        List<ShieldBubbleBoundsIndex.Entry> entries = new ArrayList<>(views.size());
        for (Map.Entry<ShipKey, BoundView> viewEntry : views.entrySet()) {
            ShieldBankSnapshot bank = banks.get(viewEntry.getKey());
            BoundView view = viewEntry.getValue();
            if (bank == null || !view.frame().isUnitScale()) {
                continue;
            }
            entries.add(new ShieldBubbleBoundsIndex.Entry(view.handle(),
                    ShieldBubbleBoundsIndex.boundsOf(
                            ShieldBubbleShape.around(bank.geometry()), view.frame())));
        }
        bubbleBounds = ShieldBubbleBoundsIndex.of(entries);
        bubbleBoundsDirty = false;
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
        bindActiveFrames(directory, state, true);
    }

    /**
     * Refreshes physical bubble positions on a vanilla tick skipped by the simulation clock.
     * This only binds frames; it does not advance shield power or clear the current simulation
     * tick's committed results. Vanilla TNT still moves on those ticks.
     */
    public void refreshExternalFrames(ShipDirectory directory, ShipStatePort state) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(state, "state");
        bindActiveFrames(directory, state, false);
    }

    private void bindActiveFrames(ShipDirectory directory, ShipStatePort state, boolean ensureBanks) {
        Set<ShipHandle> active = directory.activeShips();
        Set<ShipKey> activeKeys = new LinkedHashSet<>();
        for (ShipHandle ship : active) {
            activeKeys.add(ship.ship());
            if (ensureBanks) {
                ensureBank(ship);
            }
            var frame = state.frameOf(ship);
            if (!frame.isAvailable()) {
                unbind(ship.ship());
                continue;
            }
            long version = bindVersions.merge(ship.ship(), 1L, Long::sum);
            bindFrame(ship, version, frame.orElseThrow());
        }
        views.keySet().removeIf(ship -> !activeKeys.contains(ship));
        bubbleBoundsDirty = true;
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
     * Marks a ship's physically-placed emitters dirty when one is added, removed, or moves to a
     * different ship. Association itself does not happen here — reconciling needs the ship's
     * bank and current field geometry, so it happens from {@link #ensureBank}, on the game
     * thread's own tick, exactly where a geometry refit already happens.
     *
     * <p>An emitter registered any other way — {@code /voidcraftdev fixture install}'s {@link
     * ComponentOrigin#EXPLICIT} origin — is deliberately ignored: {@link ShieldCommands#setEmitters}
     * already put it wherever the caller chose, and reassociating it by position would silently
     * override that choice, and would refuse the fixture rig's own subsequent {@code setEmitters}
     * call outright once the emitter already sat in a different region (see ADR-0048 D3).
     *
     * @param event the committed component event
     */
    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered) {
            markIfPhysicalEmitter(registered.record());
        } else if (event instanceof ComponentEvent.Removed removed) {
            markIfPhysicalEmitter(removed.record());
        } else if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            markIfPhysicalEmitter(transferred.before());
            markIfPhysicalEmitter(transferred.after());
        }
        // Updated: placement is immutable after registration (IncrementalComponentDiscovery), and
        // the emitter type carries no extension, so an Updated event changes only health or
        // operating state — neither of which affects which region an emitter belongs to. Whether a
        // damaged or destroyed emitter still counts is ShieldPowerSystem#operationalEmitters'
        // question, not this one's.
    }

    private void markIfPhysicalEmitter(ComponentRecord record) {
        if (record.typeId().equals(ShieldEmitterTypes.EMITTER)
                && record.origin() == ComponentOrigin.PHYSICAL) {
            emittersDirty.add(record.ship());
        }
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
                previous.ship(), Math.addExact(previous.revision(), 1L), previous.geometry(), regions,
                previous.colour());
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
                            key, charged.revision(), geometry, charged.regions(), charged.colour()))
                    .orElse(charged));
            if (fitted.isEmpty() && blocks.isPresent()) {
                needsGeometryRefit.add(key);
            }
            // Issue #131: a ship reaching ACTIVE this same tick may already have physically
            // placed emitters, discovered earlier in this tick's structure pass. Reconciling once
            // here associates them against whatever geometry is available now — best-effort, and
            // self-correcting on the next real refit exactly as an un-fitted field box already is.
            emittersDirty.remove(key);
            reconcileEmitterAssociations(ship);
            return;
        }
        boolean geometryChanged = false;
        if (needsGeometryRefit.remove(key)) {
            Optional<ShieldFieldGeometry> fitted = fittedGeometry(ship);
            if (fitted.isEmpty()) {
                needsGeometryRefit.add(key);
            } else if (!fitted.get().equals(bank.geometry())) {
                install(new ShieldBankSnapshot(
                        key, bank.revision() + 1L, fitted.get(), bank.regions(), bank.colour()));
                geometryChanged = true;
            }
        }
        // Either trigger reconciles every physically-placed emitter's region from its cell
        // against the bank's current geometry: a hull extension that just moved the field box
        // (geometryChanged) can move every emitter's classification, not only a freshly placed
        // one's, and that is exactly the ShipFrame-version-bump interaction ADR-0048 documents.
        if (geometryChanged || emittersDirty.remove(key)) {
            reconcileEmitterAssociations(ship);
        }
    }

    /**
     * Re-derives which region every physically-placed emitter on {@code ship} belongs to, from
     * its ship-local cell against the bank's current field geometry, and rewrites only the
     * regions whose emitter list actually changed.
     *
     * <p>Bounded to {@code emitters.byCapability(ship, SHIELD_EMITTER)} — the same capability
     * index {@code PowerAllocationSystem} already queries to attach emitters to a power network by
     * adjacency — so its cost is proportional to how many emitters this one ship carries, never to
     * the block count that grew its hull, its total component count, or any other ship's state.
     *
     * <p>An emitter registered by any origin other than {@link ComponentOrigin#PHYSICAL} — the
     * dev fixture rig's {@link ComponentOrigin#EXPLICIT} emitters, which {@link
     * ShieldCommands#setEmitters} already placed by an explicit region argument — is left exactly
     * where it was put. See ADR-0048 D3 for why: this method reassociating a fixture emitter by
     * position would silently override the region a caller chose, and {@link #setEmitters} refuses
     * outright when a key it is about to associate is already claimed by a <em>different</em>
     * region, so a stray reassociation here would break the very next {@code fixture install}.
     *
     * @param ship the incarnation whose bank should be reconciled
     */
    private void reconcileEmitterAssociations(ShipHandle ship) {
        ShipKey key = ship.ship();
        ShieldBankSnapshot bank = banks.get(key);
        if (bank == null) {
            return;
        }
        List<ComponentRecord> live = emitters.byCapability(key, ShieldEmitterTypes.SHIELD_EMITTER);
        Map<ComponentKey, ShieldRegion> desired = new LinkedHashMap<>();
        Set<ComponentKey> physical = new LinkedHashSet<>();
        Set<ComponentKey> liveKeys = new LinkedHashSet<>();
        Map<BlockCell, Optional<ShieldRegion>> known = emitterMounts.getOrDefault(key, Map.of());
        Map<BlockCell, Optional<ShieldRegion>> mounts = new LinkedHashMap<>();
        Map<BlockCell, Optional<BlockSection>> sections = new LinkedHashMap<>();
        for (ComponentRecord record : live) {
            liveKeys.add(record.key());
            if (record.origin() != ComponentOrigin.PHYSICAL) {
                continue;
            }
            physical.add(record.key());
            BlockCell cell = record.placement().cell();
            Optional<ShieldRegion> mount;
            if (known.containsKey(cell)) {
                mount = known.get(cell);
                mounts.put(cell, mount);
            } else {
                mount = mountOf(ship, cell, sections, mounts);
            }
            // An emitter a player placed helps the face of the hull it is on, whichever way it is turned (ADR-0048
            // Amendment 1). One a player did not place (every generated hull's, every emitter of a world saved before
            // emitters remembered it) still serves the face its position implies against the fitted field box.
            mount.or(() -> ShieldClassifier.classifyLocalPoint(bank.geometry(), cell.centreInModel()))
                    .ifPresent(region -> desired.put(record.key(), region));
        }
        if (mounts.isEmpty()) {
            emitterMounts.remove(key);
        } else {
            emitterMounts.put(key, mounts);
        }
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(bank.regions());
        boolean changed = false;
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = regions.get(region);
            List<ComponentKey> kept = new ArrayList<>(state.emitters().size());
            for (ComponentKey existingKey : state.emitters()) {
                if (physical.contains(existingKey)) {
                    // A live physically-discovered emitter belongs here only while this is
                    // exactly the region its current position implies.
                    if (region == desired.get(existingKey)) {
                        kept.add(existingKey);
                    } else {
                        changed = true;
                    }
                } else if (liveKeys.contains(existingKey)) {
                    // Live, but not physically discovered: a fixture/explicit emitter
                    // ShieldCommands#setEmitters already placed. Never reassociated.
                    kept.add(existingKey);
                } else {
                    // No longer exists at all — the block was broken. A dead key must not
                    // linger until the ship happens to reload; exactly what install()'s own
                    // sanitizeEmitters already does for a reload, done incrementally here.
                    changed = true;
                }
            }
            if (kept.size() != state.emitters().size()) {
                regions.put(region, state.withEmitters(kept));
            }
        }
        for (Map.Entry<ComponentKey, ShieldRegion> entry : desired.entrySet()) {
            ShieldRegionState state = regions.get(entry.getValue());
            if (!state.emitters().contains(entry.getKey())) {
                List<ComponentKey> appended = new ArrayList<>(state.emitters());
                appended.add(entry.getKey());
                regions.put(entry.getValue(), state.withEmitters(appended));
                changed = true;
            }
        }
        if (!changed) {
            return;
        }
        ShieldBankSnapshot next = new ShieldBankSnapshot(
                key, Math.addExact(bank.revision(), 1L), bank.geometry(), regions, bank.colour());
        banks.put(key, next);
        dirty.add(key);
    }

    /**
     * The face of the hull a player-placed emitter is on, read once from the block port's section reads.
     *
     * <p>The emitter's own block says whether a player placed it ({@link ShieldEmitterMount#PLACED_PROPERTY}); if so,
     * the blocks within {@link ShieldEmitterMount#RADIUS} of it decide its face. An answer the port could not give (no
     * port, no section reads, a section not resident) is not remembered, so the next reconcile asks again; until then
     * the emitter serves the face its position implies, as it always did.
     *
     * @param ship the incarnation
     * @param cell the emitter's ship-local cell
     * @param sections sections already read in this reconcile, by their minimum cell
     * @param remembered where an answer the port gave is recorded
     * @return the face it is on, or empty for one a player did not place, or that could not be read
     */
    private Optional<ShieldRegion> mountOf(ShipHandle ship, BlockCell cell,
            Map<BlockCell, Optional<BlockSection>> sections, Map<BlockCell, Optional<ShieldRegion>> remembered) {
        if (blocks.isEmpty() || !blocks.get().supportsSectionReads()) {
            return Optional.empty();
        }
        Optional<BlockSection.Entry> self = entryAt(ship, cell, sections);
        if (self.isEmpty()) {
            return Optional.empty();
        }
        if (!"true".equals(self.orElseThrow().properties().values().get(ShieldEmitterMount.PLACED_PROPERTY))) {
            remembered.put(cell, Optional.empty());
            return Optional.empty();
        }
        int r = ShieldEmitterMount.RADIUS;
        for (int dx = -r; dx <= r; dx += r) {
            for (int dy = -r; dy <= r; dy += r) {
                for (int dz = -r; dz <= r; dz += r) {
                    // Every section the cube touches, read before the cube is, so an unreadable one leaves no answer.
                    if (entryAt(ship, cell.offset(dx, dy, dz), sections).isEmpty()) {
                        return Optional.empty();
                    }
                }
            }
        }
        Optional<ShieldRegion> mount = ShieldEmitterMount.outwardFace(cell, near ->
                entryAt(ship, near, sections).map(entry -> !entry.isAir()).orElse(false));
        remembered.put(cell, mount);
        return mount;
    }

    /** One cell's palette entry through the section that holds it, read at most once a reconcile. */
    private Optional<BlockSection.Entry> entryAt(ShipHandle ship, BlockCell cell,
            Map<BlockCell, Optional<BlockSection>> sections) {
        BlockCell min = BlockSection.sectionMinOf(cell);
        Optional<BlockSection> section = sections.computeIfAbsent(min, ignored -> {
            ShipResult<BlockSection> read = blocks.orElseThrow().readSection(ship,
                    Math.floorDiv(cell.x(), BlockSection.EDGE), Math.floorDiv(cell.y(), BlockSection.EDGE),
                    Math.floorDiv(cell.z(), BlockSection.EDGE));
            return read.isAvailable() ? Optional.of(read.orElseThrow()) : Optional.empty();
        });
        return section.map(read -> read.entry(cell.x() - min.x(), cell.y() - min.y(), cell.z() - min.z()));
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
        // A change near a placed emitter can change which face of the hull it is on (a core set on top of it, the deck
        // beneath it cut away, its own block replaced) and raises no component event for it, so a change within
        // ShieldEmitterMount.RADIUS of a remembered emitter forgets it and reconciles the ship. Bounded by its
        // emitter count.
        Map<BlockCell, Optional<ShieldRegion>> mounts = emitterMounts.get(change.ship().ship());
        if (mounts != null && mounts.keySet().removeIf(cell -> near(change.region(), cell))) {
            emittersDirty.add(change.ship().ship());
        }
    }

    /** Whether a cell is within the emitter-mount radius of a changed region, on every axis. */
    private static boolean near(BlockRegion region, BlockCell cell) {
        int r = ShieldEmitterMount.RADIUS;
        return cell.x() >= region.min().x() - r && cell.x() <= region.max().x() + r
                && cell.y() >= region.min().y() - r && cell.y() <= region.max().y() + r
                && cell.z() >= region.min().z() - r && cell.z() <= region.max().z() + r;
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
                snapshot.ship(), Math.addExact(snapshot.revision(), 1L), snapshot.geometry(), regions,
                snapshot.colour());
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
