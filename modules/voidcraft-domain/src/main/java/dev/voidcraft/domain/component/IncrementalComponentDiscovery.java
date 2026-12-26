package dev.voidcraft.domain.component;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Event-driven component discovery and ownership reconciliation.
 *
 * <p>Structure and lifecycle callbacks only coalesce bounded obligations. P2 explicitly calls
 * {@link #processDiscovery(TickStamp, int)} with a cell budget; P8 explicitly calls {@link
 * #processOwnership(TickStamp, int)} with a component budget. An unchanged ship has no job and is
 * never sampled. Same-ship overload collapses to a whole-ship cursor rather than dropping edits.
 */
@CalledOn(ThreadRole.GAME)
public final class IncrementalComponentDiscovery
        implements ShipStructureListener, ShipLifecycleListener, ComponentTopologyView {

    private static final Set<CausalConsumer> DIAGNOSTIC_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST);
    private final ComponentRegistry registry;
    private final ComponentDiscoveryCatalog catalog;
    private final ShipBlockPort blocks;
    private final int jobCapacity;
    private final long collapseToWholeShipCells;
    private final BoundedInvalidationQueue invalidations;
    private final BoundedCausalJournal journal;
    private final ComponentCausalPipeline componentPipeline;
    private final Map<ShipKey, DiscoveryJob> discoveryJobs = new LinkedHashMap<>();
    private final Map<ShipKey, DiscoveryJob> overflowDiscoveryJobs = new LinkedHashMap<>();
    private final Deque<OwnershipJob> ownershipJobs = new ArrayDeque<>();
    private final Map<ComponentKey, ComponentProvenance> provenance = new LinkedHashMap<>();
    private final Set<ShipKey> ownershipInvalidated = new LinkedHashSet<>();
    private final Set<ShipKey> discoveryDegraded = new LinkedHashSet<>();
    private final Map<ShipKey, Long> refusals = new LinkedHashMap<>();
    private int maximumQueuedJobs;

    /** Composes the S/Fleet-sized default queue and S-tier causal retention. */
    public IncrementalComponentDiscovery(
            ComponentRegistry registry,
            ComponentDiscoveryCatalog catalog,
            ShipBlockPort blocks,
            ShipLifecyclePort lifecycle) {
        this(
                registry,
                catalog,
                blocks,
                lifecycle,
                16,
                262_144L,
                new BoundedInvalidationQueue(64),
                new BoundedCausalJournal(CausalJournalLimits.patrol()));
    }

    private java.util.function.Predicate<dev.voidcraft.model.block.BlockTypeId> vacantFillers = type -> false;
    private java.util.function.BiPredicate<ShipKey, BlockCell> vacantCells = (ship, cell) -> false;
    private java.util.function.BiPredicate<ShipKey, BlockCell> lostCells = (ship, cell) -> false;

    public IncrementalComponentDiscovery(
            ComponentRegistry registry,
            ComponentDiscoveryCatalog catalog,
            ShipBlockPort blocks,
            ShipLifecyclePort lifecycle,
            int jobCapacity,
            long collapseToWholeShipCells,
            BoundedInvalidationQueue invalidations,
            BoundedCausalJournal journal) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(lifecycle, "lifecycle");
        if (jobCapacity < 1 || collapseToWholeShipCells < 1L) {
            throw new IllegalArgumentException("job capacity and collapse threshold must be positive");
        }
        this.jobCapacity = jobCapacity;
        this.collapseToWholeShipCells = collapseToWholeShipCells;
        this.invalidations = Objects.requireNonNull(invalidations, "invalidations");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.componentPipeline = new ComponentCausalPipeline(catalog, journal, invalidations);
        registry.addCommitListener(componentPipeline);
        registry.addCommitListener(this::observeComponentEvent);
        blocks.addStructureListener(this);
        lifecycle.addLifecycleListener(this);
    }

    /**
     * Names the blocks that stand in a destroyed cell without filling it (ADR-0148's breach field, and the water, lava
     * and fire that get into a hole by themselves): a component damage destroyed at such a cell keeps its destroyed
     * record, as it does at an open hole, rather than being taken for a block somebody built there. Composition-root
     * wiring, before the first tick.
     *
     * @param fillers whether a block type is one
     */
    public void useVacantFillers(java.util.function.Predicate<dev.voidcraft.model.block.BlockTypeId> fillers) {
        this.vacantFillers = Objects.requireNonNull(fillers, "fillers");
    }

    /**
     * Names the cells a hit took the block from and nobody has settled yet: a component block that stands in one now
     * was built since. It is a new component, not the wreck of the one that was lost, so it takes none of the destroyed
     * record's condition. Composition-root wiring, before the first tick.
     *
     * @param cells whether a ship's cell is one
     */
    public void useLostCells(java.util.function.BiPredicate<ShipKey, BlockCell> cells) {
        this.lostCells = Objects.requireNonNull(cells, "cells");
    }

    /**
     * Names the cells that are a hole still, whatever stands in them now: one a breach field sealed, while the field is
     * down or being taken away (ADR-0148), and one whose lost block Damage Control still owes (ADR-0038). A destroyed
     * component there keeps its destroyed record when what got into the hole goes away again. Composition-root wiring,
     * before the first tick.
     *
     * @param cells whether a ship's cell is one
     */
    public void useVacantCells(java.util.function.BiPredicate<ShipKey, BlockCell> cells) {
        this.vacantCells = Objects.requireNonNull(cells, "cells");
    }

    /** Schedules the bounded initial index build that gates a discovered ship becoming active. */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P2_APPLY_STRUCTURE_EVENTS})
    public boolean scheduleAssembly(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        CausalEntry root = journal.append(new BoundedCausalJournal.Draft(
                ship.ship(),
                tick,
                CausalKind.STRUCTURE_OBSERVED,
                "assembly",
                InvalidationTopic.COMPONENT_DISCOVERY,
                Optional.empty(),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Structure(StructureChangeKind.BLOCKS_MIXED),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO));
        return enqueueDiscovery(
                ship,
                Optional.empty(),
                InvalidationSource.ASSEMBLY,
                root.sequence(),
                1L,
                tick);
    }

    /** Callback path: append one root fact and coalesce work; never samples blocks here. */
    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Objects.requireNonNull(change, "change");
        InvalidationSource source = change.plan().isPresent()
                ? InvalidationSource.COMMITTED_BLOCK_MUTATION
                : InvalidationSource.AUTHORED_BLOCK_EDIT;
        String causeRef = change.plan().map(Object::toString).orElse(change.kind().name());
        CausalEntry root = journal.append(new BoundedCausalJournal.Draft(
                change.ship().ship(),
                change.tick(),
                CausalKind.STRUCTURE_OBSERVED,
                causeRef,
                InvalidationTopic.COMPONENT_DISCOVERY,
                Optional.of(change.region()),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Structure(change.kind()),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO));
        enqueueDiscovery(
                change.ship(),
                Optional.of(change.region()),
                source,
                root.sequence(),
                1L,
                change.tick());
    }

    /** Lifecycle callbacks cancel stale work and schedule reload revalidation for the new epoch. */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        CausalEntry root = journal.append(new BoundedCausalJournal.Draft(
                transition.after().ship(),
                transition.tick(),
                CausalKind.LIFECYCLE_TRANSITION,
                transition.reason().name(),
                InvalidationTopic.COMPONENT_DISCOVERY,
                Optional.empty(),
                Optional.empty(),
                transition.before().epoch().value(),
                transition.after().epoch().value(),
                new CausalOutcome.Lifecycle(transition.from(), transition.to(), transition.reason()),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO));
        ownershipJobs.removeIf(job -> job.involves(transition.before().ship()));
        if (transition.runsLifecycleFence()) {
            discoveryJobs.remove(transition.before().ship());
            overflowDiscoveryJobs.remove(transition.before().ship());
        }
        if (transition.to() == ShipLifecycleState.DISCOVERED) {
            enqueueDiscovery(
                    transition.after(),
                    Optional.empty(),
                    InvalidationSource.RELOAD_REVALIDATION,
                    root.sequence(),
                    1L,
                    transition.tick());
        }
        if (transition.to() == ShipLifecycleState.ACTIVE) {
            DiscoveryJob queued = discoveryJobs.get(transition.after().ship());
            if (queued != null) {
                queued.rebind(transition.after());
            }
        }
        if (transition.from() == ShipLifecycleState.DISCOVERED
                && transition.to() != ShipLifecycleState.ACTIVE) {
            discoveryJobs.remove(transition.before().ship());
            overflowDiscoveryJobs.remove(transition.before().ship());
        }
        if (transition.to() == ShipLifecycleState.RECONCILING) {
            invalidateOwnership(transition.after().ship(), root.sequence(), transition.tick());
        }
        if (transition.to() == ShipLifecycleState.RETIRED) {
            ShipKey ship = transition.after().ship();
            registry.retireShip(ship);
            discoveryJobs.remove(ship);
            overflowDiscoveryJobs.remove(ship);
            ownershipJobs.removeIf(job -> job.source().equals(ship) || job.target().equals(ship));
            provenance.entrySet().removeIf(entry -> entry.getValue().ship().equals(ship));
            ownershipInvalidated.remove(ship);
            discoveryDegraded.remove(ship);
            refusals.remove(ship);
            invalidations.releaseShip(ship);
            journal.releaseShip(ship);
            componentPipeline.releaseShip(ship);
        }
    }

    /**
     * Processes no more than {@code cellBudget} authoritative block samples in phase P2.
     *
     * <p>Jobs whose region is not resident remain queued exactly where they were. The cursor only
     * advances after a successful sample batch.
     */
    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public DiscoveryTickResult processDiscovery(TickStamp tick, int cellBudget) {
        Objects.requireNonNull(tick, "tick");
        if (cellBudget < 1) {
            throw new IllegalArgumentException("cell budget must be positive");
        }
        int examined = 0;
        int mutations = 0;
        int completed = 0;
        int deferred = 0;
        int attemptsWithoutProgress = 0;
        promoteOverflow();
        while (examined < cellBudget && !discoveryJobs.isEmpty()) {
            DiscoveryJob job = firstDiscoveryJob();
            if (!job.initialized()) {
                if (!initialize(job)) {
                    rotate(job.ship());
                    deferred++;
                    if (++attemptsWithoutProgress >= discoveryJobs.size()) {
                        break;
                    }
                    continue;
                }
            }
            if (job.cleanupPending()) {
                int remainingBudget = cellBudget - examined;
                List<ComponentRecord> batch =
                        registry.physicalAfter(job.ship(), job.cleanupAfter(), remainingBudget);
                if (batch.isEmpty()) {
                    job.finishCleanup();
                    continue;
                }
                BlockRegion liveExtent = job.region().orElseThrow();
                for (ComponentRecord record : batch) {
                    examined++;
                    job.advanceCleanupTo(record.key());
                    if (!liveExtent.contains(record.placement().cell())) {
                        mutations += remove(job, record, tick);
                    }
                }
                continue;
            }
            if (blocks.supportsSectionReads()) {
                SectionProgress progress = advanceBySection(job, cellBudget - examined, tick);
                if (progress.units() == 0) {
                    rotate(job.ship());
                    deferred++;
                    if (++attemptsWithoutProgress >= discoveryJobs.size()) {
                        break;
                    }
                    continue;
                }
                attemptsWithoutProgress = 0;
                examined += progress.units();
                mutations += progress.mutations();
                if (progress.finished()) {
                    finish(job);
                    completed++;
                } else {
                    rotate(job.ship());
                }
                continue;
            }
            int remainingBudget = cellBudget - examined;
            int zRemaining = job.region().orElseThrow().max().z() - job.nextZ() + 1;
            int batchSize = (int) Math.min(
                    Math.min((long) remainingBudget, blocks.maxSampleRegionCells()),
                    (long) zRemaining);
            BlockCell start = new BlockCell(job.nextX(), job.nextY(), job.nextZ());
            BlockCell end = new BlockCell(job.nextX(), job.nextY(), job.nextZ() + batchSize - 1);
            ShipResult<List<BlockSample>> sampled =
                    blocks.sampleRegion(job.handle(), BlockRegion.between(start, end));
            if (!sampled.isAvailable()) {
                rotate(job.ship());
                deferred++;
                if (++attemptsWithoutProgress >= discoveryJobs.size()) {
                    break;
                }
                continue;
            }
            attemptsWithoutProgress = 0;
            for (BlockSample sample : sampled.orElseThrow()) {
                mutations += reconcile(job, sample, tick);
            }
            examined += batchSize;
            if (job.advance(batchSize)) {
                finish(job);
                completed++;
            } else {
                rotate(job.ship());
            }
        }
        return new DiscoveryTickResult(
                examined,
                mutations,
                completed,
                deferred,
                discoveryJobs.size() + overflowDiscoveryJobs.size(),
                maximumQueuedJobs);
    }

    /** Queues one bounded region of components to move to a stable successor owner. */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT})
    public boolean enqueueOwnershipMigration(
            ShipKey source,
            ShipKey target,
            BlockRegion region,
            TickStamp tick) {
        return enqueueOwnershipMigration(
                source, target, region, OwnershipPlacementMapper.SAME_LOCAL_FRAME, tick);
    }

    /** Queues an ownership migration with an explicit source-to-successor placement mapping. */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT})
    public boolean enqueueOwnershipMigration(
            ShipKey source,
            ShipKey target,
            BlockRegion region,
            OwnershipPlacementMapper placementMapper,
            TickStamp tick) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(placementMapper, "placementMapper");
        Objects.requireNonNull(tick, "tick");
        if (source.equals(target)) {
            throw new IllegalArgumentException("ownership migration must name a different successor");
        }
        if (ownershipJobs.size() >= jobCapacity) {
            return false;
        }
        CausalEntry root = journal.append(new BoundedCausalJournal.Draft(
                source,
                tick,
                CausalKind.LIFECYCLE_TRANSITION,
                "ownership-migration",
                InvalidationTopic.COMPONENT_INDEX,
                Optional.of(region),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Ownership(source, Optional.of(target), true),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.WARNING));
        CausalEntry targetRoot = journal.append(new BoundedCausalJournal.Draft(
                target,
                tick,
                CausalKind.LIFECYCLE_TRANSITION,
                "ownership-migration",
                InvalidationTopic.COMPONENT_INDEX,
                Optional.empty(),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Ownership(source, Optional.of(target), true),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.WARNING));
        ownershipInvalidated.add(source);
        ownershipInvalidated.add(target);
        ownershipJobs.addLast(new OwnershipJob(
                source,
                target,
                region,
                root.sequence(),
                targetRoot.sequence(),
                placementMapper));
        maximumQueuedJobs = Math.max(
                maximumQueuedJobs,
                discoveryJobs.size() + overflowDiscoveryJobs.size() + ownershipJobs.size());
        return true;
    }

    /** Moves no more than {@code componentBudget} components in phase P8. */
    @CalledIn(TickPhase.P8_COMMIT)
    public DiscoveryTickResult processOwnership(TickStamp tick, int componentBudget) {
        Objects.requireNonNull(tick, "tick");
        if (componentBudget < 1) {
            throw new IllegalArgumentException("component budget must be positive");
        }
        int examined = 0;
        int mutations = 0;
        int completed = 0;
        int deferred = 0;
        while (examined < componentBudget && !ownershipJobs.isEmpty()) {
            OwnershipJob job = ownershipJobs.peekFirst();
            int remainingBudget = componentBudget - examined;
            ComponentCursorPage page = registry.componentsInRegionAfter(
                    job.source(), job.region(), job.after(), remainingBudget);
            if (page.examined() == 0 && page.exhausted()) {
                ownershipJobs.removeFirst();
                completed++;
                continue;
            }
            examined += page.examined();
            for (ComponentRecord before : page.matches()) {
                ComponentResult<ComponentRecord> live = registry.get(before.key(), job.source());
                if (!live.isAvailable()) {
                    continue;
                }
                ComponentRecord current = live.orElseThrow();
                ComponentResult<ComponentRecord> moved = componentPipeline.withOwnershipParents(
                        job.source(), job.sourceParentSequence(),
                        job.target(), job.targetParentSequence(),
                        () -> registry.transferOwnership(
                                current.key(),
                                job.source(),
                                current.revision(),
                                job.target(),
                                job.placementMapper().placementInTarget(current),
                                ComponentCause.OWNERSHIP_RECONCILIATION,
                                tick));
                if (moved.isAvailable()) {
                    mutations++;
                }
            }
            page.lastExamined().ifPresent(job::advanceTo);
            if (page.exhausted()) {
                ownershipJobs.removeFirst();
                completed++;
            }
        }
        return new DiscoveryTickResult(
                examined,
                mutations,
                completed,
                deferred,
                discoveryJobs.size() + overflowDiscoveryJobs.size() + ownershipJobs.size(),
                maximumQueuedJobs);
    }

    /** Explicitly completes a caller-validated split/merge assignment. */
    @CalledIn(TickPhase.P8_COMMIT)
    public void markOwnershipResolved(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        if (ownershipJobs.stream().anyMatch(job -> job.involves(ship))) {
            throw new IllegalStateException("ownership work is still queued for " + ship);
        }
        ownershipInvalidated.remove(ship);
        journal.append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.LIFECYCLE_TRANSITION,
                "ownership-resolved",
                InvalidationTopic.COMPONENT_INDEX,
                Optional.empty(),
                Optional.empty(),
                0L,
                1L,
                new CausalOutcome.Ownership(ship, Optional.of(ship), true),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO));
    }

    public boolean hasPendingDiscovery() {
        return !discoveryJobs.isEmpty() || !overflowDiscoveryJobs.isEmpty();
    }

    /** True only after this exact incarnation's bounded index obligation has published. */
    public boolean readyForActivation(ShipHandle handle) {
        Objects.requireNonNull(handle, "handle");
        DiscoveryJob active = discoveryJobs.get(handle.ship());
        DiscoveryJob overflow = overflowDiscoveryJobs.get(handle.ship());
        return active == null && overflow == null && !discoveryDegraded.contains(handle.ship());
    }

    public boolean hasPendingOwnership() {
        return !ownershipJobs.isEmpty();
    }

    public boolean discoveryDegraded(ShipKey ship) {
        return discoveryDegraded.contains(Objects.requireNonNull(ship, "ship"));
    }

    public BoundedInvalidationQueue invalidations() {
        return invalidations;
    }

    /**
     * Retires the bounded publication outbox after the current tick's synchronous consumers ran.
     * Block and component listeners deliver today's topology changes directly; no production
     * consumer polls this outbox. Keeping those already-published entries forever fills its 64
     * slots and prevents damage from reserving an exact dirty region on every later tick.
     */
    public int acknowledgePublishedInvalidations() {
        int acknowledged = 0;
        while (invalidations.poll().isPresent()) {
            acknowledged++;
        }
        return acknowledged;
    }

    /**
     * How many sampled cells a registered rule has refused to author for one ship.
     *
     * <p>A refusal is routine rather than a fault — see
     * {@link ComponentDiscoveryRule#discover(dev.voidcraft.model.block.BlockSample)} — but it is
     * still the difference between a block somebody placed and a component the ship has, and a
     * refused cell is otherwise invisible on every surface: it authors no component, so there is
     * nothing for {@code inspect component} to list and no {@code ComponentProvenance} to name
     * the block. {@code DevInspections} prints this on the component header so a bank that
     * authored nothing does not look like a bank nobody placed.
     *
     * <p><b>This is a rate, not a population.</b> Discovery re-evaluates every cell on every
     * revalidation and on every coalesced whole-ship pass, so a twelve-block bank reads twelve
     * after one pass and more after a reload. A rising count means samples are still being
     * refused; it does not count distinct blocks. It is dropped with the rest of a ship's state
     * when the ship retires.
     *
     * @param ship the ship
     * @return the refusal count for that ship
     */
    @Override
    public long refusedSamples(ShipKey ship) {
        return refusals.getOrDefault(Objects.requireNonNull(ship, "ship"), 0L);
    }

    public BoundedCausalJournal journal() {
        return journal;
    }

    @Override
    public Optional<ComponentProvenance> provenanceOf(ComponentKey component) {
        return Optional.ofNullable(provenance.get(Objects.requireNonNull(component, "component")));
    }

    @Override
    public Set<InvalidationTopic> dependenciesOf(ComponentKey component) {
        ComponentResult<ComponentRecord> record = registry.get(Objects.requireNonNull(component, "component"));
        return record.isAvailable() ? catalog.topicsFor(record.orElseThrow().typeId()) : Set.of();
    }

    @Override
    public List<TopologyInvalidation> queuedInvalidations(ShipKey ship, int limit) {
        return invalidations.snapshot(ship, limit);
    }

    @Override
    public List<TopologyInvalidation> queuedInvalidationsFor(
            ShipKey ship, ComponentKey component, BlockCell cell, int limit) {
        return invalidations.snapshotMatching(ship, component, cell, limit);
    }

    @Override
    public List<CausalEntry> explain(ComponentKey component, int limit) {
        ComponentResult<ComponentRecord> current = registry.get(component);
        return current.isAvailable()
                ? journal.explain(component, current.orElseThrow().ship(), limit)
                : journal.explain(component, limit);
    }

    /**
     * How many block cells discovery still has to examine before a ship's index is current.
     *
     * <p>Zero when the ship has no queued job. A job not yet started counts its whole region, or
     * {@code -1} when it will walk the ship's extent and has not asked for it yet. A read for
     * diagnostics and scenario progress; it samples nothing.
     *
     * @param ship the ship
     * @return the cells remaining, or {@code -1} when not yet known
     */
    public long pendingCells(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        DiscoveryJob job = discoveryJobs.get(ship);
        if (job == null) {
            job = overflowDiscoveryJobs.get(ship);
        }
        return job == null ? 0L : job.remainingCells();
    }

    @Override
    public boolean ownershipInvalidated(ShipKey ship) {
        return ownershipInvalidated.contains(Objects.requireNonNull(ship, "ship"));
    }

    private boolean enqueueDiscovery(
            ShipHandle handle,
            Optional<BlockRegion> region,
            InvalidationSource source,
            long parentSequence,
            long causeCount,
            TickStamp tick) {
        ShipKey ship = handle.ship();
        DiscoveryJob existing = discoveryJobs.get(ship);
        if (existing == null) {
            existing = overflowDiscoveryJobs.get(ship);
        }
        if (existing != null) {
            long mergedCauseCount = Math.addExact(existing.causeCount(), causeCount);
            Optional<BlockRegion> mergedRegion = mergeRegion(
                    existing.region(), region, collapseToWholeShipCells);
            CausalEntry coalescedRoot = journal.append(new BoundedCausalJournal.Draft(
                    ship,
                    tick,
                    CausalKind.STRUCTURE_OBSERVED,
                    "coalesced-structure",
                    InvalidationTopic.COMPONENT_DISCOVERY,
                    mergedRegion,
                    Optional.empty(),
                    0L,
                    mergedCauseCount,
                    new CausalOutcome.Invalidation(
                            InvalidationSource.COALESCED,
                            Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                            mergedCauseCount),
                    DIAGNOSTIC_CONSUMERS,
                    CausalSeverity.INFO));
            existing.merge(
                    handle,
                    mergedRegion,
                    existing.followUpRegion().isPresent()
                            ? mergeRegion(existing.followUpRegion().orElseThrow(), region, collapseToWholeShipCells)
                            : normalizeRegion(region, collapseToWholeShipCells),
                    source,
                    coalescedRoot.sequence(),
                    causeCount);
            componentPipeline.enqueueExternal(
                    ship,
                    existing.region(),
                    existing.region().isEmpty(),
                    InvalidationSource.COALESCED,
                    Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                    coalescedRoot.sequence(),
                    mergedCauseCount,
                    tick);
            return true;
        }
        if (discoveryJobs.size() >= jobCapacity) {
            discoveryDegraded.add(ship);
            journal.withParent(ship, parentSequence, () -> journal.append(
                    new BoundedCausalJournal.Draft(
                            ship,
                            tick,
                            CausalKind.QUEUE_OVERLOAD,
                            "discovery-job-capacity",
                            InvalidationTopic.COMPONENT_DISCOVERY,
                            region,
                            Optional.empty(),
                            0L,
                            0L,
                            new CausalOutcome.Invalidation(source, Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                                    causeCount),
                            DIAGNOSTIC_CONSUMERS,
                            CausalSeverity.CRITICAL)));
            if (overflowDiscoveryJobs.size() >= jobCapacity) {
                return false;
            }
            DiscoveryJob overflow = new DiscoveryJob(
                    handle, Optional.empty(), InvalidationSource.COALESCED, parentSequence, causeCount);
            overflowDiscoveryJobs.put(ship, overflow);
            maximumQueuedJobs = Math.max(
                    maximumQueuedJobs,
                    discoveryJobs.size() + overflowDiscoveryJobs.size() + ownershipJobs.size());
            componentPipeline.enqueueExternal(
                    ship,
                    Optional.empty(),
                    true,
                    InvalidationSource.COALESCED,
                    Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                    parentSequence,
                    causeCount,
                    tick);
            return true;
        }
        Optional<BlockRegion> normalizedRegion = normalizeRegion(region, collapseToWholeShipCells);
        DiscoveryJob job = new DiscoveryJob(
                handle, normalizedRegion, source, parentSequence, causeCount);
        discoveryJobs.put(ship, job);
        maximumQueuedJobs = Math.max(
                maximumQueuedJobs,
                discoveryJobs.size() + overflowDiscoveryJobs.size() + ownershipJobs.size());
        componentPipeline.enqueueExternal(
                ship,
                normalizedRegion,
                normalizedRegion.isEmpty(),
                source,
                Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                parentSequence,
                causeCount,
                tick);
        return true;
    }

    private void observeComponentEvent(ComponentEvent event) {
        if (event instanceof ComponentEvent.Removed) {
            provenance.remove(event.component());
            return;
        }
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            ComponentProvenance existing = provenance.get(event.component());
            if (existing != null) {
                provenance.put(event.component(), existing.migrated(
                        transferred.after().ship(),
                        transferred.after().placement().cell(),
                        event.tick(),
                        componentPipeline.lastMutationSequence(event.component())));
            }
            return;
        }
        if (event instanceof ComponentEvent.Updated updated
                && !updated.before().placement().equals(updated.after().placement())) {
            provenance.remove(event.component());
        }
    }

    private void invalidateOwnership(ShipKey ship, long parentSequence, TickStamp tick) {
        ownershipInvalidated.add(ship);
        componentPipeline.enqueueExternal(
                ship,
                Optional.empty(),
                true,
                InvalidationSource.OWNERSHIP_INVALIDATED,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                parentSequence,
                1L,
                tick);
    }

    private boolean initialize(DiscoveryJob job) {
        if (job.region().isEmpty()) {
            ShipResult<BlockRegion> extent = blocks.extentOf(job.handle());
            if (!extent.isAvailable()) {
                return false;
            }
            job.initialize(extent.orElseThrow());
        } else {
            job.initialize(job.region().orElseThrow());
        }
        return true;
    }

    private int reconcile(DiscoveryJob job, BlockSample sample, TickStamp tick) {
        ComponentResult<List<ComponentRecord>> atCell =
                registry.inRegion(job.ship(), BlockRegion.of(sample.cell()));
        if (!atCell.isAvailable()) {
            throw new IllegalStateException("a single-cell component query exceeded its configured bound");
        }
        List<ComponentRecord> managed = atCell.orElseThrow().stream()
                .filter(this::discoveryManaged)
                .toList();
        Optional<ComponentDiscoveryCatalog.Entry> rule = catalog.find(sample.type());
        if (rule.isEmpty()) {
            boolean lost = managed.stream()
                    .anyMatch(record -> record.operatingState() == ComponentOperatingState.DESTROYED);
            if (lost && (vacantFillers.test(sample.type()) || vacantCells.test(job.ship(), sample.cell()))) {
                // A breach field (ADR-0148), water or a fire in a destroyed block's hole is no rebuild. What damage
                // destroyed there stays destroyed and owed, exactly as it does while the hole is empty.
                return removeManaged(job, managed.stream()
                        .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED)
                        .toList(), tick);
            }
            return removeManaged(job, managed, tick);
        }
        ComponentDiscoveryCatalog.Entry entry = rule.orElseThrow();
        Optional<DiscoveredComponent> authored = entry.rule().discover(sample);
        if (authored.isEmpty()) {
            // The rule refused this sample — see ComponentDiscoveryRule#discover. A refused cell
            // is indistinguishable from an unregistered one from here on: whatever discovery
            // managed there stops being managed, so a thruster that loses the facing it was
            // authored from stops contributing thrust rather than contributing it on a guess.
            refusals.merge(job.ship(), 1L, Long::sum);
            return removeManaged(job, managed, tick);
        }
        DiscoveredComponent discovered = authored.orElseThrow();
        if (!discovered.typeId().equals(entry.componentType())) {
            throw new IllegalStateException("discovery rule returned undeclared type " + discovered.typeId());
        }
        if (!discovered.placement().cell().equals(sample.cell())) {
            throw new IllegalStateException("discovery rule moved sample " + sample.cell()
                    + " to " + discovered.placement().cell());
        }
        if (!registry.catalog().contains(discovered.typeId())) {
            throw new IllegalStateException("discovery rule names unregistered component type "
                    + discovered.typeId());
        }
        // The same-type record discovery already manages here, whatever way it points and whatever
        // class it was built in. What a hit took from here with its block is not what stands here now.
        ComponentRecord displaced = managed.stream()
                .filter(record -> record.typeId().equals(discovered.typeId()))
                .filter(record -> record.operatingState() != ComponentOperatingState.DESTROYED
                        || !lostCells.test(job.ship(), sample.cell()))
                .findFirst()
                .orElse(null);
        // Type *and* placement. A component whose authored placement no longer matches what the
        // block says is not the same component: Issue #130 made placement depend on the block's
        // facing, so rotating a thruster in place changes its ship-local thrust axis while its
        // type and cell stay put. Matching on type alone revalidated the old axis and the ship
        // went on being pushed toward the heading the nozzle used to have. Placement is immutable
        // after registration (ComponentRegistry#update takes health, state, and extension and
        // nothing else), so the honest reconciliation is a new component, exactly as it already
        // is for a physically replaced block.
        //
        // Compared with samePlacement rather than with equals: see that method.
        //
        // Type, placement *and grade* (Issue #271). A light thruster swapped in for a standard one
        // in the same cell, facing the same way, is not the same component either: its rating, its
        // demand and its maximum health all come from its class, and the registry's update path
        // cannot change a grade any more than it can change a placement. So a grade change is a
        // replacement, exactly as a rotation is.
        ComponentRecord matching = displaced != null
                && samePlacement(displaced, discovered)
                && displaced.grade() == discovered.grade() ? displaced : null;
        boolean revalidatedExisting = matching != null;
        int mutations = 0;
        if (matching == null) {
            ComponentCause cause = job.source() == InvalidationSource.RELOAD_REVALIDATION
                    ? ComponentCause.REVALIDATION
                    : ComponentCause.DISCOVERY;
            // Condition survives a re-orientation. A rotation is the only thing that reaches
            // here with a same-type, same-class predecessor, and re-authorship is not meant to be
            // a repair:
            // a thruster at 10/100 that someone turns must not come back at 100/100, and one
            // that was knocked INOPERATIVE must not come back OPERATIONAL. What the rule
            // authors still wins for the extension, because that is where a main engine's
            // alignment cone lives and the cone has to follow the new axis — which is also why
            // a deliberately DISABLED actuator comes back ENABLED. See ADR-0046 D4.
            //
            // A class change is not a rotation (ADR-0070). Somebody replaced the block with a
            // different machine, and its condition is the new machine's: carrying 40/100 across
            // onto a capital mount rated 250 would read as a damaged capital mount nobody shot,
            // and carrying 100/100 onto a light one rated 60 is a health record the class says
            // cannot exist. So only a same-class predecessor lends its condition.
            ComponentRecord predecessor = displaced != null && displaced.grade() == discovered.grade()
                    ? displaced
                    : null;
            ComponentHealth health =
                    predecessor == null ? discovered.health() : predecessor.health();
            ComponentOperatingState operatingState =
                    predecessor == null ? discovered.operatingState() : predecessor.operatingState();
            // And the extension is the authored one, re-authored from the predecessor's where the type keeps
            // state across a turn (ComponentExtension#reauthoredFrom): a tractor emitter's heat and trip.
            Optional<ComponentExtension> extension = predecessor == null || predecessor.extension().isEmpty()
                    ? discovered.extension()
                    : discovered.extension().map(fresh -> fresh.reauthoredFrom(
                            predecessor.extension().orElseThrow()));
            // Registered before the predecessor is removed, deliberately. A refused
            // registration throws below, and under the other order the cell would already be
            // empty when it did — losing the component to a failure that changed nothing.
            ComponentResult<ComponentRecord> registered = journal.withParent(
                    job.ship(),
                    job.parentSequence(),
                    () -> registry.registerPhysical(
                            job.ship(),
                            discovered.typeId(),
                            discovered.grade(),
                            discovered.placement(),
                            health,
                            operatingState,
                            extension,
                            cause,
                            tick));
            if (!registered.isAvailable()) {
                throw new IllegalStateException("discovery registration refused: "
                        + registered.fault().orElseThrow().code());
            }
            matching = registered.orElseThrow();
            mutations++;
        }
        for (ComponentRecord record : managed) {
            if (!record.key().equals(matching.key())) {
                mutations += remove(job, record, tick);
            }
        }
        long causalSequence = componentPipeline.lastMutationSequence(matching.key());
        if (revalidatedExisting) {
            ComponentRecord revalidated = matching;
            CausalEntry revalidationEntry = journal.withParent(
                    job.ship(), job.parentSequence(), () -> journal.append(
                    new BoundedCausalJournal.Draft(
                            job.ship(),
                            tick,
                            CausalKind.COMPONENT_REVALIDATED,
                            job.source().name(),
                            InvalidationTopic.COMPONENT_INDEX,
                            Optional.of(BlockRegion.of(sample.cell())),
                            Optional.of(revalidated.key()),
                            revalidated.revision().value(),
                            revalidated.revision().value(),
                            new CausalOutcome.ComponentMutation(
                                    CausalOutcome.MutationKind.REVALIDATED,
                                    Optional.of(revalidated.health()),
                                    Optional.of(revalidated.health()),
                                    Optional.of(revalidated.operatingState()),
                                    Optional.of(revalidated.operatingState()),
                                    ComponentCause.REVALIDATION),
                            DIAGNOSTIC_CONSUMERS,
                            CausalSeverity.INFO)));
            causalSequence = revalidationEntry.sequence();
        } else if (causalSequence == 0L) {
            causalSequence = job.parentSequence();
        }
        ComponentProvenance previous = provenance.get(matching.key());
        ComponentProvenance current = previous == null
                ? new ComponentProvenance(
                        matching.key(),
                        matching.ship(),
                        sample.cell(),
                        sample.type(),
                        job.source(),
                        tick,
                        tick,
                        causalSequence)
                : previous.reverified(
                        matching.ship(), sample.type(), job.source(), tick, causalSequence);
        provenance.put(matching.key(), current);
        return mutations;
    }

    /** What one section-read advance did: budget units spent, registry mutations, and whether the job is done. */
    private record SectionProgress(int units, int mutations, boolean finished) {
    }

    /**
     * Advances a job along z-runs read from whole sections, in exactly the per-cell path's order.
     *
     * <p>Section reads change how the blocks are fetched, never the order they are reconciled in:
     * the cursor still walks x, then y, then z across the whole region, so components are registered
     * in the same order and get the same keys as a cell-at-a-time walk would give them. The sections
     * of the current 16-wide x slab are read once and kept until the cursor leaves the slab.
     *
     * <p>A run of cells is skipped outright when its section is empty and discovery manages nothing
     * there, and a cell whose block no rule claims is skipped when discovery manages nothing at it.
     * Everything else goes through {@link #reconcile}, unchanged. Budget units track that work: a row
     * of consecutive skipped runs is one unit, scanning a run is one, and each cell reconciled is one
     * more.
     *
     * @return the progress; zero units when the first section needed could not be read
     */
    private SectionProgress advanceBySection(DiscoveryJob job, int budget, TickStamp tick) {
        BlockRegion work = job.region().orElseThrow();
        int units = 0;
        int mutations = 0;
        // A row (one x, one y) of consecutive skippable runs costs one unit however many sections it
        // crosses: nothing along it can author or remove anything, so crossing it is not work.
        long skippingRow = Long.MIN_VALUE;
        while (units < budget) {
            int x = job.nextX();
            int y = job.nextY();
            int z = job.nextZ();
            SectionCache cached = job.section(x, y, z);
            if (cached == null) {
                int sx = Math.floorDiv(x, BlockSection.EDGE);
                int sy = Math.floorDiv(y, BlockSection.EDGE);
                int sz = Math.floorDiv(z, BlockSection.EDGE);
                ShipResult<BlockSection> read = blocks.readSection(job.handle(), sx, sy, sz);
                if (!read.isAvailable()) {
                    break;
                }
                BlockSection section = read.orElseThrow();
                BlockRegion box = BlockRegion.between(section.min(), new BlockCell(section.min().x() + 15,
                        section.min().y() + 15, section.min().z() + 15));
                ComponentResult<List<ComponentRecord>> there = registry.inRegion(job.ship(), box);
                if (!there.isAvailable()) {
                    throw new IllegalStateException("a one-section component query exceeded its configured bound");
                }
                Set<BlockCell> managed = new java.util.HashSet<>();
                for (ComponentRecord record : there.orElseThrow()) {
                    if (discoveryManaged(record)) {
                        managed.add(record.placement().cell());
                    }
                }
                boolean[] ruled = new boolean[section.palette().size()];
                for (int i = 0; i < ruled.length; i++) {
                    BlockSection.Entry entry = section.palette().get(i);
                    ruled[i] = !entry.isAir() && catalog.find(entry.type()).isPresent();
                }
                cached = new SectionCache(section, managed, ruled);
                job.cache(sx, sy, sz, cached);
            }
            BlockSection section = cached.section();
            int runEnd = Math.min(work.max().z(), section.min().z() + BlockSection.EDGE - 1);
            int run = runEnd - z + 1;
            if (cached.managed().isEmpty() && (section.isEmpty() || cached.ruleless())) {
                long row = ((long) x << 32) ^ (y & 0xffffffffL);
                if (row != skippingRow) {
                    units++;
                    skippingRow = row;
                }
            } else {
                skippingRow = Long.MIN_VALUE;
                int dx = x - section.min().x();
                int dy = y - section.min().y();
                // Scanning the run's palette indices is one unit; each cell reconciled is one more.
                units++;
                for (int cz = z; cz <= runEnd; cz++) {
                    int dz = cz - section.min().z();
                    int index = section.paletteIndex(dx, dy, dz);
                    if (!cached.ruled()[index] && !cached.managed().contains(new BlockCell(x, y, cz))) {
                        continue;
                    }
                    units++;
                    mutations += reconcile(job, section.sample(dx, dy, dz), tick);
                }
                // The cached managed set stays true for every cell still ahead: reconcile only ever
                // registers or removes at the cell it was given, and the walk never returns to one.
                // A new structure event restarts the job (merge), which empties the slab cache.
            }
            if (job.advance(run)) {
                return new SectionProgress(Math.max(units, 1), mutations, true);
            }
        }
        return new SectionProgress(units, mutations, false);
    }

    /** One section of the current slab, and what discovery manages inside it. */
    private record SectionCache(BlockSection section, Set<BlockCell> managed, boolean[] ruled) {

        /** @return true when no block in the section is one a rule claims */
        boolean ruleless() {
            for (boolean rule : ruled) {
                if (rule) {
                    return false;
                }
            }
            return true;
        }
    }

    private int removeManaged(DiscoveryJob job, List<ComponentRecord> managed, TickStamp tick) {
        int mutations = 0;
        for (ComponentRecord record : managed) {
            mutations += remove(job, record, tick);
        }
        return mutations;
    }

    private int remove(DiscoveryJob job, ComponentRecord record, TickStamp tick) {
        ComponentResult<ComponentRecord> removed = journal.withParent(
                job.ship(),
                job.parentSequence(),
                () -> registry.remove(
                        record.key(),
                        job.ship(),
                        record.revision(),
                        job.source() == InvalidationSource.RELOAD_REVALIDATION
                                ? ComponentCause.REVALIDATION
                                : ComponentCause.DISCOVERY,
                        tick));
        if (!removed.isAvailable()) {
            return 0;
        }
        provenance.remove(record.key());
        return 1;
    }

    /**
     * Whether a managed record's placement is the one the rule just authored.
     *
     * <p>Not {@code ComponentPlacement.equals}. That record holds a {@code ModelVector} of
     * doubles, and a record's generated equality compares doubles with {@link Double#compare},
     * so {@code -0.0 != 0.0}. Every rule in the repository today authors its forward axis from
     * integer steps or a literal, so no signed zero can reach here — but the comparison is on
     * the path that decides whether a component is removed and re-registered, and an invariant
     * that load-bearing should not be an accident of how the current rules happen to build a
     * vector. Comparing with {@code ==} treats {@code -0.0 == 0.0}, which is what "the same
     * direction" means.
     *
     * <p>The cell is compared too, though it is redundant twice over: every managed record came
     * from a single-cell query and the rule is already required to name the sampled cell. It
     * costs nothing and it means this method answers the question its name asks.
     *
     * @param record a discovery-managed record at the sampled cell
     * @param discovered what the rule authored for that sample
     * @return true when they occupy the same cell and point the same way
     */
    private static boolean samePlacement(ComponentRecord record, DiscoveredComponent discovered) {
        ComponentPlacement was = record.placement();
        ComponentPlacement now = discovered.placement();
        return was.cell().equals(now.cell())
                && was.forward().x() == now.forward().x()
                && was.forward().y() == now.forward().y()
                && was.forward().z() == now.forward().z();
    }

    private boolean discoveryManaged(ComponentRecord record) {
        return record.origin() == dev.voidcraft.model.component.ComponentOrigin.PHYSICAL;
    }

    /**
     * A walk that reached the end of its region: done, unless structure changes arrived while it walked, which
     * become the region of a fresh walk at the back of the queue.
     */
    private void finish(DiscoveryJob job) {
        if (job.startFollowUp()) {
            rotate(job.ship());
            return;
        }
        discoveryJobs.remove(job.ship());
        if (!overflowDiscoveryJobs.containsKey(job.ship())) {
            discoveryDegraded.remove(job.ship());
        }
        promoteOverflow();
    }

    private DiscoveryJob firstDiscoveryJob() {
        return discoveryJobs.values().iterator().next();
    }

    private void rotate(ShipKey ship) {
        DiscoveryJob job = discoveryJobs.remove(ship);
        if (job != null) {
            discoveryJobs.put(ship, job);
        }
    }

    private void promoteOverflow() {
        while (discoveryJobs.size() < jobCapacity && !overflowDiscoveryJobs.isEmpty()) {
            Map.Entry<ShipKey, DiscoveryJob> next = overflowDiscoveryJobs.entrySet().iterator().next();
            overflowDiscoveryJobs.remove(next.getKey());
            discoveryJobs.put(next.getKey(), next.getValue());
        }
    }

    private static BlockRegion union(BlockRegion left, BlockRegion right) {
        return BlockRegion.between(
                new BlockCell(
                        Math.min(left.min().x(), right.min().x()),
                        Math.min(left.min().y(), right.min().y()),
                        Math.min(left.min().z(), right.min().z())),
                new BlockCell(
                        Math.max(left.max().x(), right.max().x()),
                        Math.max(left.max().y(), right.max().y()),
                        Math.max(left.max().z(), right.max().z())));
    }

    private static Optional<BlockRegion> normalizeRegion(
            Optional<BlockRegion> region, long collapseThreshold) {
        return region.filter(candidate -> candidate.cellCount() <= collapseThreshold);
    }

    private static Optional<BlockRegion> mergeRegion(
            Optional<BlockRegion> left,
            Optional<BlockRegion> right,
            long collapseThreshold) {
        if (left.isEmpty() || right.isEmpty()) {
            return Optional.empty();
        }
        try {
            return normalizeRegion(
                    Optional.of(union(left.orElseThrow(), right.orElseThrow())),
                    collapseThreshold);
        } catch (IllegalArgumentException uncountableUnion) {
            return Optional.empty();
        }
    }

    private static final class DiscoveryJob {
        private ShipHandle handle;
        private Optional<BlockRegion> region;
        private InvalidationSource source;
        private long parentSequence;
        private long causeCount;
        private boolean cleanupPending;
        private Optional<ComponentKey> cleanupAfter = Optional.empty();
        private boolean initialized;
        /** What changed after this walk began, to walk next; an empty region is the whole ship. */
        private Optional<Optional<BlockRegion>> followUp = Optional.empty();
        private int nextX;
        private int nextY;
        private int nextZ;
        private int slabSectionX = Integer.MIN_VALUE;
        private final Map<Long, SectionCache> slab = new java.util.HashMap<>();

        DiscoveryJob(
                ShipHandle handle,
                Optional<BlockRegion> region,
                InvalidationSource source,
                long parentSequence,
                long causeCount) {
            this.handle = handle;
            this.region = region;
            this.source = source;
            this.parentSequence = parentSequence;
            this.causeCount = causeCount;
            this.cleanupPending = region.isEmpty();
        }

        /**
         * Folds a later structure change into this job.
         *
         * <p>A walk already under way keeps its place, and the change waits as the next walk's region. It used
         * to restart the walk from the start of the merged region, so a ship whose structure changed more often
         * than one walk could finish — a hull under sustained fire, every hit an edit — was walked from the
         * start forever, and a block placed on her was never reached. The cells already walked are in the
         * follow-up if they changed; the cells ahead are read afresh, so the section cache is dropped.
         *
         * @param mergedRegion the whole job's region, for a walk not yet begun
         * @param mergedFollowUp the pending changes with this one, for a walk under way
         */
        void merge(
                ShipHandle newHandle,
                Optional<BlockRegion> mergedRegion,
                Optional<BlockRegion> mergedFollowUp,
                InvalidationSource newSource,
                long newParentSequence,
                long additionalCauses) {
            handle = newHandle;
            source = source == newSource ? source : InvalidationSource.COALESCED;
            parentSequence = newParentSequence;
            causeCount = Math.addExact(causeCount, additionalCauses);
            if (initialized) {
                followUp = Optional.of(mergedFollowUp);
                slab.clear();
                slabSectionX = Integer.MIN_VALUE;
                return;
            }
            region = mergedRegion;
            if (mergedRegion.isEmpty()) {
                cleanupPending = true;
                cleanupAfter = Optional.empty();
            }
            initialized = false;
        }

        /** @return the region queued behind this walk, when one is; an empty inner region is the whole ship */
        Optional<Optional<BlockRegion>> followUpRegion() {
            return followUp;
        }

        /**
         * Starts the queued follow-up walk in place of this finished one.
         *
         * @return false when nothing was queued and the job is done
         */
        boolean startFollowUp() {
            if (followUp.isEmpty()) {
                return false;
            }
            region = followUp.orElseThrow();
            followUp = Optional.empty();
            cleanupPending = region.isEmpty();
            cleanupAfter = Optional.empty();
            initialized = false;
            slab.clear();
            slabSectionX = Integer.MIN_VALUE;
            return true;
        }

        SectionCache section(int x, int y, int z) {
            int sx = Math.floorDiv(x, BlockSection.EDGE);
            if (sx != slabSectionX) {
                slab.clear();
                slabSectionX = sx;
                return null;
            }
            return slab.get(sectionKey(Math.floorDiv(y, BlockSection.EDGE), Math.floorDiv(z, BlockSection.EDGE)));
        }

        void cache(int sx, int sy, int sz, SectionCache section) {
            if (sx != slabSectionX) {
                slab.clear();
                slabSectionX = sx;
            }
            slab.put(sectionKey(sy, sz), section);
        }

        private static long sectionKey(int sy, int sz) {
            return ((long) sy << 32) ^ (sz & 0xffffffffL);
        }

        void initialize(BlockRegion workRegion) {
            slab.clear();
            slabSectionX = Integer.MIN_VALUE;
            region = Optional.of(workRegion);
            nextX = workRegion.min().x();
            nextY = workRegion.min().y();
            nextZ = workRegion.min().z();
            initialized = true;
        }

        void rebind(ShipHandle currentHandle) {
            handle = currentHandle;
        }

        long remainingCells() {
            if (region.isEmpty()) {
                return -1L;
            }
            BlockRegion work = region.orElseThrow();
            if (!initialized) {
                return work.cellCount();
            }
            long zSpan = (long) work.max().z() - work.min().z() + 1;
            long ySpan = (long) work.max().y() - work.min().y() + 1;
            long wholeColumnsLeft = (long) work.max().x() - nextX;
            long rowsLeftInColumn = (long) work.max().y() - nextY;
            long cellsLeftInRow = (long) work.max().z() - nextZ + 1;
            return Math.max(0L, wholeColumnsLeft * ySpan * zSpan + rowsLeftInColumn * zSpan + cellsLeftInRow);
        }

        /** Advances along z, then y, then x; returns true when the inclusive region is complete. */
        boolean advance(int cells) {
            BlockRegion work = region.orElseThrow();
            nextZ += cells;
            if (nextZ <= work.max().z()) {
                return false;
            }
            nextZ = work.min().z();
            nextY++;
            if (nextY <= work.max().y()) {
                return false;
            }
            nextY = work.min().y();
            nextX++;
            return nextX > work.max().x();
        }

        ShipKey ship() {
            return handle.ship();
        }

        ShipHandle handle() {
            return handle;
        }

        Optional<BlockRegion> region() {
            return region;
        }

        InvalidationSource source() {
            return source;
        }

        long parentSequence() {
            return parentSequence;
        }

        long causeCount() {
            return causeCount;
        }

        boolean initialized() {
            return initialized;
        }

        boolean cleanupPending() {
            return cleanupPending;
        }

        Optional<ComponentKey> cleanupAfter() {
            return cleanupAfter;
        }

        void advanceCleanupTo(ComponentKey key) {
            cleanupAfter = Optional.of(key);
        }

        void finishCleanup() {
            cleanupPending = false;
        }

        int nextX() {
            return nextX;
        }

        int nextY() {
            return nextY;
        }

        int nextZ() {
            return nextZ;
        }
    }

    private static final class OwnershipJob {
        private final ShipKey source;
        private final ShipKey target;
        private final BlockRegion region;
        private final long sourceParentSequence;
        private final long targetParentSequence;
        private final OwnershipPlacementMapper placementMapper;
        private Optional<ComponentKey> after = Optional.empty();

        OwnershipJob(
                ShipKey source,
                ShipKey target,
                BlockRegion region,
                long sourceParentSequence,
                long targetParentSequence,
                OwnershipPlacementMapper placementMapper) {
            this.source = source;
            this.target = target;
            this.region = region;
            this.sourceParentSequence = sourceParentSequence;
            this.targetParentSequence = targetParentSequence;
            this.placementMapper = placementMapper;
        }

        void advanceTo(ComponentKey key) {
            after = Optional.of(key);
        }

        ShipKey source() {
            return source;
        }

        ShipKey target() {
            return target;
        }

        BlockRegion region() {
            return region;
        }

        long sourceParentSequence() {
            return sourceParentSequence;
        }

        long targetParentSequence() {
            return targetParentSequence;
        }

        OwnershipPlacementMapper placementMapper() {
            return placementMapper;
        }

        Optional<ComponentKey> after() {
            return after;
        }

        boolean involves(ShipKey ship) {
            return source.equals(ship) || target.equals(ship);
        }
    }
}
