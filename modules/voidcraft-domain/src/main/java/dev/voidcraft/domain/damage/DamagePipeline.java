package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.collision.ContactCrushView;
import dev.voidcraft.domain.collision.ContactDamagePlan;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.ExplosionVolume;
import dev.voidcraft.model.damage.GridTraversal;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.damage.SecondaryBlast;
import dev.voidcraft.model.damage.SecondaryProposal;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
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
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative P7 resolve / P8 planning core for the weapon-to-physical-consequence pipeline.
 *
 * <p>Clients never enter here through {@link DamageCommands}. The hull is sampled only after the
 * origin, epoch, replay, rate, protection, and geometric gates. A non-resident cell defers the
 * whole interaction. A plan is bounded by the tier's maximum single plan at resolve time.
 *
 * <p>Resolution reads a <em>tick-local</em> view: every plan admitted earlier in this tick is
 * overlaid on committed occupancy, so a second hit in the same tick sees the block the first hit
 * already destroyed and the component it already disabled (ADR-0002 P7). Without that overlay,
 * committing two same-tick plans in sequence would let the second plan's absolute health value
 * resurrect a component the first plan destroyed.
 */
@CalledOn(ThreadRole.GAME)
public final class DamagePipeline {

    private static final Set<CausalConsumer> JOURNAL_CONSUMERS = Set.of(
            CausalConsumer.DIAGNOSTIC,
            CausalConsumer.PRESENTATION,
            CausalConsumer.ALERT,
            CausalConsumer.TASK);

    private final DamageHull hull;
    private final MaterialCatalog catalog;
    private final DamageConfig config;
    private final ProtectionPolicy protection;
    private final DamageAdmission admission;
    private final DamageWorkBudget server;
    private final DamageState damageState;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<Long, Long> lastSeenSequence = new LinkedHashMap<>();
    private final Map<Long, Long> lastCommittedSequence = new LinkedHashMap<>();
    /** Tick-local block overlay from plans admitted but not yet committed. */
    private final Map<BlockCell, BlockTypeId> pendingBlocks = new LinkedHashMap<>();
    /** Tick-local component-health overlay from plans admitted but not yet committed. */
    private final Map<ComponentKey, ComponentHealth> pendingHealth = new LinkedHashMap<>();
    /** Tick-local remaining-integrity overlay from plans admitted this tick. */
    private final Map<BlockCell, PendingIntegrity> pendingIntegrity = new LinkedHashMap<>();
    /** What each staged plan overwrote in the overlay, so a plan that dies can be unstaged. */
    private final Map<Long, List<Undo>> stagedUndo = new LinkedHashMap<>();
    private final Map<Long, DamagePlan> stagedPlans = new LinkedHashMap<>();
    /** Later plans that must be resolved again after an earlier staged plan was refused. */
    private final Set<Long> invalidatedHitIds = new LinkedHashSet<>();
    /** Exact tick-local hits behind admitted plans; never sourced from a P8 caller's plan copy. */
    private final Map<DamagePlan, DamageHit> admittedHits = new IdentityHashMap<>();
    private final Map<DamagePlan, ContactAdmission> admittedContacts = new IdentityHashMap<>();
    private Optional<BoundView> bound = Optional.empty();
    private Optional<DamageCommit> lastCommit = Optional.empty();
    private List<BodyInterception.Share> lastPersonnel = List.of();
    private Optional<RayTail> lastTail = Optional.empty();

    /** First untouched solid, entry past the last paid contact and the remaining cell budget. */
    record RayTail(ModelPoint anchor, ModelPoint entry, ModelVector heading, int cells) {}

    Optional<RayTail> lastTail() {
        return lastTail;
    }
    private long invalidationVersion;
    private long publicationFailures;

    /**
     * @param hull occupancy
     * @param catalog materials
     * @param config the server-configured limits
     * @param protection the server-configured grief/ownership/salvage gate
     * @param server the server-wide total-work budget shared with every other ship
     * @param journal optional causal journal
     */
    public DamagePipeline(
            DamageHull hull,
            MaterialCatalog catalog,
            DamageConfig config,
            ProtectionPolicy protection,
            DamageWorkBudget server,
            Optional<BoundedCausalJournal> journal) {
        this(
                hull,
                catalog,
                config,
                protection,
                server,
                journal,
                new DamageState(DamageRuntimeConfig.defaults()));
    }

    /** The production constructor with durable partial-integrity and queue state. */
    public DamagePipeline(
            DamageHull hull,
            MaterialCatalog catalog,
            DamageConfig config,
            ProtectionPolicy protection,
            DamageWorkBudget server,
            Optional<BoundedCausalJournal> journal,
            DamageState damageState) {
        this.hull = Objects.requireNonNull(hull, "hull");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.config = Objects.requireNonNull(config, "config");
        this.protection = Objects.requireNonNull(protection, "protection");
        this.server = Objects.requireNonNull(server, "server");
        this.damageState = Objects.requireNonNull(damageState, "damageState");
        this.admission = new DamageAdmission(
                config.budget(), config.maxResolvesPerShipPerTick(), this.server);
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * The bodies inside the walk of the plan this pipeline resolved last, and what each stopped (ADR-0149). Read by
     * the engine immediately after {@link #resolve}; empty when no phased contact was reached.
     *
     * @return the shares
     */
    public List<BodyInterception.Share> lastPersonnelShares() {
        return lastPersonnel;
    }

    /** Where a ray from {@code origin} along unit {@code unit} leaves a cell's box, in model metres. */
    static double cellExitMetres(ModelPoint origin, ModelVector unit, BlockCell cell) {
        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {unit.x(), unit.y(), unit.z()};
        double[] low = {cell.x(), cell.y(), cell.z()};
        double exit = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1.0e-12) {
                continue;
            }
            double t1 = (low[axis] - o[axis]) / d[axis];
            double t2 = (low[axis] + 1.0 - o[axis]) / d[axis];
            exit = Math.min(exit, Math.max(t1, t2));
        }
        return Double.isFinite(exit) ? exit : 0.0;
    }

    /** Where a ray from {@code origin} along unit {@code unit} enters a cell's box, in model metres. */
    static double cellEntryMetres(ModelPoint origin, ModelVector unit, BlockCell cell) {
        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {unit.x(), unit.y(), unit.z()};
        double[] low = {cell.x(), cell.y(), cell.z()};
        double enter = 0.0;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1.0e-12) {
                continue;
            }
            double t1 = (low[axis] - o[axis]) / d[axis];
            double t2 = (low[axis] + 1.0 - o[axis]) / d[axis];
            enter = Math.max(enter, Math.min(t1, t2));
        }
        return enter;
    }

    /** Preserve the physical line through the first voxel, including grazing entries near a face. */
    private static ModelPoint rayAnchor(ModelPoint entry, ModelVector unit, ModelPoint fallback) {
        BlockCell first = fallback.containingCell();
        double near = cellEntryMetres(entry, unit, first);
        double far = cellExitMetres(entry, unit, first);
        if (far <= near) return fallback;
        ModelPoint contact = entry.plus(unit.scaled(near + Math.min(1e-6, (far - near) * .5)));
        return contact.containingCell().equals(first) ? contact : fallback;
    }

    // A ray may have crossed empty space before its first sample. Use this same
    // distance to scale both the entity query and the physical contact fractions.
    static double rayReach(int cells, dev.voidcraft.model.space.WorldPoint anchor,
            dev.voidcraft.model.space.WorldPoint entry) {
        return Math.min(DamageConfig.SCAN_CEILING, cells + anchor.minus(entry).length());
    }

    private static double inset(double value, int cell) {
        return Math.max(cell + 1e-6, Math.min(cell + 1 - 1e-6, value));
    }

    public DamageHull hull() {
        return hull;
    }

    public DamageAdmission admission() {
        return admission;
    }

    public DamageConfig config() {
        return config;
    }

    public DamageState damageState() {
        return damageState;
    }

    public Optional<DamageCommit> lastCommit() {
        return lastCommit;
    }

    /** Number of causal publications degraded after an authoritative commit. */
    public long publicationFailures() {
        return publicationFailures;
    }

    /**
     * The connectivity observation of the last <em>committed</em> plan.
     *
     * <p>Deliberately not "the last observation made": a resolve that was deferred, refused, or
     * never committed changed nothing, and publishing its verdict would make the diagnostic
     * surface report a severed hull for a plan that touched no cell.
     *
     * @return the committed observation, empty before the first commit
     */
    public Optional<SplitObservation> lastSplit() {
        return lastCommit.map(DamageCommit::split);
    }

    /**
     * The tick-local occupancy view: committed hull with this tick's admitted plans overlaid.
     *
     * @return the view the resolve and the split observation share
     */
    public CellOccupancy occupancyView() {
        return cell -> sampleWithPending(cell).map(OpenCells::holdsBlock);
    }

    /**
     * Bind the P1-fixed frame this tick's hits must use.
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
        bound = Optional.of(new BoundView(ship, frameVersion, frame));
    }

    /**
     * Opens a tick's admission window and discards the previous tick's staged view.
     *
     * @param tick the tick
     */
    public void beginTick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        admission.beginTick();
        server.beginTick(tick);
        pendingBlocks.clear();
        pendingHealth.clear();
        pendingIntegrity.clear();
        stagedUndo.clear();
        stagedPlans.clear();
        invalidatedHitIds.clear();
        admittedHits.clear();
        admittedContacts.clear();
    }

    /**
     * Resolve a server-authored hit into a plan. P7 starts the queue; P8 may resolve the next
     * FIFO head after committing its predecessor so shields and hull state stay current.
     *
     * @param origin who offered the command
     * @param hit the hit
     * @return a plan, or a named fault
     */
    @CalledIn({TickPhase.P7_RESOLVE_INTERACTIONS, TickPhase.P8_COMMIT})
    public DamageResult<DamagePlan> resolve(DamageOrigin origin, DamageHit hit) {
        return resolve(origin, hit, hit.impact());
    }

    /** The voxel walk starts just inside its first cell. Distances start at the physical surface. */
    DamageResult<DamagePlan> resolve(DamageOrigin origin, DamageHit hit, dev.voidcraft.model.space.WorldPoint entry) {
        return resolve(origin, hit, entry, false);
    }

    DamageResult<DamagePlan> resolve(DamageOrigin origin, DamageHit hit, dev.voidcraft.model.space.WorldPoint entry,
            boolean commitBodies) {
        lastPersonnel = List.of();
        lastTail = Optional.empty();
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(hit, "hit");
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, hit.ship()));
        }
        if (!hull.loaded()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, hit.ship()));
        }
        if (!hull.handle().ship().equals(hit.ship().ship())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.CROSS_OWNER, hit.ship()));
        }
        if (!hull.handle().equals(hit.ship())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.EPOCH_SUPERSEDED, hit.ship()));
        }
        if (!admittedContacts.isEmpty()) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, hit.ship(), "CONTACT_PENDING"));
        }
        // Replay is checked before the rate budget so that a flood of replayed packets is charged
        // as replay and cannot spend the rate the legitimate hits of this tick need (D10).
        long lastSeen = lastSeenSequence.getOrDefault(hit.ship().ship().value(), 0L);
        if (hit.sequence() <= lastSeen) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, hit.ship()));
        }
        DamageResult<Boolean> rate = admission.tryResolve(hit.ship());
        if (!rate.isAvailable()) {
            return DamageResult.unavailable(rate.fault().orElseThrow());
        }
        ProtectionVerdict verdict = evaluateProtection(hit);
        if (!verdict.allowed()) {
            // The denial consumes the sequence so a retry cannot bypass the hook by replaying.
            lastSeenSequence.put(hit.ship().ship().value(), hit.sequence());
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.PROTECTED, hit.ship(), verdict.reason()));
        }
        if (bound.isEmpty() || bound.get().frameVersion != hit.frameVersion()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
        }
        BoundView view = bound.get();
        if (!view.ship.equals(hit.ship())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.EPOCH_SUPERSEDED, hit.ship()));
        }
        if (!view.frame.isUnitScale()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
        }
        if (hit.kind().enumeratesVolume() && hit.blastRadiusCells() > config.maxBlastRadiusCells()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
        }
        DamageResult<DamagePlan> resolved = resolveOccupied(hit, view, entry, commitBodies);
        if (!resolved.isAvailable()) {
            return resolved;
        }
        if (!damageState.canApplyIntegrity(
                hit.ship().ship(), resolved.orElseThrow().integrityChanges())) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.STATE_CAPACITY,
                    hit.ship(),
                    "integrity entries=" + damageState.config().maxIntegrityEntriesPerShip()));
        }
        lastSeenSequence.put(hit.ship().ship().value(), hit.sequence());
        DamageResult<DamagePlan> admitted = admission.admit(resolved.orElseThrow());
        if (admitted.isAvailable()) {
            if (admitted.orElseThrow().truncated()) {
                // Counted at admission, not at resolve: a truncation the tick never took on is
                // not a queue signal about the tick's work.
                admission.countTruncated();
            }
            stage(admitted.orElseThrow());
            admittedHits.put(admitted.orElseThrow(), hit);
        }
        return admitted;
    }

    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    DamageResult<DamagePlan> resolveContact(ContactDamageRequest request, ContactCrushView view,
            MechanicalCellDamage mechanical, TickStamp tick) {
        ShipHandle ship = request.ship();
        var rate = admission.tryResolve(ship);
        if (!rate.isAvailable()) {
            return DamageResult.unavailable(rate.fault().orElseThrow());
        }
        if (!stagedPlans.isEmpty()) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, ship, "CONTACT_REQUIRES_COMMITTED_HULL"));
        }
        ContactDamagePlan patch = request.plan();
        if (patch.deferred()) {
            return DamageResult.unavailable(contactFault(ship, patch.stop(), Optional.empty()));
        }
        if (patch.changes().isEmpty() && patch.shocks().isEmpty()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, ship, "CONTACT_READ_ONLY"));
        }
        if (patch.scannedCells() > config.maxScanCellsPerHit()
                || patch.mutationUnits() > admission.budget().maxSinglePlan()) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.BUDGET_DEFERRED, ship, "CONTACT_SLICE_EXCEEDS_ADMISSION"));
        }
        ContactAdmission context = new ContactAdmission(request, view, mechanical);
        Optional<DamageFault> fault = validateContact(context, tick);
        if (fault.isPresent()) {
            return DamageResult.unavailable(fault.orElseThrow());
        }

        var integrity = new ArrayList<BlockIntegrityChange>(patch.changes().size());
        var mutations = new ArrayList<BlockMutation>();
        var strikes = new ArrayList<ComponentStrike>();
        var affectedMaterials = new LinkedHashSet<dev.voidcraft.model.damage.MaterialId>();
        var proposals = new ArrayList<SecondaryProposal>();
        var dirty = new ArrayList<BlockCell>(patch.changes().size());
        var emptied = new LinkedHashSet<BlockCell>();
        for (var change : patch.changes()) {
            BlockIntegrityChange cell = change.integrity();
            MaterialProfile profile = catalog.profileOf(cell.type());
            integrity.add(cell);
            change.block().ifPresent(mutations::add);
            strikes.addAll(change.components());
            affectedMaterials.add(profile.id());
            dirty.add(cell.cell());
            if (cell.destroyed()) {
                if (change.block().orElseThrow() instanceof BlockMutation.RemoveBlock) {
                    emptied.add(cell.cell());
                }
                offerSecondary(proposals, cell.cell(), profile.secondary(), patch.causeRef());
            }
        }
        // Issue #679 (D3): the pulse's structural shock, carried in the same transaction: component health through its
        // cell's integrity, never the cell's last point, so no block is removed by it.
        for (var shock : patch.shocks()) {
            BlockIntegrityChange cell = shock.integrity();
            integrity.add(cell);
            strikes.addAll(shock.components());
            affectedMaterials.add(catalog.profileOf(cell.type()).id());
            dirty.add(cell.cell());
        }
        if (!damageState.canApplyIntegrity(ship.ship(), integrity)) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STATE_CAPACITY, ship));
        }
        SplitObservation split = emptied.isEmpty() ? uncut()
                : StructuralPartition.observe(cell -> hull.sample(cell).map(OpenCells::holdsBlock),
                        emptied, config.partitionVisitBudget()).orElseThrow();
        int eu = request.hullEnergy();
        EnergyAccount account = new EnergyAccount(eu, 0, 0, eu, 0, eu, 0, 0);
        long sequence = damageState.nextAttemptSequence(ship.ship());
        var plan = new DamagePlan(DamagePlan.SCHEMA_VERSION, ship, sequence, sequence, DamageKind.CONTACT,
                patch.causeRef(), mutations, strikes, integrity, List.copyOf(affectedMaterials), account, split,
                dirty, proposals, patch.truncated());
        DamageResult<DamagePlan> admitted = admission.admit(plan);
        if (admitted.isAvailable()) {
            if (plan.truncated()) {
                admission.countTruncated();
            }
            stage(plan);
            admittedContacts.put(plan, context);
        }
        return admitted;
    }

    private Optional<DamageFault> validateContact(ContactAdmission context, TickStamp tick) {
        ContactDamageRequest request = context.request();
        ShipHandle ship = request.ship();
        ProtectionVerdict verdict = protection.evaluateContact(ship, request.provenance());
        if (!verdict.allowed()) {
            return Optional.of(DamageFault.of(DamageFaultCode.PROTECTED, ship, verdict.reason()));
        }
        if (bound.isEmpty() || !bound.orElseThrow().ship().equals(ship)
                || bound.orElseThrow().frameVersion() != request.frameVersion()
                || !bound.orElseThrow().frame().dimension().equals(request.plan().patch().source().dimension())
                || !bound.orElseThrow().frame().isUnitScale()) {
            return Optional.of(DamageFault.of(DamageFaultCode.INVALID_HIT, ship, "CONTACT_FRAME_CHANGED"));
        }
        return request.plan().revalidate(context.view(), context.mechanical(), tick)
                .map(refusal -> contactFault(ship, refusal.stop(), refusal.cell()));
    }

    private static DamageFault contactFault(ShipHandle ship, ContactDamagePlan.Stop stop, Optional<BlockCell> cell) {
        DamageFaultCode code = switch (stop) {
            case WRONG_INCARNATION -> DamageFaultCode.EPOCH_SUPERSEDED;
            case NONRESIDENT -> DamageFaultCode.REGION_NOT_RESIDENT;
            case PROTECTED -> DamageFaultCode.PROTECTED;
            case SCAN_LIMIT, MUTATION_LIMIT, TICK_LIMIT, STALE_REVISION, CHANGED_PROFILE, WORK_UNAVAILABLE ->
                    DamageFaultCode.BUDGET_DEFERRED;
            case LAYER_BOUNDARY, FRONT_STOPPED, NO_PROGRESS, WORK_EXHAUSTED -> DamageFaultCode.INVALID_HIT;
        };
        return DamageFault.of(code, ship, "CONTACT_" + stop + cell.map(value -> " " + value).orElse(""));
    }

    private ProtectionVerdict evaluateProtection(DamageHit hit) {
        var source = hit.provenance().filter(provenance -> provenance.contact().isPresent());
        return source.isPresent() ? protection.evaluateContact(hit.ship(), source.orElseThrow())
                : protection.evaluate(hit);
    }

    private record ContactAdmission(ContactDamageRequest request, ContactCrushView view,
            MechanicalCellDamage mechanical) { }

    /**
     * Commit an admitted P7 plan. Whole or not at all.
     *
     * @param origin who offered the command
     * @param plan the plan
     * @param tick the committing tick
     * @return the commit proof, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public DamageResult<DamageCommit> commit(DamageOrigin origin, DamagePlan plan, TickStamp tick) {
        return commit(origin, plan, tick, null);
    }

    /**
     * Issue #668 (C1): every check {@link #commitContact} makes before it mutates anything, and nothing else: no
     * invalidation, no budget, no state. A plan that passes can still be refused only by the block adapter itself or
     * the invalidation queue while it applies.
     */
    @CalledIn(TickPhase.P8_COMMIT)
    Optional<DamageFault> preflightContact(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        if (plan.kind() != DamageKind.CONTACT || invalidatedHitIds.contains(plan.hitId())
                || !admission.isAdmitted(plan) || !admission.isNextToCommit(plan)) {
            return Optional.of(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship(), "CONTACT_NOT_ADMITTED"));
        }
        if (!hull.loaded()) {
            return Optional.of(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, plan.ship()));
        }
        if (!hull.handle().equals(plan.ship())) {
            return Optional.of(DamageFault.of(hull.handle().ship().equals(plan.ship().ship())
                    ? DamageFaultCode.EPOCH_SUPERSEDED : DamageFaultCode.CROSS_OWNER, plan.ship()));
        }
        if (plan.sequence() <= lastCommittedSequence.getOrDefault(plan.ship().ship().value(), 0L)) {
            return Optional.of(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, plan.ship()));
        }
        ContactAdmission contact = admittedContacts.get(plan);
        if (contact == null) {
            return Optional.of(DamageFault.of(DamageFaultCode.INVALID_HIT, plan.ship()));
        }
        var refusal = validateContact(contact, tick);
        if (refusal.isPresent()) {
            return refusal;
        }
        if (!damageState.canApplyIntegrity(plan.ship().ship(), plan.integrityChanges())) {
            return Optional.of(DamageFault.of(DamageFaultCode.STATE_CAPACITY, plan.ship()));
        }
        return Optional.empty();
    }

    @CalledIn(TickPhase.P8_COMMIT)
    DamageResult<DamageCommit> commitContact(DamagePlan plan, TickStamp tick, BoundedInvalidationQueue invalidations) {
        return commit(DamageOrigin.SERVER, plan, tick, Objects.requireNonNull(invalidations));
    }

    private DamageResult<DamageCommit> commit(DamageOrigin origin, DamagePlan plan, TickStamp tick,
            BoundedInvalidationQueue contactInvalidations) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, plan.ship()));
        }
        if ((plan.kind() == DamageKind.CONTACT) != (contactInvalidations != null)) {
            return DamageResult.unavailable(DamageFault.of(
                    DamageFaultCode.INVALID_HIT, plan.ship(), "CONTACT_REQUIRES_ENGINE_COMMIT"));
        }
        if (invalidatedHitIds.contains(plan.hitId())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        if (!hull.loaded()) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, plan.ship()));
        }
        if (!hull.handle().equals(plan.ship())) {
            if (!hull.handle().ship().equals(plan.ship().ship())) {
                return DamageResult.unavailable(DamageFault.of(DamageFaultCode.CROSS_OWNER, plan.ship()));
            }
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.EPOCH_SUPERSEDED, plan.ship()));
        }
        // Identity, not just the hit id: the budget was charged against the plan that resolved, so
        // a different plan wearing the same hit id would commit work nobody admitted.
        if (!admission.isAdmitted(plan)) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        long shipId = plan.ship().ship().value();
        long lastCommitted = lastCommittedSequence.getOrDefault(shipId, 0L);
        if (plan.sequence() <= lastCommitted) {
            invalidateFrom(plan);
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, plan.ship()));
        }
        // Admission order is the commit order (D5). Committing a later plan first would leave the
        // earlier one to fail its own sequence check and be silently dropped after its budget was
        // charged and its removals staged, so the out-of-order plan is refused instead.
        if (!admission.isNextToCommit(plan)) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        DamageHit admittedHit = admittedHits.get(plan);
        ContactAdmission contact = admittedContacts.get(plan);
        Optional<DamageProvenance> provenance;
        if (plan.kind() == DamageKind.CONTACT) {
            if (contact == null) {
                return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, plan.ship()));
            }
            var refusal = validateContact(contact, tick);
            if (refusal.isPresent()) {
                invalidateFrom(plan);
                return DamageResult.unavailable(refusal.orElseThrow());
            }
            if (!damageState.canApplyIntegrity(plan.ship().ship(), plan.integrityChanges())) {
                invalidateFrom(plan);
                return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STATE_CAPACITY, plan.ship()));
            }
            provenance = Optional.of(contact.request().provenance());
        } else {
            if (admittedHit == null) {
                return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, plan.ship()));
            }
            if (!evaluateProtection(admittedHit).allowed()) {
                invalidateFrom(plan);
                return DamageResult.unavailable(DamageFault.of(
                        DamageFaultCode.PROTECTED, plan.ship(), "CLAIM_CHANGED"));
            }
            provenance = admittedHit.provenance();
        }
        Optional<DamageCommit> previousCommit = lastCommit;
        long previousVersion = invalidationVersion;
        List<Undo> undo = new ArrayList<>(plan.mutationUnits());
        long nextVersion = Math.incrementExact(previousVersion);
        DamageCommit committed = new DamageCommit(plan, tick, DamageFanOut.topics(plan), plan.split());
        try {
            if (contactInvalidations == null) {
                applyPlan(plan, tick, undo);
            } else {
                var invalidation = invalidationFor(committed, nextVersion).orElseThrow();
                var offered = contactInvalidations.offerRegionAfter(invalidation, () -> applyPlan(plan, tick, undo));
                if (offered == BoundedInvalidationQueue.OfferResult.REJECTED) {
                    throw new LiveDamageHull.CommitRefused(
                            DamageFault.of(DamageFaultCode.TOPOLOGY_DEFERRED, plan.ship()));
                }
            }
            lastCommittedSequence.put(shipId, plan.sequence());
            invalidationVersion = nextVersion;
            lastCommit = Optional.of(committed);
            admission.markCommitted(plan);
            stagedUndo.remove(plan.hitId());
            stagedPlans.remove(plan.hitId());
        } catch (LiveDamageHull.CommitRefused refused) {
            rollback(undo, tick);
            invalidateFrom(plan);
            lastCommittedSequence.put(shipId, lastCommitted);
            lastCommit = previousCommit;
            invalidationVersion = previousVersion;
            return DamageResult.unavailable(refused.fault());
        } catch (RuntimeException thrown) {
            // Whole or not at all. The undo log is bounded by the plan's own mutation units, so
            // rollback never costs a copy of the ship, and every published field is restored too —
            // an escape that left lastCommit advanced would report a commit that did not happen.
            rollback(undo, tick);
            if (contact == null) {
                invalidateAfter(plan);
                unstage(plan.hitId());
            } else {
                invalidateFrom(plan);
            }
            lastCommittedSequence.put(shipId, lastCommitted);
            lastCommit = previousCommit;
            invalidationVersion = previousVersion;
            throw thrown;
        }
        // Publication follows the authoritative commit and cannot turn it back into a refusal.
        // A bounded journal failure is visible degradation, never a phantom event for rolled-back
        // state and never a reason to apply the physical mutation twice on restart.
        admittedHits.remove(plan);
        admittedContacts.remove(plan);
        if (contact != null && hull instanceof LiveDamageHull live) {
            for (Undo entry : undo) {
                if (entry instanceof Undo.Live applied) {
                    long failures = live.publish(applied.undo());
                    publicationFailures += Math.min(failures, Long.MAX_VALUE - publicationFailures);
                }
            }
        }
        journal(committed, tick, provenance, contact);
        return DamageResult.of(committed);
    }

    /**
     * A living body may still reject the hit after successful preflight, for example in a hurt callback.
     * Return that unspent share to the exit budget seen by outcome observers. Never retry the hull mutation.
     */
    DamageCommit settlePersonnel(DamageCommit committed, int refused) {
        if (refused == 0) return committed;
        DamagePlan p = committed.plan();
        EnergyAccount e = p.energy();
        EnergyAccount settled = e.withHull(e.armorSpent(), e.toughnessSpent(),
                Math.addExact(e.leftoverExit(), refused), e.stopped(), e.personnelAbsorbed() - refused);
        DamagePlan plan = new DamagePlan(p.schemaVersion(), p.ship(), p.hitId(), p.sequence(), p.kind(),
                p.causeRef(), p.mutations(), p.componentStrikes(), p.integrityChanges(), p.affectedMaterials(),
                settled, p.split(), p.dirtyCells(), p.secondaryProposals(), p.truncated());
        DamageCommit result = new DamageCommit(plan, committed.tick(), committed.topics(), committed.split());
        if (lastCommit.orElse(null) == committed) lastCommit = Optional.of(result);
        return result;
    }

    /** Prevents a dependent P7 plan from touching shield state after an earlier P8 refusal. */
    boolean invalidated(DamagePlan plan) {
        return invalidatedHitIds.contains(Objects.requireNonNull(plan, "plan").hitId());
    }

    /** Releases a P7 plan that cannot reserve its exact P8 topology obligation this tick. */
    void abandon(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (!admission.isAdmitted(plan)) {
            throw new IllegalArgumentException("only an admitted damage plan can be abandoned");
        }
        invalidateFrom(plan);
    }

    /**
     * The typed, versioned, ship-local dirty region a committed plan obliges downstream systems
     * with. Offering this to a {@code BoundedInvalidationQueue} is what gives damage the same
     * coalescing every other producer of derived-state obligations already uses.
     *
     * <p>Only the most recent commit can be asked: the invalidation version is per-ship pipeline
     * state, so answering for an older commit would stamp it with a version that belongs to a
     * later one — the same class of mistake as reading a shared observation field at commit time.
     *
     * @param committed the commit proof, which must be this pipeline's most recent
     * @return the obligation, or empty when the plan changed no cell
     */
    public Optional<TopologyInvalidation> invalidationFor(DamageCommit committed) {
        Objects.requireNonNull(committed, "committed");
        if (!lastCommit.map(committed::equals).orElse(false)) {
            throw new IllegalArgumentException(
                    "invalidationFor answers only for the most recent commit");
        }
        return invalidationFor(committed, invalidationVersion);
    }

    private static Optional<TopologyInvalidation> invalidationFor(DamageCommit committed, long revision) {
        DamagePlan plan = committed.plan();
        return plan.dirtyRegion().map(region -> new TopologyInvalidation(
                plan.ship().ship(),
                Optional.of(region),
                Optional.empty(),
                false,
                dev.voidcraft.model.topology.InvalidationSource.COMMITTED_BLOCK_MUTATION,
                revision,
                committed.topics(),
                committed.tick(),
                java.util.OptionalLong.of(plan.sequence()),
                1L));
    }

    private DamageResult<DamagePlan> resolveOccupied(DamageHit hit, BoundView view,
            dev.voidcraft.model.space.WorldPoint entry, boolean commitBodies) {
        ModelPoint origin;
        ModelPoint distanceOrigin;
        try {
            origin = view.frame.toModel(hit.impact());
            distanceOrigin = entry.equals(hit.impact()) ? origin : view.frame.toModel(entry);
            origin.containingCell();
        } catch (IllegalArgumentException outOfRange) {
            // An impact so far from the ship that its model point leaves the block index range is
            // a malformed projectile, and D10 promises those a named refusal rather than an
            // unchecked exception escaping P7 into the tick loop.
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
        }
        ModelVector direction = hit.incoming()
                .map(incoming -> toModel(view.frame, incoming))
                .orElse(ModelVector.ZERO);
        int maxUnits = admission.budget().maxSinglePlan();
        int maxScan = config.maxScanCellsPerHit();
        List<BlockCell> cells;
        boolean geometryClipped;
        if (hit.kind().enumeratesVolume() && hit.blastShell().isPresent()) {
            // One band of the ball (a Nullstar splash pulse): sampled exactly as the whole ball is, nearest first
            // under the same scan cap, but starting where the producer's earlier pulses left off.
            dev.voidcraft.model.damage.BlastShell shell = hit.blastShell().orElseThrow();
            cells = ExplosionVolume.cells(origin.containingCell(), hit.blastRadiusCells(), shell, maxScan);
            geometryClipped = ExplosionVolume.shellCellCount(shell) > cells.size();
        } else if (hit.kind().enumeratesVolume()) {
            cells = ExplosionVolume.cells(origin.containingCell(), hit.blastRadiusCells(), maxScan);
            // The ball is bigger than what we were allowed to sample: cells inside the blast were
            // never looked at, and the plan must say so rather than report a complete resolve.
            geometryClipped = ExplosionVolume.ballCellCount(hit.blastRadiusCells()) > cells.size();
        } else {
            int scanLimit = Math.min(maxScan, hit.maxTravelCells());
            // Ordinary hull fire retains the established cell-centred penetration path. When
            // ordering personnel against solids, both must use the swept line through the face.
            if (!hit.bodies().isEmpty() && !distanceOrigin.equals(origin) && direction.length() > 0) {
                origin = rayAnchor(distanceOrigin, direction.scaled(1 / direction.length()), origin);
            }
            cells = GridTraversal.walk(origin, direction, scanLimit);
            // A production ray has a declared end. Only the server scan cap, not reaching that
            // end, is truncation. A zero vector is a deliberate point hit.
            geometryClipped = !direction.equals(ModelVector.ZERO)
                    && hit.maxTravelCells() > scanLimit;
        }
        // ADR-0148: a hull field takes its planned share after the shield and before the blocks.
        EnergyAccount shield = EnergyAccount.afterShield(
                hit.energy(), hit.shieldAbsorbCap(), hit.bypassPermille()).withField(hit.fieldAbsorbCap());
        if (shield.residual() == 0) {
            return DamageResult.of(emptyPlan(hit, shield));
        }
        int remaining = shield.residual();
        // This cause is minted by the server after validating the operator and active AX-07 stack.
        // Keep real cell identities, component ownership and the persistent integrity scale.
        MaterialProfile equivalent = hit.causeRef().startsWith("ax07/max/")
                && (hit.kind() == DamageKind.RAY || hit.kind() == DamageKind.BLAST)
                ? catalog.profileOf(new BlockTypeId("minecraft", "cobblestone")) : null;
        int armorSpent = 0;
        int toughnessSpent = 0;
        int stopped = 0;
        int units = 0;
        boolean truncated = false;
        List<BlockMutation> mutations = new ArrayList<>();
        List<ComponentStrike> strikes = new ArrayList<>();
        List<BlockIntegrityChange> integrityChanges = new ArrayList<>();
        LinkedHashSet<dev.voidcraft.model.damage.MaterialId> affectedMaterials =
                new LinkedHashSet<>();
        List<SecondaryProposal> proposals = new ArrayList<>();
        LinkedHashSet<BlockCell> dirty = new LinkedHashSet<>();
        LinkedHashSet<BlockCell> emptied = new LinkedHashSet<>();
        boolean spentAllEnergy = false;
        // ADR-0149: bodies inside the walk, nearest first, each stopping at most what it can before the next solid
        // cell is reached. A body's entry is a share of the ray's travel; cells are measured in the same model metres.
        List<BodyInterception.Body> bodies = new ArrayList<>(hit.bodies());
        bodies.sort(java.util.Comparator.comparingDouble(BodyInterception.Body::entry));
        boolean radial = hit.kind().enumeratesVolume();
        double travel = radial ? hit.blastRadiusCells() : rayReach(hit.maxTravelCells(), hit.impact(), entry);
        int nextBody = 0;
        int personnel = 0;
        List<BodyInterception.Share> shares = new ArrayList<>();
        double unitLength = direction.length();
        ModelVector unit = unitLength > 0.0 ? direction.scaled(1.0 / unitLength) : ModelVector.ZERO;
        BlockCell lastVisited = null;
        int visited = 0;
        for (BlockCell cell : cells) {
            visited++;
            if (remaining <= 0) {
                spentAllEnergy = true;
                break;
            }
            lastVisited = cell;
            DamageResult<BlockSample> sample = sampleWithPending(cell);
            if (!sample.isAvailable()) {
                return DamageResult.unavailable(sample.fault().orElseThrow());
            }
            BlockSample occupied = sample.orElseThrow();
            if (!OpenCells.holdsBlock(occupied) || catalog.passesThrough(occupied.type())) {
                // ADR-0148: a breach field's cells are the hole they seal. What the field took was
                // already taken from its own integrity (the hit's field cap); the rest goes on.
                continue;
            }
            if (nextBody < bodies.size()) {
                double cellEntry = radial ? radialDistance(origin.containingCell(), cell)
                        : cellEntryMetres(distanceOrigin, unit, cell);
                while (nextBody < bodies.size() && remaining > 0
                        && bodies.get(nextBody).entry() * travel < cellEntry) {
                    BodyInterception.Body body = bodies.get(nextBody++);
                    int absorbed = Math.min(remaining, body.capacity());
                    shares.add(new BodyInterception.Share(body, absorbed));
                    personnel = Math.addExact(personnel, absorbed);
                    remaining -= absorbed;
                    if (commitBodies && hit.kind() == DamageKind.RAY && unitLength > 0 && body.field().isEmpty()) {
                        // A living body can still refuse during its hurt callback. Delay the next
                        // contact until that answer, so the wall is charged for armour exactly once.
                        double stop = body.entry() * travel;
                        ModelPoint resume = distanceOrigin.plus(unit.scaled(stop + Math.min(1e-6,
                                (cellEntry - stop) * .5)));
                        ModelPoint contact = origin.plus(unit.scaled(cellEntryMetres(origin, unit, cell)));
                        ModelPoint anchor = new ModelPoint(inset(contact.x(), cell.x()),
                                inset(contact.y(), cell.y()), inset(contact.z(), cell.z()));
                        lastTail = Optional.of(new RayTail(anchor, resume, unit, cells.size() - visited + 1));
                        break;
                    }
                }
                if (lastTail.isPresent()) break;
                if (remaining <= 0) {
                    spentAllEnergy = true;
                    break;
                }
            }
            MaterialProfile profile = catalog.profileOf(occupied.type());
            int integrityBefore = remainingIntegrity(cell, occupied.type(), profile);
            CellStrike strike = equivalent == null ? PenetrationMath.strike(remaining, profile, integrityBefore)
                    : equivalentStrike(remaining, profile, integrityBefore, equivalent);
            List<ComponentStrike> cellStrikes = strikesAt(cell, strike);
            int cellUnits = (strike.integrityRemoved() > 0 ? 1 : 0) + cellStrikes.size();
            if (Math.addExact(units, cellUnits) > maxUnits) {
                // The plan has reached the tier's maximum single plan. Stop before charging this
                // cell's energy, so the ledger still balances and the untouched cell stays intact.
                truncated = true;
                break;
            }
            affectedMaterials.add(profile.id());
            armorSpent = Math.addExact(armorSpent, strike.armorSpent());
            toughnessSpent = Math.addExact(toughnessSpent, strike.toughnessSpent());
            stopped = Math.addExact(stopped, strike.stopped());
            remaining = strike.leftover();
            units += cellUnits;
            if (strike.integrityRemoved() > 0) {
                int after = integrityBefore - strike.integrityRemoved();
                integrityChanges.add(new BlockIntegrityChange(
                        cell, occupied.type(), profile.integrity(), integrityBefore, after));
                dirty.add(cell);
            }
            if (strike.destroyed()) {
                BlockTypeId remnant = equivalent == null ? profile.remnant() : equivalent.remnant();
                mutations.add(mutationFor(cell, remnant));
                dirty.add(cell);
                if (remnant.equals(BlockTypeId.AIR)) {
                    // Only a cell that actually becomes empty can sever the hull. A solid remnant
                    // still conducts, so counting it as a cut would report a false split.
                    emptied.add(cell);
                }
                if (hit.kind().mayProposeSecondary()) {
                    offerSecondary(proposals, cell, profile.secondary(), hit.causeRef());
                }
            }
            if (!cellStrikes.isEmpty()) {
                // A component health change is a committed consequence at this cell even when the
                // block survives. A cell whose block bounced the hit and whose occupants are
                // unchanged is not dirty: nothing downstream must rebuild it.
                strikes.addAll(cellStrikes);
                dirty.add(cell);
            }
        }
        // Bodies past the last solid cell the walk struck take what got through, but only as far as the walk really
        // looked: the far side of the last cell it visited, which a diagonal ray reaches well short of its cell count.
        truncated = truncated || (lastTail.isEmpty() && remaining > 0 && geometryClipped);
        double walked = radial ? travel : lastVisited == null ? 0.0
                : cellExitMetres(distanceOrigin, unit, lastVisited);
        while (lastTail.isEmpty() && !truncated && nextBody < bodies.size() && remaining > 0
                && bodies.get(nextBody).entry() * travel <= walked) {
            BodyInterception.Body body = bodies.get(nextBody++);
            int absorbed = Math.min(remaining, body.capacity());
            shares.add(new BodyInterception.Share(body, absorbed));
            personnel = Math.addExact(personnel, absorbed);
            remaining -= absorbed;
            if (commitBodies && hit.kind() == DamageKind.RAY && unitLength > 0 && body.field().isEmpty()
                    && nextBody < bodies.size() && bodies.get(nextBody).entry() * travel <= walked) {
                // The final stretch can contain more crew even when no further wall is in range.
                double stop = body.entry() * travel;
                ModelPoint resume = distanceOrigin.plus(unit.scaled(stop + Math.min(1e-6, (walked - stop) * .5)));
                int index = cells.indexOf(resume.containingCell());
                if (index >= 0) {
                    lastTail = Optional.of(new RayTail(resume, resume, unit, cells.size() - index));
                    break;
                }
            }
        }
        lastPersonnel = List.copyOf(shares);
        if (remaining <= 0) {
            spentAllEnergy = true;
        }
        // Truncated means "energy was still available and the plan stopped anyway": at the unit
        // ceiling, or because the cells it was allowed to sample ran out. Both drop work that a
        // complete resolve would have done, and an operator cannot tell them from a clean stop
        // unless the plan records it.
        truncated = truncated || (lastTail.isEmpty() && !spentAllEnergy && geometryClipped);
        EnergyAccount energy = shield.withHull(armorSpent, toughnessSpent, remaining, stopped, personnel);
        SplitObservation split;
        if (emptied.isEmpty()) {
            split = uncut();
        } else {
            split = StructuralPartition
                    .observe(occupancyView(), emptied, config.partitionVisitBudget())
                    .orElseThrow();
        }
        return DamageResult.of(new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                hit.ship(),
                hit.sequence(),
                hit.sequence(),
                hit.kind(),
                hit.causeRef(),
                mutations,
                strikes,
                integrityChanges,
                List.copyOf(affectedMaterials),
                energy,
                split,
                List.copyOf(dirty),
                proposals,
                truncated));
    }

    private void offerSecondary(List<SecondaryProposal> proposals, BlockCell cell, SecondaryBlast declared,
            String causeRef) {
        if (declared.detonates()) {
            int radius = Math.min(declared.radiusCells(), config.maxBlastRadiusCells());
            if (radius > 0) {
                proposals.add(new SecondaryProposal(cell, new SecondaryBlast(radius, declared.energy()), causeRef));
            }
        }
    }

    private DamagePlan emptyPlan(DamageHit hit, EnergyAccount shield) {
        SplitObservation intact = uncut();
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                hit.ship(),
                hit.sequence(),
                hit.sequence(),
                hit.kind(),
                hit.causeRef(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                shield,
                intact,
                List.of(),
                List.of(),
                false);
    }

    private static CellStrike equivalentStrike(int energy, MaterialProfile actual, int before,
            MaterialProfile equivalent) {
        // Round remaining health up on the temporary scale so any occupied block still costs energy.
        int projected = (before * equivalent.integrity() + actual.integrity() - 1) / actual.integrity();
        CellStrike strike = PenetrationMath.strike(energy, equivalent, projected);
        int removed = strike.destroyed() ? before : before * strike.integrityRemoved() / projected;
        return new CellStrike(energy, strike.armorSpent(), strike.toughnessSpent(), removed, strike.leftover(),
                strike.stopped(), strike.destroyed());
    }

    private List<ComponentStrike> strikesAt(BlockCell cell, CellStrike strike) {
        List<ComponentStrike> found = List.of();
        for (DamageOccupant occupant : hull.occupantsAt(cell)) {
            ComponentHealth before = pendingHealth.getOrDefault(occupant.key(), occupant.health());
            ComponentHealth after = ComponentStrike.healthAfterCellDamage(
                    before, strike.integrityRemoved(), strike.destroyed());
            if (after.current() == before.current()) {
                continue;
            }
            if (found.isEmpty()) {
                found = new ArrayList<>();
            }
            found.add(new ComponentStrike(occupant.key(), cell, before, after));
        }
        return found;
    }

    /** Overlays a plan admitted this tick so a later resolve in the same tick sees it. */
    private void stage(DamagePlan plan) {
        List<Undo> undo = new ArrayList<>(plan.mutationUnits());
        for (BlockMutation mutation : plan.mutations()) {
            BlockCell cell = mutation instanceof BlockMutation.RemoveBlock remove
                    ? remove.cell()
                    : ((BlockMutation.SetBlock) mutation).cell();
            BlockTypeId staged = mutation instanceof BlockMutation.SetBlock set
                    ? set.type()
                    : BlockTypeId.AIR;
            undo.add(new Undo.Staged(cell, pendingBlocks.get(cell)));
            pendingBlocks.put(cell, staged);
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            undo.add(new Undo.StagedHealth(strike.key(), pendingHealth.get(strike.key())));
            pendingHealth.put(strike.key(), strike.healthAfter());
        }
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            undo.add(new Undo.StagedIntegrity(
                    change.cell(), pendingIntegrity.get(change.cell())));
            pendingIntegrity.put(change.cell(), new PendingIntegrity(
                    change.type(), change.maximum(), change.after()));
        }
        stagedUndo.put(plan.hitId(), undo);
        stagedPlans.put(plan.hitId(), plan);
    }

    /** Reverse the dependent overlay and retry later work from the authoritative hull next tick. */
    private void invalidateFrom(DamagePlan refused) {
        invalidateSuffix(refused, true);
    }

    /** A thrown commit keeps its own admission retryable but invalidates plans based on it. */
    private void invalidateAfter(DamagePlan refused) {
        invalidateSuffix(refused, false);
    }

    private void invalidateSuffix(DamagePlan refused, boolean includeRefused) {
        List<DamagePlan> staged = new ArrayList<>(stagedPlans.values());
        int first = -1;
        for (int index = 0; index < staged.size(); index++) {
            if (staged.get(index) == refused) {
                first = index;
                break;
            }
        }
        if (first < 0) {
            return;
        }
        int last = includeRefused ? first : first + 1;
        for (int index = staged.size() - 1; index >= last; index--) {
            DamagePlan affected = staged.get(index);
            unstage(affected.hitId());
            admission.markDiscarded(affected);
            admittedHits.remove(affected);
            admittedContacts.remove(affected);
            if (index > first) {
                invalidatedHitIds.add(affected.hitId());
            }
        }
    }

    /**
     * Remove a plan's contribution to the tick-local view.
     *
     * <p>A plan that was admitted and staged and then died — refused at P8, committed out of
     * order, or rolled back by an escaping commit — must not keep telling the rest of the tick
     * that cells it never touched are gone. Restoring the exact previous overlay entry is what
     * keeps a later plan by another hit intact.
     */
    private void unstage(long hitId) {
        List<Undo> undo = stagedUndo.remove(hitId);
        stagedPlans.remove(hitId);
        if (undo == null) {
            return;
        }
        for (int i = undo.size() - 1; i >= 0; i--) {
            Undo entry = undo.get(i);
            if (entry instanceof Undo.Staged staged) {
                if (staged.previous() == null) {
                    pendingBlocks.remove(staged.cell());
                } else {
                    pendingBlocks.put(staged.cell(), staged.previous());
                }
            } else if (entry instanceof Undo.StagedHealth health) {
                if (health.previous() == null) {
                    pendingHealth.remove(health.key());
                } else {
                    pendingHealth.put(health.key(), health.previous());
                }
            } else if (entry instanceof Undo.StagedIntegrity integrity) {
                if (integrity.previous() == null) {
                    pendingIntegrity.remove(integrity.cell());
                } else {
                    pendingIntegrity.put(integrity.cell(), integrity.previous());
                }
            }
        }
    }

    private DamageResult<BlockSample> sampleWithPending(BlockCell cell) {
        DamageResult<BlockSample> committed = hull.sample(cell);
        if (!committed.isAvailable()) {
            return committed;
        }
        BlockTypeId staged = pendingBlocks.get(cell);
        if (staged == null) {
            return committed;
        }
        return DamageResult.of(new BlockSample(cell, staged, !staged.equals(BlockTypeId.AIR)));
    }

    private void applyPlan(DamagePlan plan, TickStamp tick, List<Undo> undo) {
        if (plan.kind() == DamageKind.CONTACT && hull instanceof LiveDamageHull live) {
            // Stage reversible in-memory changes first. The atomic block batch is the last fallible write.
            applyIntegrity(plan, undo);
            undo.add(new Undo.Live(live.apply(plan, tick), tick));
            return;
        }
        if (hull instanceof LiveDamageHull live) {
            LiveDamageHull.LiveUndo applied = live.apply(plan, tick);
            undo.add(new Undo.Live(applied, tick));
            applyIntegrity(plan, undo);
            return;
        }
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock remove) {
                undo.add(new Undo.Block(remove.cell(), hull.typeAt(remove.cell())));
                hull.applyBlock(remove.cell(), BlockTypeId.AIR);
            } else if (mutation instanceof BlockMutation.SetBlock set) {
                undo.add(new Undo.Block(set.cell(), hull.typeAt(set.cell())));
                hull.applyBlock(set.cell(), set.type());
            }
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            hull.healthOf(strike.key())
                    .ifPresent(before -> undo.add(new Undo.Health(strike.key(), before)));
            hull.applyHealth(strike.key(), strike.healthAfter());
        }
        applyIntegrity(plan, undo);
    }

    private void applyIntegrity(DamagePlan plan, List<Undo> undo) {
        List<DamageState.IntegrityUndo> integrity =
                damageState.applyIntegrity(plan.ship().ship(), plan.integrityChanges());
        if (!integrity.isEmpty()) {
            undo.add(new Undo.Integrity(plan.ship().ship(), integrity));
        }
    }

    private void rollback(List<Undo> undo, TickStamp tick) {
        for (int i = undo.size() - 1; i >= 0; i--) {
            Undo entry = undo.get(i);
            if (entry instanceof Undo.Block block) {
                hull.applyBlock(block.cell(), block.type());
            } else if (entry instanceof Undo.Health health) {
                hull.applyHealth(health.key(), health.health());
            } else if (entry instanceof Undo.Integrity integrity) {
                damageState.rollbackIntegrity(integrity.ship(), integrity.entries());
            } else if (entry instanceof Undo.Live live) {
                ((LiveDamageHull) hull).rollback(live.undo(), live.tick());
            }
        }
    }

    private int remainingIntegrity(
            BlockCell cell, BlockTypeId type, MaterialProfile profile) {
        PendingIntegrity staged = pendingIntegrity.get(cell);
        if (staged != null && staged.type().equals(type)
                && staged.maximum() == profile.integrity()) {
            return staged.remaining();
        }
        if (pendingBlocks.containsKey(cell)) {
            // A staged replacement starts with its own full integrity. The old cell's overlay
            // and any dormant durable entry for this type belong to earlier block identities.
            return profile.integrity();
        }
        return damageState.remainingIntegrity(
                hull.handle().ship(), cell, type, profile.integrity());
    }

    private record PendingIntegrity(BlockTypeId type, int maximum, int remaining) {
    }

    private void journal(DamageCommit committed, TickStamp tick, Optional<DamageProvenance> provenance,
            ContactAdmission contact) {
        if (journal.isEmpty()) {
            return;
        }
        try {
            DamagePlan plan = committed.plan();
            journal.get().append(new BoundedCausalJournal.Draft(
                    plan.ship().ship(),
                    tick,
                    contact == null ? CausalKind.WEAPON_HIT : CausalKind.CONTACT_DAMAGE,
                    plan.causeRef(),
                    InvalidationTopic.DAMAGE_TOPOLOGY,
                    plan.dirtyRegion(),
                    Optional.empty(),
                    0L,
                    plan.sequence(),
                    contact == null ? new CausalOutcome.WeaponHit(
                            plan.hitId(),
                            plan.sequence(),
                            plan.energy().incoming(),
                            plan.energy().residual(),
                            plan.kind(),
                            provenance) : new CausalOutcome.ContactDamage(plan.hitId(), plan.energy().incoming(),
                                    contact.request().shield().name(), contact.request().hullField().name(),
                                    provenance.orElseThrow().contact().orElseThrow()),
                    contact == null ? JOURNAL_CONSUMERS : Set.of(CausalConsumer.DIAGNOSTIC),
                    CausalSeverity.INFO));
            journal.get().append(new BoundedCausalJournal.Draft(
                    plan.ship().ship(),
                    tick,
                    CausalKind.DAMAGE_COMMIT,
                    plan.causeRef(),
                    InvalidationTopic.DAMAGE_TOPOLOGY,
                    plan.dirtyRegion(),
                    Optional.empty(),
                    0L,
                    plan.sequence(),
                    new CausalOutcome.DamageCommit(
                            plan.hitId(),
                            plan.sequence(),
                            plan.mutationUnits(),
                            plan.partition(),
                            plan.dirtyCells().size(),
                            provenance),
                    JOURNAL_CONSUMERS,
                    plan.partition() == PartitionVerdict.CONNECTED
                            ? CausalSeverity.INFO
                            : CausalSeverity.WARNING));
        } catch (RuntimeException failed) {
            publicationFailures = publicationFailures == Long.MAX_VALUE
                    ? Long.MAX_VALUE : publicationFailures + 1L;
        }
    }

    private SplitObservation uncut() {
        return new SplitObservation(PartitionVerdict.CONNECTED, 0, config.partitionVisitBudget());
    }

    private static BlockMutation mutationFor(BlockCell cell, BlockTypeId remnant) {
        if (remnant.equals(BlockTypeId.AIR)) {
            return new BlockMutation.RemoveBlock(cell);
        }
        return new BlockMutation.SetBlock(cell, remnant);
    }

    private static ModelVector toModel(ShipFrame frame, WorldVector incoming) {
        return frame.toModel(incoming);
    }

    private record BoundView(ShipHandle ship, long frameVersion, ShipFrame frame) {
    }

    /** One reversible step of a commit or a staging. Both logs are bounded by the plan's units. */
    private sealed interface Undo {
        record Block(BlockCell cell, BlockTypeId type) implements Undo {
        }

        record Health(ComponentKey key, ComponentHealth health) implements Undo {
        }

        /** {@code previous} is null when the overlay had no entry for the cell. */
        record Staged(BlockCell cell, BlockTypeId previous) implements Undo {
        }

        /** {@code previous} is null when the overlay had no entry for the component. */
        record StagedHealth(ComponentKey key, ComponentHealth previous) implements Undo {
        }

        /** {@code previous} is null when the overlay had no entry for the cell. */
        record StagedIntegrity(BlockCell cell, PendingIntegrity previous) implements Undo {
        }

        record Integrity(
                dev.voidcraft.model.ship.ShipKey ship,
                List<DamageState.IntegrityUndo> entries) implements Undo {

            public Integrity {
                entries = List.copyOf(entries);
            }
        }

        record Live(LiveDamageHull.LiveUndo undo, TickStamp tick) implements Undo {
        }
    }

    private static double radialDistance(BlockCell centre, BlockCell cell) {
        double x = cell.x() - centre.x(), y = cell.y() - centre.y(), z = cell.z() - centre.z();
        return Math.sqrt(x*x + y*y + z*z);
    }
}
