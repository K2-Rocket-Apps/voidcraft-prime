package dev.voidcraft.domain.damage;

import dev.voidcraft.model.profile.ShipProbe;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.PlannedShieldImpact;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.PersonnelCauses;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageStage;
import dev.voidcraft.model.damage.DamageStageReport;
import dev.voidcraft.model.damage.DamageStageStatus;
import dev.voidcraft.model.damage.DamageTrace;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.damage.SecondaryProposal;
import dev.voidcraft.model.shield.ShieldFaultCode;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Production Issue #24 composition over shields, the Ship API, components, persistence state,
 * topology invalidation, causal feedback, and a bounded later-tick secondary queue.
 */
@CalledOn(ThreadRole.GAME)
public final class DamageEngine implements ShipLifecycleListener {
    private ShipProbe probe = ShipProbe.OFF;

    /** Install an optional server-thread observer for existing per-vessel batches. */
    public void profile(ShipProbe probe) {
        this.probe = java.util.Objects.requireNonNull(probe);
    }


    private final ShipDirectory directory;
    private final ShipStatePort shipState;
    private final ShipBlockPort blocks;
    private final ComponentRegistry components;
    private final ShieldSystem shields;
    private final ShieldPowerSystem shieldPower;
    private Optional<dev.voidcraft.domain.hullfield.HullFieldSystem> hullFields = Optional.empty();
    private dev.voidcraft.model.weapon.EntityImpactPort entities = dev.voidcraft.model.weapon.EntityImpactPort.none();
    private long personnelFailures;
    /** Energy each body has already been given by a plan resolved this tick, so two beams cannot both kill it. */
    private final Map<Long, Integer> personnelDrawn = new LinkedHashMap<>();
    private final MaterialCatalog materials;
    private final dev.voidcraft.model.damage.DamageConfig damageConfig;
    private final ProtectionPolicy protection;
    private final DamageState state;
    private final DamageWorkBudget serverBudget;
    private final BoundedInvalidationQueue invalidations;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<ShipKey, DamagePipeline> pipelines = new LinkedHashMap<>();
    private final Map<ShipKey, BoundFrame> frames = new LinkedHashMap<>();
    private final Map<ShipKey, Deque<DamageTrace>> traces = new LinkedHashMap<>();
    private final List<Resolved> resolved = new ArrayList<>();
    private final List<DamageCommitObserver> commitObservers = new ArrayList<>();
    private final List<DamageSubmitObserver> submitObservers = new ArrayList<>();
    private final List<DamageOutcomeObserver> outcomeObservers = new ArrayList<>();
    private final Map<ShipKey, dev.voidcraft.model.space.BlockRegion> invalidationReservations =
            new LinkedHashMap<>();
    private final Map<ShipKey, PendingContact> pendingContacts = new LinkedHashMap<>();
    private final Map<ShipKey, BlockRegion> contactReservations = new LinkedHashMap<>();
    private Optional<ContactInputs> contactInputs = Optional.empty();
    private Optional<dev.voidcraft.domain.collision.ContactCrushPlanner> contactPlanner = Optional.empty();
    private TickStamp tick = new TickStamp(0L);
    private long nextBlockPlanId = 1L;
    private long damagePublicationFailures;
    private long submitObserverFailures;
    private long outcomeObserverFailures;
    private int roundRobinOffset;
    private int interactionsThisTick;
    private final Map<ShipKey, Long> attemptedHeadsThisTick = new LinkedHashMap<>();

    public DamageEngine(
            ShipDirectory directory,
            ShipStatePort shipState,
            ShipBlockPort blocks,
            ComponentRegistry components,
            ShieldSystem shields,
            ShieldPowerSystem shieldPower,
            MaterialCatalog materials,
            dev.voidcraft.model.damage.DamageConfig damageConfig,
            ProtectionPolicy protection,
            DamageState state,
            BoundedInvalidationQueue invalidations,
            Optional<BoundedCausalJournal> journal) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.components = Objects.requireNonNull(components, "components");
        this.shields = Objects.requireNonNull(shields, "shields");
        this.shieldPower = Objects.requireNonNull(shieldPower, "shieldPower");
        this.materials = Objects.requireNonNull(materials, "materials");
        this.damageConfig = Objects.requireNonNull(damageConfig, "damageConfig");
        this.protection = Objects.requireNonNull(protection, "protection");
        this.state = Objects.requireNonNull(state, "state");
        this.invalidations = Objects.requireNonNull(invalidations, "invalidations");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.serverBudget = new DamageWorkBudget(damageConfig);
    }

    public DamageState state() {
        return state;
    }

    /**
     * The sequence a fresh primary request against a ship must carry; see
     * {@link DamageState#mintRequestSequence}.
     *
     * @param ship the target incarnation
     * @return a sequence above every request already accepted against that ship
     */
    public long mintRequestSequence(ShipHandle ship) {
        return state.mintRequestSequence(Objects.requireNonNull(ship, "ship").ship());
    }

    /**
     * Installs the living-body adapter (ADR-0149): a ray that breaks into a hull meets the crew in the rooms it
     * crosses, in path order with the cells, and each stops what it can of the energy left. Without it a ray walks
     * through bodies as it always did.
     *
     * @param port the adapter
     */
    public void useEntities(dev.voidcraft.model.weapon.EntityImpactPort port) {
        this.entities = Objects.requireNonNull(port, "port");
    }

    /** @return how many times the living-body adapter threw, saturating */
    public long personnelFailures() {
        return personnelFailures;
    }

    /**
     * Composes ADR-0148's hull fields: a hit's share is planned after the shield's and applied inside the same
     * transaction, so a polarized hull section or a breach field takes energy after the shield and before the
     * blocks, and rolls back with everything else when the transaction fails.
     *
     * @param fields the hull field system
     */
    public void useHullFields(dev.voidcraft.domain.hullfield.HullFieldSystem fields) {
        this.hullFields = Optional.of(Objects.requireNonNull(fields, "fields"));
    }

    /**
     * Subscribe to committed damage plans.
     *
     * <p>Registration is a composition-root activity and belongs before the first tick. See
     * {@link DamageCommitObserver} for why the ordinary structure-listener path cannot serve this.
     *
     * @param observer the subscriber
     */
    public void addCommitObserver(DamageCommitObserver observer) {
        commitObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /**
     * Subscribe to accepted damage requests.
     *
     * <p>Registration is a composition-root activity and belongs before the first tick. See
     * {@link DamageSubmitObserver} for why a commit is not the same fact as an attack.
     *
     * @param observer the subscriber
     */
    public void addSubmitObserver(DamageSubmitObserver observer) {
        submitObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how many times a submit observer threw, saturating; each failure left the request queued */
    public long submitObserverFailures() {
        return submitObserverFailures;
    }

    /**
     * Subscribe to the end of every queued request: a committed plan or a terminal refusal.
     *
     * <p>Registration is a composition-root activity and belongs before the first tick. See
     * {@link DamageOutcomeObserver} for why neither the submit nor the commit observer can answer a
     * shooter.
     *
     * @param observer the subscriber
     */
    public void addOutcomeObserver(DamageOutcomeObserver observer) {
        outcomeObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how many times an outcome observer threw, saturating; a failure changes nothing else */
    public long outcomeObserverFailures() {
        return outcomeObserverFailures;
    }

    private void notifyOutcome(DamageOutcomeObserver.DamageOutcome outcome) {
        for (DamageOutcomeObserver observer : outcomeObservers) {
            try {
                observer.onDamageOutcome(outcome);
            } catch (RuntimeException failed) {
                if (outcomeObserverFailures < Long.MAX_VALUE) {
                    outcomeObserverFailures++;
                }
            }
        }
    }

    public Optional<Long> boundFrameVersion(ShipHandle ship) {
        BoundFrame bound = frames.get(Objects.requireNonNull(ship, "ship").ship());
        return bound != null && bound.ship().equals(ship)
                ? Optional.of(bound.version())
                : Optional.empty();
    }

    /**
     * The frame this tick's resolution binds a ship to, the same one {@link #boundFrameVersion} names. A producer
     * that keeps a hit's geometry in ship-local space across ticks (a Nullstar detonation) re-projects it through
     * this, so a moving hull is still struck where it was struck.
     *
     * @param ship the incarnation
     * @return the bound frame, or empty when the ship is not bound this tick
     */
    public Optional<dev.voidcraft.model.space.ShipFrame> boundFrame(ShipHandle ship) {
        BoundFrame bound = frames.get(Objects.requireNonNull(ship, "ship").ship());
        return bound != null && bound.ship().equals(ship) ? Optional.of(bound.frame()) : Optional.empty();
    }

    /** @return the limits this engine resolves under */
    public dev.voidcraft.model.damage.DamageConfig config() {
        return damageConfig;
    }

    /** Installs authoritative resident material/revision reads. The collision producer owns planning. */
    public void useContactView(ContactCrushView view, MechanicalMaterialCatalog mechanical) {
        contactInputs = Optional.of(new ContactInputs(Objects.requireNonNull(view, "view"),
                new MechanicalCellDamage(mechanical, materials, state)));
        // Issue #677 (D1): the production planner reads each contact cell's bounded local support.
        contactPlanner = contactInputs.map(inputs -> new dev.voidcraft.domain.collision.ContactCrushPlanner(
                inputs.view(), inputs.mechanical(), (patch, column, cell) -> 1,
                new dev.voidcraft.domain.collision.LocalSupport()));
    }

    /**
     * Issue #651 (B4): a crush planner over the same resident view and mechanical damage this engine admits contact
     * slices with, so the collision producer previews exactly what P7 will stage. Empty until
     * {@link #useContactView} installs a view.
     */
    public Optional<dev.voidcraft.domain.collision.ContactCrushPlanner> contactPlanner() {
        return contactPlanner;
    }

    /**
     * Issue #651 (B4): whether a defensive layer a contact would have to pass is up on this ship: a shield face that
     * is enabled, not collapsed and holds charge, or hull polarization. Ground-crash damage is gated off while it is,
     * because shield-against-body (#672) and polarization under impact (#674) are not in this build; a crash must not
     * silently bypass either.
     *
     * @param ship the ship
     * @return the layer that is up, or empty when contact would meet bare hull
     */
    public Optional<String> contactDefenseUp(ShipKey ship) {
        var snapshot = shields.snapshot(Objects.requireNonNull(ship, "ship")).value();
        if (snapshot.isPresent() && snapshot.get().regionList().stream()
                .anyMatch(face -> !face.emitters().isEmpty() && face.capacity() > 0 && face.enabled()
                        && !face.collapsed() && face.charge() > 0)) {
            return Optional.of("shield");
        }
        if (hullFields.isPresent() && hullFields.get().polarizationPermille(ship) > 0) {
            return Optional.of("hull polarization");
        }
        return Optional.empty();
    }

    /**
     * Issue #672 (C5): hull polarization alone, for a contact a kinetic shield has already judged. With the
     * {@code kineticShields} gate on, a raised bubble no longer stops a crash by being up: it either held the other
     * hull off (and the collision code knows) or it did not.
     *
     * @param ship the hull
     * @return {@code "hull polarization"} while the hull is polarized, else empty
     */
    public Optional<String> contactPolarizationUp(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (hullFields.isPresent() && hullFields.get().polarizationPermille(ship) > 0) {
            return Optional.of("hull polarization");
        }
        return Optional.empty();
    }

    /** @return the resident contact view {@link #useContactView} installed, empty before it */
    public Optional<ContactCrushView> contactView() {
        return contactInputs.map(ContactInputs::view);
    }

    /** Stages one server-authored P7 slice. Deferrals leave the offer with the collision caller. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<DamagePlan> admitContact(DamageOrigin origin, ContactDamageRequest request) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(request, "request");
        ShipHandle ship = request.ship();
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        var live = directory.resolve(ship.ship());
        if (!live.isAvailable()) {
            var code = live.fault().orElseThrow().code();
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, ship, code.name()));
        }
        if (!live.orElseThrow().equals(ship)) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.EPOCH_SUPERSEDED, ship));
        }
        DamagePipeline pipeline = pipelines.get(ship.ship());
        if (pipeline == null || contactInputs.isEmpty()) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, ship, "CONTACT_VIEW_UNAVAILABLE"));
        }
        if (!frames.containsKey(ship.ship())) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.INVALID_HIT, ship, "CONTACT_FRAME_UNAVAILABLE"));
        }
        if (interactionsThisTick >= state.config().maxInteractionsPerTick()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.SERVER_BUDGET_DEFERRED, ship));
        }
        interactionsThisTick++;
        var inputs = contactInputs.orElseThrow();
        var admitted = pipeline.resolveContact(request, inputs.view(), inputs.mechanical(), tick);
        if (!admitted.isAvailable()) {
            return admitted;
        }
        DamagePlan plan = admitted.orElseThrow();
        BlockRegion region = plan.dirtyRegion().orElseThrow();
        if (!canReserveDamageRegion(ship.ship(), region)) {
            pipeline.abandon(plan);
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.TOPOLOGY_DEFERRED, ship));
        }
        contactReservations.put(ship.ship(), region);
        pendingContacts.put(ship.ship(), new PendingContact(plan, request));
        return admitted;
    }

    /** Commits the exact admitted P7 plan and returns the proof the episode caller can settle. */
    @CalledIn(TickPhase.P8_COMMIT)
    public DamageResult<DamageCommit> commitContact(DamageOrigin origin, DamagePlan plan) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(plan, "plan");
        ShipHandle ship = plan.ship();
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        if (plan.kind() != DamageKind.CONTACT) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, ship, "EXPECTED_CONTACT"));
        }
        ShipKey key = ship.ship();
        PendingContact pending = pendingContacts.get(key);
        DamagePipeline pipeline = pipelines.get(key);
        if (pending == null || pending.plan() != plan || pipeline == null) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, ship, "CONTACT_NOT_ADMITTED"));
        }
        BlockRegion region = contactReservations.remove(key);
        pendingContacts.remove(key);
        if (!canReserveDamageRegion(key, region)) {
            pipeline.abandon(plan);
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.TOPOLOGY_DEFERRED, ship));
        }
        BoundFrame bound = frames.get(key);
        if (bound == null) {
            pipeline.abandon(plan);
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.INVALID_HIT, ship, "CONTACT_FRAME_UNAVAILABLE"));
        }
        long feedbackBefore = pipeline.publicationFailures();
        var committed = pipeline.commitContact(plan, tick, invalidations);
        if (!committed.isAvailable()) {
            return committed;
        }
        int secondaries = enqueueSecondaries(
                bound, Optional.of(pending.request().provenance()), committed.orElseThrow());
        long feedback = pipeline.publicationFailures() - feedbackBefore;
        damagePublicationFailures = saturatingAdd(damagePublicationFailures, feedback);
        traceContact(plan, pending.request(), secondaries, feedback > 0);
        notifyCommitObservers(plan, pending.request());
        return committed;
    }

    /**
     * Issue #668 (C1): whether {@link #commitContact} would accept this admitted plan now, without committing,
     * invalidating or spending anything. The coordinator preflights both ships of a pair before it commits either.
     *
     * @param plan the plan {@link #admitContact} staged this tick
     * @return the fault the commit would answer, or empty
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public Optional<DamageFault> preflightContact(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        ShipKey key = plan.ship().ship();
        PendingContact pending = pendingContacts.get(key);
        DamagePipeline pipeline = pipelines.get(key);
        if (pending == null || pending.plan() != plan || pipeline == null) {
            return Optional.of(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship(), "CONTACT_NOT_ADMITTED"));
        }
        if (!frames.containsKey(key)) {
            return Optional.of(DamageFault.of(DamageFaultCode.INVALID_HIT, plan.ship(), "CONTACT_FRAME_UNAVAILABLE"));
        }
        BlockRegion region = contactReservations.remove(key);
        try {
            if (!canReserveDamageRegion(key, region)) {
                return Optional.of(DamageFault.of(DamageFaultCode.TOPOLOGY_DEFERRED, plan.ship()));
            }
        } finally {
            contactReservations.put(key, region);
        }
        return pipeline.preflightContact(plan, tick);
    }

    /**
     * Issue #668 (C1): release a plan {@link #admitContact} staged that the coordinator will not commit (its pair
     * partner was deferred), so the ship's next contact slice is admitted in order. Idempotent.
     *
     * @param plan the staged plan
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public void abandonContact(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        ShipKey key = plan.ship().ship();
        PendingContact pending = pendingContacts.get(key);
        if (pending == null || pending.plan() != plan) {
            return;
        }
        pendingContacts.remove(key);
        contactReservations.remove(key);
        DamagePipeline pipeline = pipelines.get(key);
        if (pipeline != null && !pipeline.invalidated(plan)) {
            pipeline.abandon(plan);
        }
    }

    private boolean canReserveDamageRegion(ShipKey ship, BlockRegion region) {
        if (contactReservations.isEmpty()) {
            return invalidations.canReserveRegion(ship, region, invalidationReservations);
        }
        Map<ShipKey, BlockRegion> reservations = new LinkedHashMap<>(invalidationReservations);
        reservations.putAll(contactReservations);
        return invalidations.canReserveRegion(ship, region, reservations);
    }

    private record ContactInputs(ContactCrushView view, MechanicalCellDamage mechanical) { }
    private record PendingContact(DamagePlan plan, ContactDamageRequest request) { }

    /**
     * Queues one production request. The CLIENT gate runs before frame, queue, ship, or hull reads.
     */
    public DamageResult<QueuedDamage> submit(DamageOrigin origin, DamageRequest request) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(request, "request");
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, request.ship()));
        }
        if (request.ingress() == DamageIngress.INTERNAL_SECONDARY
                || request.ingress() == DamageIngress.INTERNAL_RAY_SUFFIX) {
            // A source cell is proof of an interior secondary only after this engine committed the
            // volatile parent. A public request has no such proof, even when its caller is server
            // code, so it must use PRIMARY and let the geometric boundary decide.
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN, request.ship()));
        }
        BoundFrame bound = frames.get(request.ship().ship());
        if (bound == null || !bound.ship().equals(request.ship())) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.EPOCH_SUPERSEDED, request.ship()));
        }
        if (bound.version() != request.frameVersion()) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INVALID_HIT, request.ship()));
        }
        DamageResult<QueuedDamage> queued;
        try {
            ModelPoint localImpact = bound.frame().toModel(request.impact());
            localImpact.containingCell();
            ModelPoint localOrigin = bound.frame().toModel(request.origin());
            Optional<ModelVector> localIncoming = request.incoming().map(bound.frame()::toModel);
            // A banded blast is part of a ship-attached explosion (a Nullstar splash): its centre is kept in the
            // target's own space with its impact, so a resolve deferred to a later tick finds the same cells of hers.
            Optional<ModelPoint> localCentre = request.blastShell().isPresent()
                    ? request.blastCentre().map(bound.frame()::toModel) : Optional.empty();
            // ADR-0108 Amendment 2: the hull cell a round's path met behind the face is hers, taken through the same
            // bound frame as its impact, so a resolve on a later tick finds that cell of hers wherever she has gone.
            Optional<ModelPoint> localCarry = request.carryCentre().map(bound.frame()::toModel);
            localCarry.ifPresent(ModelPoint::containingCell);
            queued = state.enqueue(request, localImpact, localOrigin, localIncoming, localCentre, localCarry, tick);
        } catch (IllegalArgumentException invalidGeometry) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.INVALID_HIT, request.ship()));
        }
        // Outside the geometry guard, so an observer's own failure is never misreported as an
        // invalid hit on a request that was in fact queued.
        if (queued.isAvailable()) {
            for (DamageSubmitObserver observer : submitObservers) {
                try {
                    observer.onDamageSubmitted(request, tick);
                } catch (RuntimeException failed) {
                    // The request is already queued; a listener's failure must not undo that or
                    // abandon the caller's remaining shots, which were paid for.
                    if (submitObserverFailures < Long.MAX_VALUE) {
                        submitObserverFailures++;
                    }
                }
            }
        }
        return queued;
    }

    /** Binds the P1-fixed frames and opens every active ship's tick-local resolution view. */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P6_SOLVE_SYSTEMS})
    public void beginTick(TickStamp now) {
        personnelDrawn.clear();
        tick = Objects.requireNonNull(now, "now");
        resolved.clear();
        invalidationReservations.clear();
        pendingContacts.clear();
        contactReservations.clear();
        interactionsThisTick = 0;
        attemptedHeadsThisTick.clear();
        serverBudget.beginTick(now);
        Set<ShipHandle> active = directory.activeShips();
        List<ShipHandle> ordered = active.stream()
                .sorted(Comparator.comparingLong(ship -> ship.ship().value()))
                .toList();
        Set<ShipKey> activeKeys = ordered.stream()
                .map(ShipHandle::ship)
                .collect(java.util.stream.Collectors.toCollection(
                        java.util.LinkedHashSet::new));
        frames.keySet().removeIf(ship -> !activeKeys.contains(ship));
        pipelines.keySet().removeIf(ship -> !activeKeys.contains(ship));
        for (ShipHandle ship : ordered) {
            probe.enter(ship, TickWork.DAMAGE);
            try {
                var frameResult = shipState.frameOf(ship);
                Optional<Long> shieldVersion = shields.boundFrameVersion(ship);
                if (!frameResult.isAvailable() || shieldVersion.isEmpty()) {
                    frames.remove(ship.ship());
                    pipelines.remove(ship.ship());
                    continue;
                }
                ShipFrame frame = frameResult.orElseThrow();
                long version = shieldVersion.orElseThrow();
                BoundFrame bound = new BoundFrame(ship, version, frame);
                frames.put(ship.ship(), bound);
                DamagePipeline pipeline = pipelines.get(ship.ship());
                if (pipeline == null || !pipeline.hull().handle().equals(ship)) {
                    LiveDamageHull hull = new LiveDamageHull(
                            ship, directory, blocks, components, this::nextBlockPlanId);
                    pipeline = new DamagePipeline(
                            hull,
                            materials,
                            damageConfig,
                            protection,
                            serverBudget,
                            journal,
                            state);
                    pipelines.put(ship.ship(), pipeline);
                }
                pipeline.beginTick(now);
                pipeline.bindFrame(ship, version, frame);
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Rebinds an already-open damage pipeline to moving ships on a skipped simulation tick.
     * Vanilla explosions and TNT contacts still submit while the simulation clock is paused;
     * opening a new pipeline tick here would reset its admission and staged work.
     */
    public void refreshExternalFrames() {
        Set<ShipHandle> active = directory.activeShips();
        Set<ShipKey> activeKeys = active.stream().map(ShipHandle::ship).collect(
                java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        frames.keySet().removeIf(ship -> !activeKeys.contains(ship));
        pipelines.keySet().removeIf(ship -> !activeKeys.contains(ship));
        for (ShipHandle ship : active) {
            probe.enter(ship, TickWork.DAMAGE);
            try {
                DamagePipeline pipeline = pipelines.get(ship.ship());
                var frame = shipState.frameOf(ship);
                Optional<Long> shieldVersion = shields.boundFrameVersion(ship);
                if (pipeline == null || !pipeline.hull().handle().equals(ship)
                        || !frame.isAvailable() || shieldVersion.isEmpty()) {
                    frames.remove(ship.ship());
                    continue;
                }
                long version = shieldVersion.orElseThrow();
                ShipFrame placement = frame.orElseThrow();
                frames.put(ship.ship(), new BoundFrame(ship, version, placement));
                pipeline.bindFrame(ship, version, placement);
            } finally {
                probe.leave();
            }
        }
    }

    /** Resolves one FIFO interaction per active ship in this round under the global queue budget. */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public void resolveQueued() {
        resolveRound();
    }

    private void resolveRound() {
        int remaining = state.config().maxInteractionsPerTick() - interactionsThisTick;
        List<ShipKey> ordered = pipelines.keySet().stream()
                .sorted(Comparator.comparingLong(ShipKey::value))
                .toList();
        if (ordered.isEmpty()) {
            roundRobinOffset = 0;
            return;
        }
        int start = Math.floorMod(roundRobinOffset, ordered.size());
        int examined = 0;
        for (int index = 0; index < ordered.size(); index++) {
            if (remaining == 0) {
                break;
            }
            examined = index + 1;
            ShipKey ship = ordered.get((start + index) % ordered.size());
            if (pendingContacts.containsKey(ship)) {
                continue;
            }
            Optional<QueuedDamage> next = state.nextEligible(ship, tick);
            if (next.isEmpty()) {
                continue;
            }
            long headId = next.orElseThrow().id();
            if (Objects.equals(attemptedHeadsThisTick.get(ship), headId)) {
                continue;
            }
            attemptedHeadsThisTick.put(ship, headId);
            interactionsThisTick++;
            if (!serverBudget.fits(1)) {
                serverBudget.countDeferred();
                traceFault(next.orElseThrow(), DamageFaultCode.SERVER_BUDGET_DEFERRED,
                        DamageStage.MUTATION_COMMIT, false);
                remaining--;
                continue;
            }
            QueuedDamage attempted = state.markAttempt(ship, next.orElseThrow().id());
            probe.enter(attempted.request().ship(), TickWork.DAMAGE);
            try {
                DamageResult<Resolved> result = resolveOne(attempted);
                if (result.isAvailable()) {
                    Resolved admitted = result.orElseThrow();
                    Optional<dev.voidcraft.model.space.BlockRegion> dirty =
                            admitted.plan().dirtyRegion();
                    if (dirty.isPresent()
                            && !canReserveDamageRegion(ship, dirty.orElseThrow())) {
                        pipelines.get(ship).abandon(admitted.plan());
                        traceTopologyDeferral(admitted);
                    } else {
                        resolved.add(admitted);
                        for (var share : admitted.personnel()) {
                            // Metered fields recheck their exact balance at debit time.
                            if (share.body().field().isEmpty()) {
                                personnelDrawn.merge(share.body().reservation(), share.absorbed(), Integer::sum);
                            }
                        }
                        dirty.ifPresent(region -> invalidationReservations.put(ship, region));
                    }
                } else {
                    DamageFault fault = result.fault().orElseThrow();
                    DamageFaultCode code = fault.code();
                    if (!transientFault(code)) {
                        state.discard(ship, attempted.id());
                    }
                    traceFault(attempted, fault, stageFor(code), priorStagesCompleted(code));
                }
            } finally {
                probe.leave();
            }
            remaining--;
        }
        roundRobinOffset = (start + examined) % ordered.size();
    }

    /** Commits the admitted list in deterministic ship/id order and schedules later secondaries. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void commitResolved() {
        try {
            // A committed head exposes the next FIFO request. Resolve it against the newly
            // committed hull and shield state, within the existing per-ship and server budgets.
            // Planning an entire volley before any shield commit would use stale bank revisions.
            while (true) {
                int before = interactionsThisTick;
                commitResolvedPlans();
                // Each new round samples current live capacity after commits and abandoned plans.
                personnelDrawn.clear();
                invalidationReservations.clear();
                if (interactionsThisTick >= state.config().maxInteractionsPerTick()) {
                    break;
                }
                resolveRound();
                if (interactionsThisTick == before) {
                    break;
                }
            }
        } finally {
            // A listener that threw must not leave a committed plan in the queue to be re-run
            // against state it has already changed. Found by independent review.
            resolved.clear();
            invalidationReservations.clear();
        }
    }

    private void commitResolvedPlans() {
        resolved.sort(Comparator
                .comparingLong((Resolved value) -> value.queued().request().ship().ship().value())
                .thenComparingLong(value -> value.queued().id()));
        List<Resolved> batch = List.copyOf(resolved);
        resolved.clear();
        for (Resolved value : batch) {
            probe.enter(value.queued().request().ship(), TickWork.DAMAGE);
            try {
                ShipKey ship = value.queued().request().ship().ship();
                DamagePipeline pipeline = pipelines.get(ship);
                if (pipeline == null) {
                    traceFault(value.queued(), DamageFaultCode.SHIP_NOT_LOADED,
                            DamageStage.MUTATION_COMMIT);
                    continue;
                }
                var submitted = value.queued().request();
                if (!pipeline.invalidated(value.plan()) && value.personnel().stream().anyMatch(share ->
                        !entities.valid(value.bound().frame().dimension(), share,
                                PersonnelCauses.effectOf(submitted.causeRef()), submitted.origin(),
                                submitted.provenance(), !PersonnelCauses.isPersonal(submitted.causeRef())))) {
                    pipeline.abandon(value.plan());
                    traceFault(value.queued(), DamageFaultCode.BUDGET_DEFERRED, DamageStage.MUTATION_COMMIT);
                    continue;
                }
                if (pipeline.invalidated(value.plan())) {
                    traceFault(value.queued(), DamageFaultCode.BUDGET_DEFERRED,
                            DamageStage.MUTATION_COMMIT);
                    continue;
                }
                Optional<DamageFault> shieldPreflight = preflightShield(value);
                if (shieldPreflight.isPresent()) {
                    pipeline.abandon(value.plan());
                    DamageFault fault = shieldPreflight.orElseThrow();
                    if (!transientFault(fault.code())) {
                        state.discard(ship, value.queued().id());
                    }
                    traceFault(value.queued(), fault, DamageStage.MUTATION_COMMIT);
                    continue;
                }
                long pipelineFailuresBefore = pipeline.publicationFailures();
                long shieldFailuresBefore = shieldFeedbackFailureCount();
                ShieldSystem.HitTransaction hitTransaction = null;
                ShieldPowerSystem.ImpactTransaction impactTransaction = null;
                dev.voidcraft.domain.hullfield.HullFieldSystem.ImpactTransaction fieldTransaction = null;
                Optional<DamageFault> transactionFault = Optional.empty();
                DamageResult<DamageCommit> committed = null;
                var debits = new ArrayList<dev.voidcraft.model.weapon.EntityImpactPort.FieldDebit>();
                try {
                    if (value.shieldHit().isPresent()) {
                        var applied = shields.applyHitTransaction(
                                value.bound().ship(), value.shieldHit().orElseThrow(), tick);
                        if (applied.isAvailable()) {
                            hitTransaction = applied.orElseThrow();
                        } else {
                            transactionFault = Optional.of(mapShield(
                                    applied.fault().orElseThrow().code(), value.bound().ship()));
                        }
                    }
                    if (transactionFault.isEmpty() && value.shieldImpact().isPresent()) {
                        var applied = shieldPower.applyImpactTransaction(
                                value.shieldImpact().orElseThrow(), tick);
                        if (applied.isAvailable()) {
                            impactTransaction = applied.orElseThrow();
                        } else {
                            transactionFault = Optional.of(mapShield(
                                    applied.fault().orElseThrow().code(), value.bound().ship()));
                        }
                    }
                    if (transactionFault.isEmpty() && value.fieldImpact().isPresent() && hullFields.isPresent()) {
                        var applied = hullFields.orElseThrow().applyImpactTransaction(
                                value.fieldImpact().orElseThrow());
                        if (applied.isPresent()) {
                            fieldTransaction = applied.orElseThrow();
                        } else {
                            transactionFault = Optional.of(
                                    DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, value.bound().ship()));
                        }
                    }
                    if (transactionFault.isEmpty()) {
                        String cause = submitted.causeRef();
                        boolean heavy = !PersonnelCauses.isPersonal(cause) || PersonnelCauses.isAnnihilator(cause);
                        for (var share : value.personnel()) {
                            if (share.body().field().isEmpty()) continue;
                            var debit = entities.reserve(value.bound().frame().dimension(), share, heavy);
                            if (debit.isEmpty()) {
                                pipeline.abandon(value.plan());
                                transactionFault = Optional.of(
                                        DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, value.bound().ship()));
                                break;
                            }
                            debits.add(debit.orElseThrow());
                        }
                    }
                    if (transactionFault.isEmpty()) {
                        committed = pipeline.commit(DamageOrigin.SERVER, value.plan(), tick);
                        if (!committed.isAvailable()) {
                            transactionFault = Optional.of(committed.fault().orElseThrow());
                        }
                    }
                } catch (RuntimeException interrupted) {
                    for (int i = debits.size() - 1; i >= 0; i--) debits.get(i).rollback();
                    rollbackFieldTransaction(fieldTransaction);
                    rollbackShieldTransactions(impactTransaction, hitTransaction, interrupted);
                    traceFault(value.queued(), DamageFaultCode.BUDGET_DEFERRED,
                            DamageStage.MUTATION_COMMIT);
                    throw interrupted;
                }
                if (transactionFault.isPresent()) {
                    try {
                        for (int i = debits.size() - 1; i >= 0; i--) debits.get(i).rollback();
                        rollbackFieldTransaction(fieldTransaction);
                        rollbackShieldTransactions(impactTransaction, hitTransaction, null);
                    } catch (RuntimeException rollbackFailure) {
                        traceFault(value.queued(), DamageFaultCode.BUDGET_DEFERRED,
                                DamageStage.MUTATION_COMMIT);
                        throw rollbackFailure;
                    }
                    DamageFault fault = transactionFault.orElseThrow();
                    DamageFaultCode code = fault.code();
                    if (!transientFault(code)) {
                        state.discard(ship, value.queued().id());
                    }
                    traceFault(value.queued(), fault, DamageStage.MUTATION_COMMIT);
                    continue;
                }
                for (var debit : debits) {
                    try {
                        debit.publish();
                    } catch (RuntimeException failure) {
                        personnelFailures = saturatingAdd(personnelFailures, 1L);
                    }
                }
                if (hitTransaction != null) {
                    shields.publishHitTransaction(hitTransaction);
                }
                if (impactTransaction != null) {
                    shieldPower.publishImpactTransaction(impactTransaction);
                }
                if (fieldTransaction != null) {
                    hullFields.orElseThrow().publishImpactTransaction(fieldTransaction);
                }
                int refused = strikePersonnel(value);
                DamageCommit settled = pipeline.settlePersonnel(committed.orElseThrow(), refused);
                long pipelineFailuresAfter = pipeline.publicationFailures();
                if (pipelineFailuresAfter > pipelineFailuresBefore) {
                    damagePublicationFailures = saturatingAdd(
                            damagePublicationFailures,
                            pipelineFailuresAfter - pipelineFailuresBefore);
                }
                boolean feedbackDegraded = refused > 0 || pipelineFailuresAfter > pipelineFailuresBefore
                        || shieldFeedbackFailureCount() > shieldFailuresBefore;
                BoundedInvalidationQueue.OfferResult invalidation = pipeline
                        .invalidationFor(settled)
                        .map(invalidations::offerRegion)
                        .orElse(BoundedInvalidationQueue.OfferResult.ADDED);
                state.committed(ship, value.queued().id());
                long nextSequence = continueRay(value, settled.plan().energy().leftoverExit());
                int queuedSecondaries = enqueueSecondaries(
                        value.bound(), value.queued().request().provenance(), settled);
                traceCommit(
                        value,
                        settled,
                        invalidation,
                        queuedSecondaries,
                        feedbackDegraded);
                // After the whole transaction succeeded and after this plan's own ledger is complete,
                // never before. Before the transaction closed, an observer would see a plan whose
                // shield half might still roll back and would act on cells the hull still holds;
                // before the ledger, an observer that threw would take the secondary damage and the
                // commit trace with it. Found by independent review.
                // The shooter's answer, after the commit observers: it is told only what committed.
                notifyOutcome(new DamageOutcomeObserver.DamageOutcome(
                        value.queued(), Optional.of(settled.plan()),
                        value.shieldImpact().map(PlannedShieldImpact::outcome), Optional.empty(), tick, nextSequence,
                        value.carried()));
                notifyCommitObservers(settled.plan(), null);
            } finally {
                probe.leave();
            }
        }
    }

    /**
     * Tell every observer one plan committed, without letting one of them lose the rest.
     *
     * <p>Observers mark work dirty; none of them owns the commit. A listener that throws must not
     * silently drop another listener's notification, and it must not escape into the tick loop
     * with {@code resolved} half-drained, so failures are collected and rethrown once the whole
     * set has been notified.
     */
    private void notifyCommitObservers(DamagePlan plan, ContactDamageRequest contact) {
        RuntimeException failure = null;
        for (DamageCommitObserver observer : commitObservers) {
            try {
                if (contact == null) {
                    observer.onDamageCommitted(plan, tick);
                } else {
                    observer.onContactDamageCommitted(plan, tick, contact);
                }
            } catch (RuntimeException thrown) {
                if (contact != null) {
                    damagePublicationFailures = saturatingAdd(damagePublicationFailures, 1L);
                } else if (failure == null) {
                    failure = thrown;
                } else {
                    failure.addSuppressed(thrown);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private Optional<DamageFault> preflightShield(Resolved value) {
        if (value.shieldHit().isPresent()) {
            var classified = shields.validateCommit(
                    value.bound().ship(), value.shieldHit().orElseThrow());
            if (!classified.isAvailable()) {
                return Optional.of(mapShield(
                        classified.fault().orElseThrow().code(), value.bound().ship()));
            }
        }
        if (value.shieldImpact().isPresent()) {
            var impact = shieldPower.validateImpact(value.shieldImpact().orElseThrow());
            if (!impact.isAvailable()) {
                return Optional.of(mapShield(
                        impact.fault().orElseThrow().code(), value.bound().ship()));
            }
        }
        if (value.fieldImpact().isPresent() && hullFields.isPresent()
                && !hullFields.orElseThrow().validateImpact(value.fieldImpact().orElseThrow())) {
            // The section or field changed since the plan: resolve the hit again next tick.
            return Optional.of(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, value.bound().ship()));
        }
        return Optional.empty();
    }

    public List<DamageTrace> traces(ShipKey ship) {
        Deque<DamageTrace> found = traces.get(Objects.requireNonNull(ship, "ship"));
        return found == null ? List.of() : List.copyOf(found);
    }

    public Optional<DamagePipeline> pipeline(ShipKey ship) {
        return Optional.ofNullable(pipelines.get(Objects.requireNonNull(ship, "ship")));
    }

    public long feedbackFailureCount() {
        return saturatingAdd(damagePublicationFailures, shieldFeedbackFailureCount());
    }

    private long shieldFeedbackFailureCount() {
        return saturatingAdd(
                shields.publicationFailures(),
                saturatingAdd(
                        shieldPower.publicationFailures(), shieldPower.effectHookFailures()));
    }

    private void rollbackFieldTransaction(dev.voidcraft.domain.hullfield.HullFieldSystem.ImpactTransaction field) {
        if (field != null && hullFields.isPresent()) {
            hullFields.orElseThrow().rollbackImpactTransaction(field);
        }
    }

    private void rollbackShieldTransactions(
            ShieldPowerSystem.ImpactTransaction impact,
            ShieldSystem.HitTransaction hit,
            RuntimeException original) {
        RuntimeException rollbackFailure = null;
        if (impact != null) {
            try {
                shieldPower.rollbackImpactTransaction(impact);
            } catch (RuntimeException failed) {
                rollbackFailure = failed;
            }
        }
        if (hit != null) {
            try {
                shields.rollbackHitTransaction(hit);
            } catch (RuntimeException failed) {
                if (rollbackFailure == null) {
                    rollbackFailure = failed;
                } else {
                    rollbackFailure.addSuppressed(failed);
                }
            }
        }
        if (rollbackFailure != null) {
            if (original != null) {
                rollbackFailure.addSuppressed(original);
            }
            throw rollbackFailure;
        }
    }

    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.runsLifecycleFence()) {
            ShipKey ship = transition.after().ship();
            pipelines.remove(ship);
            frames.remove(ship);
            pendingContacts.remove(ship);
            contactReservations.remove(ship);
            resolved.removeIf(value -> value.queued().request().ship().ship().equals(ship));
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            state.retire(transition.after().ship());
            traces.remove(transition.after().ship());
        }
    }

    private DamageResult<Resolved> resolveOne(QueuedDamage queued) {
        ShipKey key = queued.request().ship().ship();
        BoundFrame bound = frames.get(key);
        DamagePipeline pipeline = pipelines.get(key);
        if (bound == null || pipeline == null) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.SHIP_NOT_LOADED, queued.request().ship()));
        }
        WorldPoint impact = bound.frame().toWorld(queued.localImpact());
        // The target-local impact follows the target across a deferred/retried resolve. The source
        // and its heading are world facts, however: reprojecting their cached local forms through
        // a later target frame would make an old TNT blast rotate or translate with that ship.
        // A banded blast follows the target too: its source and heading were the ship's, not the world's.
        boolean suffix = queued.request().ingress() == DamageIngress.INTERNAL_RAY_SUFFIX;
        boolean attached = suffix || queued.request().blastShell().isPresent();
        WorldPoint origin = queued.request().ingress() == DamageIngress.PRIMED_TNT_SHIELD_CONTACT || attached
                ? bound.frame().toWorld(queued.localOrigin()) : queued.request().origin();
        Optional<WorldVector> incoming = attached
                ? queued.localIncoming().map(bound.frame()::toWorld) : queued.request().incoming();
        Optional<WorldPoint> blastCentre = attached && queued.localBlastCentre().isPresent()
                ? queued.localBlastCentre().map(bound.frame()::toWorld) : queued.request().blastCentre();
        Optional<ShieldHitPlan> shieldHit = Optional.empty();
        Optional<PlannedShieldImpact> shieldImpact = Optional.empty();
        int absorbCap = 0;
        int bypassPermille = 1000;
        if (queued.request().ingress() == DamageIngress.PRIMARY
                || queued.request().ingress() == DamageIngress.PRIMED_TNT
                || queued.request().ingress() == DamageIngress.PRIMED_TNT_SHIELD_CONTACT) {
            var boundary = shields.resolveBoundary(
                    bound.ship(),
                    bound.version(),
                    origin,
                    impact,
                    ShieldHitCause.AUTHORITATIVE_IMPACT,
                    queued.request().causeRef());
            if (!boundary.isAvailable()) {
                return DamageResult.unavailable(mapShield(
                        boundary.fault().orElseThrow().code(), bound.ship()));
            }
            shieldHit = boundary.orElseThrow();
        } else if (queued.request().ingress() == DamageIngress.LEGACY_EXTERNAL) {
            var classified = shields.resolve(
                    bound.ship(),
                    bound.version(),
                    impact,
                    incoming,
                    Optional.empty(),
                    ShieldHitCause.AUTHORITATIVE_IMPACT,
                    queued.request().causeRef());
            if (!classified.isAvailable()) {
                return DamageResult.unavailable(mapShield(
                        classified.fault().orElseThrow().code(), bound.ship()));
            }
            shieldHit = Optional.of(classified.orElseThrow());
        }
        if (shieldHit.isPresent()) {
            var classification = shieldHit.orElseThrow().classification();
            var planned = shieldPower.planImpact(
                    bound.ship(),
                    classification.region(),
                    Optional.of(classification.localImpact()),
                    queued.request().energy(),
                    queued.request().attackerFrequencyDeciGhz(),
                    // ADR-0063's 2026-12-28 amendment: what struck rides to presentation, deciding nothing here.
                    queued.request().shieldSource());
            if (!planned.isAvailable()) {
                return DamageResult.unavailable(mapShield(
                        planned.fault().orElseThrow().code(), bound.ship()));
            }
            shieldImpact = Optional.of(planned.orElseThrow());
            absorbCap = shieldImpact.orElseThrow().outcome().absorbedEnergy();
            bypassPermille = shieldImpact.orElseThrow().outcome().bypassPermille();
        }
        // ADR-0108 Amendment 2 (the owner's rule, 2026-12-31): a torpedo or missile that collapses the face it struck
        // sends what is left to the hull cell its own path meets behind the skin, once, as a blast of only that
        // energy. The point is hers (kept in her cells at submit), so a hull that moved since is struck in the same
        // cell. A face that holds, a face this round did not collapse, and a round with no hull behind the skin
        // leave the blast at the skin, as before.
        boolean collapsedHere = shieldImpact.isPresent() && shieldImpact.orElseThrow().outcome().collapsedThisImpact();
        Optional<ModelPoint> carried = collapsedHere
                && EnergyAccount.afterShield(queued.request().energy(), absorbCap, bypassPermille).residual() > 0
                ? queued.localCarryCentre() : Optional.empty();
        if (carried.isPresent()) {
            blastCentre = Optional.of(bound.frame().toWorld(carried.orElseThrow()));
        }
        ModelPoint localStrike = carried.orElse(queued.localImpact());
        // ADR-0148: what got past the shield may meet a polarized hull section or a breach field.
        Optional<dev.voidcraft.domain.hullfield.PlannedFieldImpact> fieldImpact = Optional.empty();
        int fieldCap = 0;
        if (!suffix && hullFields.isPresent() && queued.request().ingress() != DamageIngress.INTERNAL_SECONDARY) {
            int residual = EnergyAccount.afterShield(queued.request().energy(), absorbCap, bypassPermille).residual();
            // ADR-0149: a ray fired from inside one of her rooms passes her exterior layers by, as a charge set off
            // there does: a crewman's shot at the inside of her plating does not drain the polarization outside it.
            Optional<ModelPoint> localOrigin = queued.request().kind().enumeratesVolume()
                    || queued.request().ingress() != DamageIngress.PRIMARY
                    ? Optional.empty() : Optional.of(queued.localOrigin());
            fieldImpact = hullFields.orElseThrow().planImpact(
                    bound.ship(), localStrike, localOrigin, residual, tick);
            fieldCap = fieldImpact.map(dev.voidcraft.domain.hullfield.PlannedFieldImpact::absorbed).orElse(0);
        }
        long attemptSequence = state.nextAttemptSequence(key);
        WorldPoint entry = suffix ? origin : queued.request().rayStart(impact);
        List<BodyInterception.Body> bodies = queued.request().kind().enumeratesVolume()
                ? bodiesInBlast(bound, queued.request(), blastCentre.orElse(impact))
                : bodiesOnWalk(bound, queued, entry, incoming);
        DamageHit hit = new DamageHit(
                bound.ship(),
                bound.version(),
                blastCentre.orElse(impact),
                incoming,
                queued.request().energy(),
                absorbCap,
                bypassPermille,
                queued.request().kind(),
                queued.request().blastRadiusCells(),
                queued.request().maxTravelCells(),
                queued.request().causeRef(),
                attemptSequence,
                queued.request().provenance(),
                fieldCap,
                bodies,
                queued.request().blastShell());
        DamageResult<DamagePlan> planned = pipeline.resolve(DamageOrigin.SERVER, hit,
                hit.kind() == DamageKind.RAY ? entry : hit.impact(),
                suffix || queued.request().ingress() == DamageIngress.PRIMARY);
        if (!planned.isAvailable()) {
            return DamageResult.unavailable(planned.fault().orElseThrow());
        }
        List<BodyInterception.Share> personnel = pipeline.lastPersonnelShares();
        return DamageResult.of(new Resolved(
                queued, bound, planned.orElseThrow(), shieldHit, shieldImpact, fieldImpact, personnel,
                pipeline.lastTail(), carried));
    }

    /**
     * The living bodies a ray's walk crosses, sampled now (ADR-0149).
     *
     * <p>Only bodies inside the struck ship's own block extent: the walk knows her cells and nothing beyond her (no
     * terrain, no other hull, no other shield), so a body past her far side is never charged from inside her. A body
     * containing the walk's start point stood in front of the hull and was counted by the shooter's own sweep; every
     * other body on the forward walk is inside. A body already given energy by an earlier plan this tick offers only
     * what it has left, so two beams through one corridor cannot both spend a crewman's whole capacity.
     */
    private List<BodyInterception.Body> bodiesOnWalk(
            BoundFrame bound, QueuedDamage queued, WorldPoint impact, Optional<WorldVector> incoming) {
        DamageRequest request = queued.request();
        if (request.rayContactsLeft() == 0 || request.causeRef().startsWith("ax07/probe/")) return List.of();
        if (request.kind().enumeratesVolume() || incoming.isEmpty()
                || entities == dev.voidcraft.model.weapon.EntityImpactPort.none()) {
            return List.of();
        }
        WorldVector heading = incoming.orElseThrow();
        double length = Math.sqrt(heading.x() * heading.x() + heading.y() * heading.y() + heading.z() * heading.z());
        if (!(length > 0.0)) {
            return List.of();
        }
        double scale = bound.frame().scale();
        double fullReach = DamagePipeline.rayReach(request.maxTravelCells(),
                bound.frame().toWorld(queued.localImpact()), impact) * scale;
        var extent = blocks.extentOf(bound.ship());
        if (!extent.isAvailable()) {
            return List.of();
        }
        WorldPoint ahead = new WorldPoint(impact.x() + heading.x() / length, impact.y() + heading.y() / length,
                impact.z() + heading.z() / length);
        ModelPoint start = bound.frame().toModel(impact);
        ModelPoint next = bound.frame().toModel(ahead);
        double[] direction = {next.x() - start.x(), next.y() - start.y(), next.z() - start.z()};
        double reach = Math.min(fullReach, leaves(extent.orElseThrow(), start, direction) * scale);
        if (!(reach > 1.0e-6)) {
            return List.of();
        }
        WorldPoint end = new WorldPoint(impact.x() + heading.x() / length * reach,
                impact.y() + heading.y() / length * reach, impact.z() + heading.z() / length * reach);
        List<dev.voidcraft.model.weapon.EntityImpactPort.BodyHit> hits;
        try {
            hits = entities.bodiesOn(bound.frame().dimension(), impact, end,
                    PersonnelCauses.effectOf(request.causeRef()), Optional.empty(), request.provenance());
        } catch (RuntimeException failed) {
            personnelFailures = saturatingAdd(personnelFailures, 1L);
            return List.of();
        }
        List<BodyInterception.Body> inside = new ArrayList<>();
        for (dev.voidcraft.model.weapon.EntityImpactPort.BodyHit hit : hits) {
            if (inside.size() >= request.rayContactsLeft()) break;
            BodyInterception.Body body = hit.body();
            int left = body.capacity() - personnelDrawn.getOrDefault(body.reservation(), 0);
            if (body.entry() <= 1.0e-9 || left <= 0) {
                continue;
            }
            // Re-expressed as a share of the request's full travel, the measure the pipeline's walk counts in.
            inside.add(new BodyInterception.Body(body.id(), Math.min(1.0, body.entry() * reach / fullReach),
                    left, body.field()));
        }
        return inside;
    }

    /** Vanilla explosions and the Nullstar wave have independent personnel ledgers. */
    private List<BodyInterception.Body> bodiesInBlast(BoundFrame bound, DamageRequest request, WorldPoint centre) {
        String cause = request.causeRef();
        if (request.ingress() != DamageIngress.PRIMARY || request.blastRadiusCells() <= 0
                || cause.startsWith("nullstar:") || cause.startsWith("ax07/probe/")
                || cause.equals("minecraft:explosion")
                || entities == dev.voidcraft.model.weapon.EntityImpactPort.none()) return List.of();
        var extent = blocks.extentOf(bound.ship());
        if (!extent.isAvailable()) return List.of();
        if (request.blastCrew().isPresent() && request.blastCrew().orElseThrow().isEmpty()) return List.of();
        var contacts = entities.splash(bound.frame().dimension(), centre,
                request.blastRadiusCells() * bound.frame().scale(), request.provenance());
        List<BodyInterception.Body> ordered = new ArrayList<>();
        for (var hit : contacts) {
            if (request.blastCrew().isPresent()
                    && entities.persistentActor(bound.frame().dimension(), hit.body().id())
                            .filter(request.blastCrew().get()::contains).isEmpty()) continue;
            // Keep both layers with the wearer, even when the field protrudes beyond the hull extent.
            var target = bound.frame().toModel(hit.ownerPoint()).containingCell();
            if (request.blastCrew().isEmpty() && !extent.orElseThrow().contains(target)) continue;
            if (request.blastShell().isPresent()) {
                var origin = bound.frame().toModel(centre).containingCell();
                long dx = (long) target.x() - origin.x(), dy = (long) target.y() - origin.y();
                long dz = (long) target.z() - origin.z();
                if (!request.blastShell().orElseThrow().contains(dx * dx + dy * dy + dz * dz)) continue;
            }
            var body = hit.body();
            int left = body.capacity() - personnelDrawn.getOrDefault(body.reservation(), 0);
            if (left > 0) ordered.add(new BodyInterception.Body(body.id(), body.entry(), left, body.field()));
        }
        return ordered;
    }

    /** How far along a ship-local ray, in model metres, it is when it last leaves a block region; zero if never. */
    static double leaves(dev.voidcraft.model.space.BlockRegion region, ModelPoint origin, double[] direction) {
        double norm = Math.sqrt(direction[0] * direction[0] + direction[1] * direction[1]
                + direction[2] * direction[2]);
        if (!(norm > 0.0)) {
            return 0.0;
        }
        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] low = {region.min().x(), region.min().y(), region.min().z()};
        double[] high = {region.max().x() + 1.0, region.max().y() + 1.0, region.max().z() + 1.0};
        double enter = 0.0;
        double leave = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            double d = direction[axis] / norm;
            if (Math.abs(d) < 1.0e-12) {
                if (o[axis] < low[axis] || o[axis] > high[axis]) {
                    return 0.0;
                }
                continue;
            }
            double t1 = (low[axis] - o[axis]) / d;
            double t2 = (high[axis] - o[axis]) / d;
            enter = Math.max(enter, Math.min(t1, t2));
            leave = Math.min(leave, Math.max(t1, t2));
        }
        return enter <= leave ? leave : 0.0;
    }

    /** Strikes the bodies a committed plan's walk stopped energy in, after the commit itself held (ADR-0149). */
    private int strikePersonnel(Resolved value) {
        if (value.personnel().isEmpty()) return 0;
        int refused = 0;
        DamageRequest request = value.queued().request();
        PersonnelEffect effect = PersonnelCauses.effectOf(request.causeRef());
        boolean shipBeam = !PersonnelCauses.isPersonal(request.causeRef());
        for (BodyInterception.Share share : value.personnel()) {
            if (share.body().field().isPresent()) continue;
            try {
                if (entities.commit(value.bound().frame().dimension(), share, effect,
                        request.origin(), request.provenance(), shipBeam,
                        PersonnelCauses.isAnnihilator(request.causeRef()))) continue;
            } catch (RuntimeException failed) {
                // The callback may already have applied damage. Reissuing its share risks a double hit.
                personnelFailures = saturatingAdd(personnelFailures, 1L);
                continue;
            }
            personnelFailures = saturatingAdd(personnelFailures, 1L);
            refused = Math.addExact(refused, share.absorbed());
        }
        return refused;
    }

    /** Only the settled remainder reaches the next contact. Each handoff consumes at least one contact. */
    private long continueRay(Resolved value, int remainder) {
        DamageRequest parent = value.queued().request();
        if (remainder == 0 || value.tail().isEmpty()) return 0;
        var tail = value.tail().orElseThrow();
        var bound = value.bound();
        var frame = bound.frame();
        var ray = new DamageRequest(bound.ship(), bound.version(), frame.toWorld(tail.anchor()),
                frame.toWorld(tail.entry()), Optional.of(frame.toWorld(tail.heading())), remainder,
                parent.attackerFrequencyDeciGhz(), DamageKind.RAY, DamageIngress.INTERNAL_RAY_SUFFIX,
                0, tail.cells(), parent.causeRef(), mintRequestSequence(bound.ship()), parent.provenance(),
                Optional.empty(), Optional.empty(), parent.shieldSource(), Optional.empty(), Optional.empty(),
                parent.rayContactsLeft() - value.personnel().size());
        return state.continueRay(ray, tail.anchor(), tail.entry(), tail.heading(), tick).isAvailable()
                ? ray.sequence() : 0;
    }

    private int enqueueSecondaries(BoundFrame bound, Optional<DamageProvenance> provenance, DamageCommit committed) {
        int queued = 0;
        int ordinal = 0;
        for (SecondaryProposal proposal : committed.plan().secondaryProposals()) {
            ordinal++;
            ModelPoint local = new ModelPoint(
                    proposal.cell().x() + 0.5,
                    proposal.cell().y() + 0.5,
                    proposal.cell().z() + 0.5);
            DamageRequest request = new DamageRequest(
                    bound.ship(),
                    bound.version(),
                    bound.frame().toWorld(local),
                    bound.frame().toWorld(local),
                    Optional.empty(),
                    proposal.blast().energy(),
                    dev.voidcraft.model.shield.ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                    DamageKind.SECONDARY_BLAST,
                    DamageIngress.INTERNAL_SECONDARY,
                    proposal.blast().radiusCells(),
                    0,
                    secondaryCause(proposal.causeRef(), committed.plan().sequence(), ordinal),
                    Math.max(1L, committed.plan().sequence()),
                    provenance);
            DamageResult<QueuedDamage> offered = state.enqueueSecondary(
                    request,
                    local,
                    Optional.<ModelVector>empty(),
                    proposal.cell(),
                    new TickStamp(Math.addExact(
                            tick.tick(), state.config().secondaryDelayTicks())));
            if (offered.isAvailable()) {
                queued++;
            }
        }
        return queued;
    }

    private void traceContact(DamagePlan plan, ContactDamageRequest request, int secondaries,
            boolean feedbackDegraded) {
        int eu = plan.energy().incoming();
        List<DamageStageReport> stages = List.of(
                report(DamageStage.WEAPON_PROJECTILE, DamageStageStatus.RESOLVED, eu, eu, "CONTACT patch"),
                report(DamageStage.SHIELD_RESOLUTION, DamageStageStatus.SKIPPED, eu, eu,
                        "shield=" + request.shield() + ":hullField=" + request.hullField()),
                report(DamageStage.BYPASS, DamageStageStatus.SKIPPED, eu, eu, "caller supplied residual"),
                report(DamageStage.MATERIAL_ARMOR, DamageStageStatus.SKIPPED, eu, eu, "mechanical plan"),
                report(DamageStage.PENETRATION, DamageStageStatus.SKIPPED, eu, eu, "ordered contact cells"),
                report(DamageStage.BLOCK_COMPONENT, DamageStageStatus.COMMITTED, eu, 0,
                        "blocks=" + plan.integrityChanges().size() + ":components=" + plan.componentStrikes().size()),
                report(DamageStage.SECONDARY_EXPLOSION,
                        plan.secondaryProposals().isEmpty() ? DamageStageStatus.SKIPPED
                                : secondaries == plan.secondaryProposals().size()
                                        ? DamageStageStatus.RESOLVED : DamageStageStatus.REFUSED,
                        0, 0, "queued=" + secondaries + ":proposed=" + plan.secondaryProposals().size()),
                report(DamageStage.MUTATION_COMMIT, DamageStageStatus.COMMITTED, 0, 0,
                        "units=" + plan.mutationUnits()),
                report(DamageStage.TOPOLOGY_INVALIDATION, DamageStageStatus.COMMITTED, 0, 0,
                        "exact contact region enqueued"),
                report(DamageStage.CAUSAL_FEEDBACK, feedbackDegraded ? DamageStageStatus.DEFERRED
                        : journal.isPresent() ? DamageStageStatus.COMMITTED : DamageStageStatus.SKIPPED,
                        0, 0, "cause=" + boundedCause(plan.causeRef())));
        appendTrace(new DamageTrace(plan.ship().ship(), plan.hitId(), plan.sequence(), tick, stages, Optional.empty()));
    }

    private void traceCommit(
            Resolved resolvedValue,
            DamageCommit commit,
            BoundedInvalidationQueue.OfferResult invalidation,
            int secondaries,
            boolean feedbackDegraded) {
        DamagePlan plan = commit.plan();
        List<DamageStageReport> stages = List.of(
                report(DamageStage.WEAPON_PROJECTILE, DamageStageStatus.RESOLVED,
                        plan.energy().incoming(), plan.energy().incoming(),
                        "authoritative request accepted"),
                report(DamageStage.SHIELD_RESOLUTION,
                        resolvedValue.shieldHit().isPresent()
                                ? DamageStageStatus.COMMITTED : DamageStageStatus.SKIPPED,
                        plan.energy().incoming(), plan.energy().residual(),
                        shieldDetail(resolvedValue.queued().request().ingress(),
                                resolvedValue.shieldHit().isPresent(),
                                "absorbed=" + plan.energy().shieldAbsorbed())),
                report(DamageStage.BYPASS, DamageStageStatus.RESOLVED,
                        plan.energy().residual(), plan.energy().residual(),
                        "bypassed=" + plan.energy().bypassed()),
                report(DamageStage.MATERIAL_ARMOR, DamageStageStatus.RESOLVED,
                        plan.energy().residual(), plan.energy().residual() - plan.energy().armorSpent(),
                        "armorSpent=" + plan.energy().armorSpent()
                                + ":materials=" + materialSummary(plan)),
                report(DamageStage.PENETRATION, DamageStageStatus.RESOLVED,
                        plan.energy().residual() - plan.energy().armorSpent(),
                        plan.energy().leftoverExit(),
                        "toughness=" + plan.energy().toughnessSpent()
                                + ":stopped=" + plan.energy().stopped()),
                report(DamageStage.BLOCK_COMPONENT,
                        plan.integrityChanges().isEmpty() && plan.componentStrikes().isEmpty()
                                ? DamageStageStatus.SKIPPED : DamageStageStatus.COMMITTED,
                        plan.energy().leftoverExit(), plan.energy().leftoverExit(),
                        "blocks=" + plan.integrityChanges().size()
                                + ":components=" + plan.componentStrikes().size()),
                report(DamageStage.SECONDARY_EXPLOSION,
                        plan.secondaryProposals().isEmpty()
                                ? DamageStageStatus.SKIPPED
                                : secondaries == plan.secondaryProposals().size()
                                ? DamageStageStatus.RESOLVED : DamageStageStatus.REFUSED,
                        0, 0, "queued=" + secondaries
                                + ":refused="
                                + (plan.secondaryProposals().size() - secondaries)
                                + ":proposed=" + plan.secondaryProposals().size()),
                report(DamageStage.MUTATION_COMMIT, DamageStageStatus.COMMITTED,
                        0, 0, "units=" + plan.mutationUnits()),
                report(DamageStage.TOPOLOGY_INVALIDATION,
                        plan.dirtyRegion().isEmpty()
                                ? DamageStageStatus.SKIPPED
                                : invalidation == BoundedInvalidationQueue.OfferResult.REJECTED
                                ? DamageStageStatus.DEFERRED : DamageStageStatus.COMMITTED,
                        0, 0, "queue=" + invalidation),
                report(DamageStage.CAUSAL_FEEDBACK,
                        feedbackDegraded
                                ? DamageStageStatus.DEFERRED
                                : journal.isPresent()
                                ? DamageStageStatus.COMMITTED : DamageStageStatus.SKIPPED,
                        0, 0, "cause=" + boundedCause(plan.causeRef())
                                + (feedbackDegraded ? ":publicationDegraded" : "")));
        appendTrace(new DamageTrace(
                plan.ship().ship(),
                resolvedValue.queued().id(),
                resolvedValue.queued().request().sequence(),
                tick,
                stages,
                Optional.empty()));
    }

    private void traceFault(QueuedDamage queued, DamageFaultCode code, DamageStage stage) {
        traceFault(queued, DamageFault.of(code, queued.request().ship()), stage);
    }

    private void traceFault(
            QueuedDamage queued,
            DamageFaultCode code,
            DamageStage stage,
            boolean priorStagesCompleted) {
        traceFault(
                queued,
                DamageFault.of(code, queued.request().ship()),
                stage,
                priorStagesCompleted);
    }

    private void traceFault(QueuedDamage queued, DamageFault fault, DamageStage stage) {
        traceFault(queued, fault, stage, true);
    }

    private void traceFault(
            QueuedDamage queued,
            DamageFault fault,
            DamageStage stage,
            boolean priorStagesCompleted) {
        DamageFaultCode code = fault.code();
        DamageStageStatus status = transientFault(code)
                ? DamageStageStatus.DEFERRED : DamageStageStatus.REFUSED;
        List<DamageStageReport> stages = new ArrayList<>(DamageStage.values().length);
        for (DamageStage candidate : DamageStage.values()) {
            if (candidate == stage) {
                stages.add(report(candidate, status, queued.request().energy(),
                        queued.request().energy(), "fault=" + code
                                + fault.detail().map(value -> ":reason=" + value).orElse("")));
            } else if (candidate.ordinal() < stage.ordinal()) {
                stages.add(report(candidate,
                        priorStagesCompleted
                                ? DamageStageStatus.RESOLVED : DamageStageStatus.SKIPPED,
                        priorStagesCompleted ? queued.request().energy() : 0,
                        priorStagesCompleted ? queued.request().energy() : 0,
                        priorStagesCompleted
                                ? "completed before " + stage
                                : "not entered before " + stage + " preflight"));
            } else {
                stages.add(report(candidate, DamageStageStatus.SKIPPED,
                        0, 0, "not reached after " + stage));
            }
        }
        appendTrace(new DamageTrace(
                queued.request().ship().ship(),
                queued.id(),
                queued.request().sequence(),
                tick,
                stages,
                Optional.of(code)));
        if (!transientFault(code)) {
            // A terminal refusal is the request's end; a transient one leaves it queued to retry.
            notifyOutcome(new DamageOutcomeObserver.DamageOutcome(
                    queued, Optional.empty(), Optional.empty(), Optional.of(code), tick));
        }
    }

    private void traceTopologyDeferral(Resolved resolvedValue) {
        QueuedDamage queued = resolvedValue.queued();
        DamagePlan plan = resolvedValue.plan();
        List<DamageStageReport> stages = List.of(
                report(DamageStage.WEAPON_PROJECTILE, DamageStageStatus.RESOLVED,
                        plan.energy().incoming(), plan.energy().incoming(),
                        "authoritative request accepted"),
                report(DamageStage.SHIELD_RESOLUTION,
                        resolvedValue.shieldHit().isPresent()
                                ? DamageStageStatus.RESOLVED : DamageStageStatus.SKIPPED,
                        plan.energy().incoming(), plan.energy().residual(),
                        shieldDetail(queued.request().ingress(), resolvedValue.shieldHit().isPresent(),
                                "planned absorbed=" + plan.energy().shieldAbsorbed())),
                report(DamageStage.BYPASS, DamageStageStatus.RESOLVED,
                        plan.energy().residual(), plan.energy().residual(),
                        "bypassed=" + plan.energy().bypassed()),
                report(DamageStage.MATERIAL_ARMOR, DamageStageStatus.RESOLVED,
                        plan.energy().residual(), plan.energy().residual() - plan.energy().armorSpent(),
                        "armorSpent=" + plan.energy().armorSpent()
                                + ":materials=" + materialSummary(plan)),
                report(DamageStage.PENETRATION, DamageStageStatus.RESOLVED,
                        plan.energy().residual() - plan.energy().armorSpent(),
                        plan.energy().leftoverExit(),
                        "toughness=" + plan.energy().toughnessSpent()
                                + ":stopped=" + plan.energy().stopped()),
                report(DamageStage.BLOCK_COMPONENT, DamageStageStatus.RESOLVED,
                        plan.energy().leftoverExit(), plan.energy().leftoverExit(),
                        "plannedBlocks=" + plan.integrityChanges().size()
                                + ":plannedComponents=" + plan.componentStrikes().size()),
                report(DamageStage.SECONDARY_EXPLOSION,
                        plan.secondaryProposals().isEmpty()
                                ? DamageStageStatus.SKIPPED : DamageStageStatus.RESOLVED,
                        0, 0, "planned=" + plan.secondaryProposals().size()),
                report(DamageStage.MUTATION_COMMIT, DamageStageStatus.SKIPPED, 0, 0,
                        "commit not entered without a topology reservation"),
                report(DamageStage.TOPOLOGY_INVALIDATION, DamageStageStatus.DEFERRED, 0, 0,
                        "fault=" + DamageFaultCode.TOPOLOGY_DEFERRED),
                report(DamageStage.CAUSAL_FEEDBACK, DamageStageStatus.SKIPPED, 0, 0,
                        "not reached after topology-capacity preflight"));
        appendTrace(new DamageTrace(
                queued.request().ship().ship(),
                queued.id(),
                queued.request().sequence(),
                tick,
                stages,
                Optional.of(DamageFaultCode.TOPOLOGY_DEFERRED)));
    }

    private void appendTrace(DamageTrace trace) {
        Deque<DamageTrace> ring = traces.computeIfAbsent(trace.ship(), ignored -> new ArrayDeque<>());
        while (ring.size() >= state.config().maxTraceEntries()) {
            ring.removeFirst();
        }
        ring.addLast(trace);
    }

    /** Shared P8 block-plan identity source for damage-derived hull consequences. */
    @CalledIn(TickPhase.P8_COMMIT)
    public long nextBlockPlanId() {
        if (nextBlockPlanId == Long.MAX_VALUE) {
            throw new IllegalStateException("damage block-plan identity exhausted");
        }
        return nextBlockPlanId++;
    }

    private static DamageStageReport report(
            DamageStage stage,
            DamageStageStatus status,
            int energyIn,
            int energyOut,
            String detail) {
        return new DamageStageReport(stage, status, energyIn, energyOut, detail);
    }

    private static boolean transientFault(DamageFaultCode code) {
        return switch (code) {
            case EPOCH_SUPERSEDED, SHIP_NOT_LOADED, REGION_NOT_RESIDENT, RATE_LIMITED,
                    BUDGET_DEFERRED, SERVER_BUDGET_DEFERRED, TOPOLOGY_DEFERRED -> true;
            case UNAUTHORIZED_ORIGIN, INTERNAL_INGRESS_FORBIDDEN, STALE_SEQUENCE, INVALID_HIT,
                    PROTECTED, CROSS_OWNER, STATE_CAPACITY -> false;
        };
    }

    private static DamageStage stageFor(DamageFaultCode code) {
        return switch (code) {
            case PROTECTED -> DamageStage.MUTATION_COMMIT;
            case BUDGET_DEFERRED, SERVER_BUDGET_DEFERRED, TOPOLOGY_DEFERRED, RATE_LIMITED ->
                    DamageStage.MUTATION_COMMIT;
            case REGION_NOT_RESIDENT, SHIP_NOT_LOADED, EPOCH_SUPERSEDED ->
                    DamageStage.WEAPON_PROJECTILE;
            case INVALID_HIT -> DamageStage.SHIELD_RESOLUTION;
            case STATE_CAPACITY -> DamageStage.BLOCK_COMPONENT;
            case UNAUTHORIZED_ORIGIN, INTERNAL_INGRESS_FORBIDDEN, STALE_SEQUENCE, CROSS_OWNER ->
                    DamageStage.WEAPON_PROJECTILE;
        };
    }

    private static boolean priorStagesCompleted(DamageFaultCode code) {
        return code != DamageFaultCode.PROTECTED
                && code != DamageFaultCode.RATE_LIMITED
                && code != DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN;
    }

    private static DamageFault mapShield(ShieldFaultCode code, ShipHandle ship) {
        return DamageFault.of(switch (code) {
            case SHIP_NOT_LOADED -> DamageFaultCode.SHIP_NOT_LOADED;
            case EPOCH_SUPERSEDED -> DamageFaultCode.EPOCH_SUPERSEDED;
            case FRAME_VERSION_MISMATCH, INVALID_IMPACT, SHIELD_UNKNOWN,
                    EMITTER_INVALID, UNAUTHORIZED_ORIGIN, OVERCHARGE_LIMIT, FREQUENCY_LIMIT ->
                    DamageFaultCode.INVALID_HIT;
            case STALE_REVISION, QUADRANT_UNAVAILABLE -> DamageFaultCode.BUDGET_DEFERRED;
        }, ship);
    }

    private static String secondaryCause(String parent, long sequence, int ordinal) {
        String suffix = ":secondary:" + sequence + ":" + ordinal;
        int keep = Math.min(parent.length(), 256 - suffix.length());
        return parent.substring(0, keep) + suffix;
    }

    private static String shieldDetail(DamageIngress ingress, boolean intercepted, String detail) {
        if (intercepted) {
            return detail;
        }
        return switch (ingress) {
            case PRIMARY -> "origin did not cross an active shield envelope";
            case PRIMED_TNT -> "primed TNT detonated inside the visible bubble or crossed no active field";
            case PRIMED_TNT_SHIELD_CONTACT -> "primed TNT shield contact crossed no active field";
            case INTERNAL_RAY_SUFFIX -> "continued behind a committed ray contact";
            case INTERNAL_SECONDARY -> "internal secondary bypassed shields";
            case LEGACY_EXTERNAL -> "legacy external request bypassed no active shield";
            case ENVIRONMENT -> "environmental heat already passed the thermal shield";
        };
    }

    private static String boundedCause(String cause) {
        return cause.length() <= 120 ? cause : cause.substring(0, 120);
    }

    private static long saturatingAdd(long left, long right) {
        return Long.MAX_VALUE - left < right ? Long.MAX_VALUE : left + right;
    }

    private static String materialSummary(DamagePlan plan) {
        if (plan.affectedMaterials().isEmpty()) {
            return "none";
        }
        String joined = plan.affectedMaterials().stream()
                .limit(4L)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.joining(","));
        if (plan.affectedMaterials().size() > 4) {
            joined += ",+" + (plan.affectedMaterials().size() - 4);
        }
        return joined.length() <= 100 ? joined : joined.substring(0, 100);
    }

    private record BoundFrame(ShipHandle ship, long version, ShipFrame frame) {
    }

    private record Resolved(
            QueuedDamage queued,
            BoundFrame bound,
            DamagePlan plan,
            Optional<ShieldHitPlan> shieldHit,
            Optional<PlannedShieldImpact> shieldImpact,
            Optional<dev.voidcraft.domain.hullfield.PlannedFieldImpact> fieldImpact,
            List<BodyInterception.Share> personnel,
            Optional<DamagePipeline.RayTail> tail,
            Optional<ModelPoint> carried) {

        private Resolved {
            personnel = List.copyOf(personnel);
            Objects.requireNonNull(carried, "carried");
            Objects.requireNonNull(queued, "queued");
            Objects.requireNonNull(bound, "bound");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(shieldHit, "shieldHit");
            Objects.requireNonNull(shieldImpact, "shieldImpact");
            Objects.requireNonNull(fieldImpact, "fieldImpact");
        }
    }
}
