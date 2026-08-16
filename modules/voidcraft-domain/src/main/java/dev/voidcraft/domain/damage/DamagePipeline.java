package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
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
import dev.voidcraft.model.damage.ProtectionVerdict;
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
 * origin, epoch, load, rate, and geometric gates. A non-resident cell defers the whole interaction.
 * Secondary explosions are not recursed in the same plan.
 */
@CalledOn(ThreadRole.GAME)
public final class DamagePipeline {

    /** Largest blast radius the prototype will enumerate. {@code (2*16+1)³ = 35937}. */
    public static final int MAX_BLAST_RADIUS = 16;

    /** Visit ceiling for the Voidcraft-owned split observation. */
    public static final int PARTITION_VISIT_BUDGET = 256;

    /** Per-tick command rate for one ship. */
    public static final int MAX_RESOLVES_PER_TICK = 8;

    private static final Set<CausalConsumer> JOURNAL_CONSUMERS = Set.of(
            CausalConsumer.DIAGNOSTIC, CausalConsumer.PRESENTATION, CausalConsumer.ALERT);

    private final DamageHull hull;
    private final MaterialCatalog catalog;
    private final DamageAdmission admission;
    private final Optional<BoundedCausalJournal> journal;
    private final Map<Long, Long> lastSeenSequence = new LinkedHashMap<>();
    private final Map<Long, Long> lastCommittedSequence = new LinkedHashMap<>();
    private Optional<BoundView> bound = Optional.empty();
    private Optional<TickStamp> currentTick = Optional.empty();
    private Optional<DamageCommit> lastCommit = Optional.empty();
    private Optional<SplitObservation> lastSplit = Optional.empty();

    /**
     * @param hull occupancy
     * @param catalog materials
     * @param budget per-tick mutation budget
     */
    public DamagePipeline(DamageHull hull, MaterialCatalog catalog, DamageBudget budget) {
        this(hull, catalog, budget, Optional.empty());
    }

    /**
     * @param hull occupancy
     * @param catalog materials
     * @param budget per-tick mutation budget
     * @param journal optional causal journal
     */
    public DamagePipeline(
            DamageHull hull,
            MaterialCatalog catalog,
            DamageBudget budget,
            Optional<BoundedCausalJournal> journal) {
        this.hull = Objects.requireNonNull(hull, "hull");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.admission = new DamageAdmission(
                Objects.requireNonNull(budget, "budget"), MAX_RESOLVES_PER_TICK);
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    public DamageHull hull() {
        return hull;
    }

    public DamageAdmission admission() {
        return admission;
    }

    public Optional<DamageCommit> lastCommit() {
        return lastCommit;
    }

    public Optional<SplitObservation> lastSplit() {
        return lastSplit;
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
     * Opens a tick's admission window.
     *
     * @param tick the tick
     */
    public void beginTick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        currentTick = Optional.of(tick);
        admission.beginTick();
    }

    /**
     * Resolve a server-authored hit into a P7 plan. Commits nothing.
     *
     * @param origin who offered the command
     * @param hit the hit
     * @param protection the server-owned gate
     * @return a plan, or a named fault
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public DamageResult<DamagePlan> resolve(
            DamageOrigin origin, DamageHit hit, ProtectionVerdict protection) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(hit, "hit");
        Objects.requireNonNull(protection, "protection");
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
        DamageResult<Boolean> rate = admission.tryResolve(hit.ship());
        if (!rate.isAvailable()) {
            return DamageResult.unavailable(rate.fault().orElseThrow());
        }
        long lastSeen = lastSeenSequence.getOrDefault(hit.ship().ship().value(), 0L);
        if (hit.sequence() <= lastSeen) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, hit.ship()));
        }
        if (!protection.allowed()) {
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
        if (hit.kind() == DamageKind.BLAST) {
            if (hit.blastRadiusCells() > MAX_BLAST_RADIUS) {
                return DamageResult.unavailable(DamageFault.of(DamageFaultCode.INVALID_HIT, hit.ship()));
            }
        }
        DamageResult<DamagePlan> resolved = resolveOccupied(hit, view);
        if (!resolved.isAvailable()) {
            return resolved;
        }
        lastSeenSequence.put(hit.ship().ship().value(), hit.sequence());
        return admission.admit(resolved.orElseThrow());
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
        if (!admission.wasAdmitted(plan.hitId())) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.BUDGET_DEFERRED, plan.ship()));
        }
        long lastCommitted = lastCommittedSequence.getOrDefault(plan.ship().ship().value(), 0L);
        if (plan.sequence() <= lastCommitted) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.STALE_SEQUENCE, plan.ship()));
        }
        DamageHull.Snapshot snapshot = hull.snapshot();
        try {
            applyPlan(plan);
        } catch (RuntimeException thrown) {
            hull.restore(snapshot);
            throw thrown;
        }
        lastCommittedSequence.put(plan.ship().ship().value(), plan.sequence());
        SplitObservation split = lastSplit.orElse(
                new SplitObservation(plan.partition(), 0, PARTITION_VISIT_BUDGET));
        DamageCommit committed = new DamageCommit(plan, tick, DamageFanOut.topics(plan), split);
        lastCommit = Optional.of(committed);
        journal(committed);
        return DamageResult.of(committed);
    }

    private DamageResult<DamagePlan> resolveOccupied(DamageHit hit, BoundView view) {
        ModelPoint origin = view.frame.toModel(hit.impact());
        ModelVector direction = hit.incoming()
                .map(incoming -> toModel(view.frame, incoming))
                .orElse(ModelVector.ZERO);
        int walkCap = Math.max(1, admission.budget().hardLimit());
        List<BlockCell> cells;
        if (hit.kind() == DamageKind.BLAST) {
            cells = ExplosionVolume.cells(origin.containingCell(), hit.blastRadiusCells(), walkCap);
        } else {
            cells = GridTraversal.walk(origin, direction, walkCap);
        }
        EnergyAccount shield = EnergyAccount.afterShield(
                hit.energy(), hit.shieldAbsorbCap(), hit.bypassPermille());
        if (shield.residual() == 0) {
            DamagePlan empty = new DamagePlan(
                    DamagePlan.SCHEMA_VERSION,
                    hit.ship(),
                    hit.sequence(),
                    hit.sequence(),
                    hit.kind(),
                    List.of(),
                    List.of(),
                    shield,
                    PartitionVerdict.CONNECTED,
                    List.of());
            lastSplit = Optional.of(new SplitObservation(PartitionVerdict.CONNECTED, 0, PARTITION_VISIT_BUDGET));
            return DamageResult.of(empty);
        }
        int remaining = shield.residual();
        int armorSpent = 0;
        int toughnessSpent = 0;
        List<BlockMutation> mutations = new ArrayList<>();
        List<ComponentStrike> strikes = new ArrayList<>();
        LinkedHashSet<BlockCell> dirty = new LinkedHashSet<>();
        LinkedHashSet<BlockCell> removed = new LinkedHashSet<>();
        for (BlockCell cell : cells) {
            if (remaining <= 0) {
                break;
            }
            DamageResult<BlockSample> sample = hull.sample(cell);
            if (!sample.isAvailable()) {
                return DamageResult.unavailable(sample.fault().orElseThrow());
            }
            BlockSample occupied = sample.orElseThrow();
            if (!occupied.solid() || occupied.type().equals(BlockTypeId.AIR)) {
                continue;
            }
            MaterialProfile profile = catalog.profileOf(occupied.type());
            CellStrike strike = PenetrationMath.strike(remaining, profile);
            armorSpent = Math.addExact(armorSpent, strike.armorSpent());
            toughnessSpent = Math.addExact(toughnessSpent, strike.toughnessSpent());
            remaining = strike.leftover();
            dirty.add(cell);
            if (strike.destroyed()) {
                mutations.add(mutationFor(cell, profile.remnant()));
                removed.add(cell);
            }
            for (DamageOccupant occupant : hull.occupantsAt(cell)) {
                ComponentHealth after = nextHealth(occupant.health(), strike);
                if (after.current() != occupant.health().current()) {
                    strikes.add(new ComponentStrike(occupant.key(), cell, occupant.health(), after));
                }
            }
        }
        int leftoverExit = remaining;
        EnergyAccount energy = shield.withHull(armorSpent, toughnessSpent, leftoverExit, 0);
        SplitObservation split;
        if (removed.isEmpty()) {
            split = new SplitObservation(PartitionVerdict.CONNECTED, 0, PARTITION_VISIT_BUDGET);
        } else {
            DamageResult<SplitObservation> observed =
                    StructuralPartition.observe(hull, removed, PARTITION_VISIT_BUDGET);
            if (!observed.isAvailable()) {
                return DamageResult.unavailable(observed.fault().orElseThrow());
            }
            split = observed.orElseThrow();
        }
        lastSplit = Optional.of(split);
        return DamageResult.of(new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                hit.ship(),
                hit.sequence(),
                hit.sequence(),
                hit.kind(),
                mutations,
                strikes,
                energy,
                split.verdict(),
                List.copyOf(dirty)));
    }

    private void applyPlan(DamagePlan plan) {
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock remove) {
                hull.applyBlock(remove.cell(), BlockTypeId.AIR);
            } else if (mutation instanceof BlockMutation.SetBlock set) {
                hull.applyBlock(set.cell(), set.type());
            }
        }
        for (ComponentStrike strike : plan.componentStrikes()) {
            hull.applyHealth(strike.key(), strike.healthAfter());
        }
    }

    private void journal(DamageCommit committed) {
        if (journal.isEmpty() || currentTick.isEmpty()) {
            return;
        }
        DamagePlan plan = committed.plan();
        journal.get().append(new BoundedCausalJournal.Draft(
                plan.ship().ship(),
                currentTick.get(),
                CausalKind.WEAPON_HIT,
                "weapon-hit-" + plan.hitId(),
                InvalidationTopic.DAMAGE_TOPOLOGY,
                Optional.empty(),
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
                currentTick.get(),
                CausalKind.DAMAGE_COMMIT,
                "damage-commit-" + plan.hitId(),
                InvalidationTopic.DAMAGE_TOPOLOGY,
                Optional.empty(),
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
}
