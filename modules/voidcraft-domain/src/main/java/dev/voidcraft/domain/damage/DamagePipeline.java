package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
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
import dev.voidcraft.model.damage.SecondaryProposal;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative P7 resolve / P8 commit prototype for the weapon-to-physical-consequence pipeline.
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
    private final Optional<BoundedCausalJournal> journal;
    private final Map<Long, Long> lastSeenSequence = new LinkedHashMap<>();
    private final Map<Long, Long> lastCommittedSequence = new LinkedHashMap<>();
    /** Tick-local block overlay from plans admitted but not yet committed. */
    private final Map<BlockCell, BlockTypeId> pendingBlocks = new LinkedHashMap<>();
    /** Tick-local component-health overlay from plans admitted but not yet committed. */
    private final Map<ComponentKey, ComponentHealth> pendingHealth = new LinkedHashMap<>();
    private Optional<BoundView> bound = Optional.empty();
    private Optional<DamageCommit> lastCommit = Optional.empty();
    private Optional<SplitObservation> lastSplit = Optional.empty();
    private long invalidationVersion;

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
        this.hull = Objects.requireNonNull(hull, "hull");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.config = Objects.requireNonNull(config, "config");
        this.protection = Objects.requireNonNull(protection, "protection");
        this.admission = new DamageAdmission(
                config.budget(),
                config.maxResolvesPerShipPerTick(),
                Objects.requireNonNull(server, "server"));
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * A pipeline with its own server budget and no journal. Convenience for a single-ship fixture.
     *
     * @param hull occupancy
     * @param catalog materials
     * @param config the server-configured limits
     */
    public DamagePipeline(DamageHull hull, MaterialCatalog catalog, DamageConfig config) {
        this(hull, catalog, config, ProtectionPolicy.ALLOW_ALL,
                new DamageWorkBudget(config), Optional.empty());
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

    public Optional<DamageCommit> lastCommit() {
        return lastCommit;
    }

    public Optional<SplitObservation> lastSplit() {
        return lastSplit;
    }

    /**
     * The tick-local occupancy view: committed hull with this tick's admitted plans overlaid.
     *
     * @return the view the resolve and the split observation share
     */
    public CellOccupancy occupancyView() {
        return cell -> sampleWithPending(cell).map(BlockSample::solid);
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
        pendingBlocks.clear();
        pendingHealth.clear();
    }

    /**
     * Resolve a server-authored hit into a P7 plan. Commits nothing.
     *
     * @param origin who offered the command
     * @param hit the hit
     * @return a plan, or a named fault
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<DamagePlan> resolve(DamageOrigin origin, DamageHit hit) {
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
        ProtectionVerdict verdict = protection.evaluate(hit);
        if (!verdict.allowed()) {
            // The denial consumes the sequence so a retry cannot bypass the hook by replaying.
            lastSeenSequence.put(hit.ship().ship().value(), hit.sequence());
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.PROTECTED, hit.ship()));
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
        if (hit.kind().enumeratesVolume() && !enumerationFits(hit.blastRadiusCells())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
        }
        DamageResult<DamagePlan> resolved = resolveOccupied(hit, view);
        if (!resolved.isAvailable()) {
            return resolved;
        }
        lastSeenSequence.put(hit.ship().ship().value(), hit.sequence());
        DamageResult<DamagePlan> admitted = admission.admit(resolved.orElseThrow());
        if (admitted.isAvailable()) {
            stage(admitted.orElseThrow());
        }
        return admitted;
    }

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
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        if (origin != DamageOrigin.SERVER) {
            return DamageResult.unavailable(
                    DamageFault.of(DamageFaultCode.UNAUTHORIZED_ORIGIN, plan.ship()));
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
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, plan.ship()));
        }
        Optional<DamageCommit> previousCommit = lastCommit;
        long previousVersion = invalidationVersion;
        List<Undo> undo = new ArrayList<>(plan.mutationUnits());
        try {
            applyPlan(plan, undo);
            lastCommittedSequence.put(shipId, plan.sequence());
            invalidationVersion++;
            DamageCommit committed =
                    new DamageCommit(plan, tick, DamageFanOut.topics(plan), plan.split());
            lastCommit = Optional.of(committed);
            lastSplit = Optional.of(plan.split());
            journal(committed, tick);
            return DamageResult.of(committed);
        } catch (RuntimeException thrown) {
            // Whole or not at all. The undo log is bounded by the plan's own mutation units, so
            // rollback never costs a copy of the ship, and every published field is restored too —
            // an escape that left lastCommit advanced would report a commit that did not happen.
            rollback(undo);
            lastCommittedSequence.put(shipId, lastCommitted);
            lastCommit = previousCommit;
            invalidationVersion = previousVersion;
            throw thrown;
        }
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
    public Optional<dev.voidcraft.model.topology.TopologyInvalidation> invalidationFor(
            DamageCommit committed) {
        Objects.requireNonNull(committed, "committed");
        if (!lastCommit.map(committed::equals).orElse(false)) {
            throw new IllegalArgumentException(
                    "invalidationFor answers only for the most recent commit");
        }
        DamagePlan plan = committed.plan();
        return plan.dirtyRegion().map(region -> new dev.voidcraft.model.topology.TopologyInvalidation(
                plan.ship().ship(),
                Optional.of(region),
                Optional.empty(),
                false,
                dev.voidcraft.model.topology.InvalidationSource.COMMITTED_BLOCK_MUTATION,
                invalidationVersion,
                committed.topics(),
                committed.tick(),
                java.util.OptionalLong.of(plan.sequence()),
                1L));
    }

    private boolean enumerationFits(int radiusCells) {
        if (radiusCells > config.maxBlastRadiusCells()) {
            return false;
        }
        long ceiling = ExplosionVolume.enumerationCells(config.maxBlastRadiusCells());
        return ExplosionVolume.enumerationCells(radiusCells) <= ceiling;
    }

    private DamageResult<DamagePlan> resolveOccupied(DamageHit hit, BoundView view) {
        ModelPoint origin = view.frame.toModel(hit.impact());
        ModelVector direction = hit.incoming()
                .map(incoming -> toModel(view.frame, incoming))
                .orElse(ModelVector.ZERO);
        int maxUnits = admission.budget().maxSinglePlan();
        List<BlockCell> cells;
        if (hit.kind().enumeratesVolume()) {
            cells = ExplosionVolume.cells(origin.containingCell(), hit.blastRadiusCells(), maxUnits);
        } else {
            cells = GridTraversal.walk(origin, direction, maxUnits);
        }
        EnergyAccount shield = EnergyAccount.afterShield(
                hit.energy(), hit.shieldAbsorbCap(), hit.bypassPermille());
        if (shield.residual() == 0) {
            return DamageResult.of(emptyPlan(hit, shield));
        }
        int remaining = shield.residual();
        int armorSpent = 0;
        int toughnessSpent = 0;
        int units = 0;
        boolean truncated = false;
        List<BlockMutation> mutations = new ArrayList<>();
        List<ComponentStrike> strikes = new ArrayList<>();
        List<SecondaryProposal> proposals = new ArrayList<>();
        LinkedHashSet<BlockCell> dirty = new LinkedHashSet<>();
        LinkedHashSet<BlockCell> emptied = new LinkedHashSet<>();
        for (BlockCell cell : cells) {
            if (remaining <= 0) {
                break;
            }
            DamageResult<BlockSample> sample = sampleWithPending(cell);
            if (!sample.isAvailable()) {
                return DamageResult.unavailable(sample.fault().orElseThrow());
            }
            BlockSample occupied = sample.orElseThrow();
            if (!occupied.solid() || occupied.type().equals(BlockTypeId.AIR)) {
                continue;
            }
            MaterialProfile profile = catalog.profileOf(occupied.type());
            CellStrike strike = PenetrationMath.strike(remaining, profile);
            List<ComponentStrike> cellStrikes = strikesAt(cell, strike);
            int cellUnits = (strike.destroyed() ? 1 : 0) + cellStrikes.size();
            if (Math.addExact(units, cellUnits) > maxUnits) {
                // The plan has reached the tier's maximum single plan. Stop before charging this
                // cell's energy, so the ledger still balances and the untouched cell stays intact.
                truncated = true;
                break;
            }
            armorSpent = Math.addExact(armorSpent, strike.armorSpent());
            toughnessSpent = Math.addExact(toughnessSpent, strike.toughnessSpent());
            remaining = strike.leftover();
            units += cellUnits;
            if (strike.destroyed()) {
                mutations.add(mutationFor(cell, profile.remnant()));
                dirty.add(cell);
                if (profile.remnant().equals(BlockTypeId.AIR)) {
                    // Only a cell that actually becomes empty can sever the hull. A solid remnant
                    // still conducts, so counting it as a cut would report a false split.
                    emptied.add(cell);
                }
                if (hit.kind().mayProposeSecondary() && profile.secondary().detonates()) {
                    proposals.add(new SecondaryProposal(cell, profile.secondary(), hit.causeRef()));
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
        EnergyAccount energy = shield.withHull(armorSpent, toughnessSpent, remaining, 0);
        SplitObservation split;
        if (emptied.isEmpty()) {
            split = uncut();
        } else {
            split = StructuralPartition
                    .observe(occupancyView(), emptied, config.partitionVisitBudget())
                    .orElseThrow();
        }
        if (truncated) {
            admission.countTruncated();
        }
        lastSplit = Optional.of(split);
        return DamageResult.of(new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                hit.ship(),
                hit.sequence(),
                hit.sequence(),
                hit.kind(),
                hit.causeRef(),
                mutations,
                strikes,
                energy,
                split,
                List.copyOf(dirty),
                proposals,
                truncated));
    }

    private DamagePlan emptyPlan(DamageHit hit, EnergyAccount shield) {
        SplitObservation intact = uncut();
        lastSplit = Optional.of(intact);
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                hit.ship(),
                hit.sequence(),
                hit.sequence(),
                hit.kind(),
                hit.causeRef(),
                List.of(),
                List.of(),
                shield,
                intact,
                List.of(),
                List.of(),
                false);
    }

    private List<ComponentStrike> strikesAt(BlockCell cell, CellStrike strike) {
        List<ComponentStrike> found = List.of();
        for (DamageOccupant occupant : hull.occupantsAt(cell)) {
            ComponentHealth before = pendingHealth.getOrDefault(occupant.key(), occupant.health());
            ComponentHealth after = nextHealth(before, strike);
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
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock remove) {
                pendingBlocks.put(remove.cell(), BlockTypeId.AIR);
            } else if (mutation instanceof BlockMutation.SetBlock set) {
                pendingBlocks.put(set.cell(), set.type());
            }
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            pendingHealth.put(strike.key(), strike.healthAfter());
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

    private void applyPlan(DamagePlan plan, List<Undo> undo) {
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
    }

    private void rollback(List<Undo> undo) {
        for (int i = undo.size() - 1; i >= 0; i--) {
            Undo entry = undo.get(i);
            if (entry instanceof Undo.Block block) {
                hull.applyBlock(block.cell(), block.type());
            } else if (entry instanceof Undo.Health health) {
                hull.applyHealth(health.key(), health.health());
            }
        }
    }

    private void journal(DamageCommit committed, TickStamp tick) {
        if (journal.isEmpty()) {
            return;
        }
        DamagePlan plan = committed.plan();
        journal.get().append(new BoundedCausalJournal.Draft(
                plan.ship().ship(),
                tick,
                CausalKind.WEAPON_HIT,
                plan.causeRef(),
                InvalidationTopic.DAMAGE_TOPOLOGY,
                plan.dirtyRegion(),
                Optional.empty(),
                0L,
                plan.sequence(),
                new CausalOutcome.WeaponHit(
                        plan.hitId(),
                        plan.sequence(),
                        plan.energy().incoming(),
                        plan.energy().residual(),
                        plan.kind()),
                JOURNAL_CONSUMERS,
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
                        plan.dirtyCells().size()),
                JOURNAL_CONSUMERS,
                plan.partition() == PartitionVerdict.CONNECTED
                        ? CausalSeverity.INFO
                        : CausalSeverity.WARNING));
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

    private static ComponentHealth nextHealth(ComponentHealth before, CellStrike strike) {
        if (strike.destroyed()) {
            return before.withCurrent(0);
        }
        int next = Math.max(0, before.current() - strike.integrityRemoved());
        return before.withCurrent(next);
    }

    private static ModelVector toModel(ShipFrame frame, WorldVector incoming) {
        return frame.toModel(incoming);
    }

    private record BoundView(ShipHandle ship, long frameVersion, ShipFrame frame) {
    }

    /** One reversible step of a commit. The log is bounded by the plan's mutation units. */
    private sealed interface Undo {
        record Block(BlockCell cell, BlockTypeId type) implements Undo {
        }

        record Health(ComponentKey key, ComponentHealth health) implements Undo {
        }
    }
}
