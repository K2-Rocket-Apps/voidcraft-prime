package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.CompartmentTopologyFault;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.telemetry.CausalConsumer;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative bridge from a ship's real blocks and components to ADR-0032 compartments.
 *
 * <p>Physical state is the source of topology truth. This system subscribes to Issue #10's
 * structure and lifecycle events, to the component registry, and to Issue #24's committed damage
 * plans, and turns each of them into bounded resample work whose only output is a
 * {@link CellWrite} against the ship's mirror. It never scans a ship outside a queued job, and an
 * unchanged ship costs nothing: callbacks coalesce obligations, phase P2 spends a cell budget on
 * them, and phase P4 publishes through {@link CompartmentTopologyScheduler}.
 *
 * <p>Three sources, three shapes:
 *
 * <ul>
 *   <li><b>Blocks.</b> {@link SealCatalog} classifies each sampled cell. This is the whole of
 *       hull, plating, glass, vents, and bulkhead grading.
 *   <li><b>Doors.</b> A door's position is component state, not a readable block property, so a
 *       committed {@link AtmosphereTypes#DOOR} event overlays {@code DOOR_OPEN} onto the cell the
 *       block already classified {@code DOOR_CLOSED}. Toggling costs one cell write and, by
 *       ADR-0032 D2, no partition work at all.
 *   <li><b>Damage.</b> A committed plan that empties a sealing cell mints a {@code BREACH}
 *       connector there rather than plain air, which is what keeps a breached room a room while
 *       it vents. A player who mines the same wall by hand produces authored air, and the room
 *       merges with the exterior — ADR-0032 D1's two deliberately different behaviours.
 * </ul>
 *
 * <p>Minted breaches are reviewed once the topology publishes: a breach cluster the published
 * view does not use — fewer than two sides, so it conducts between nothing — dissolves back to
 * air. That is what stops a destroyed conduit in the middle of a room from leaving a permanent
 * non-member hole in it, and it is why a partial penetration of a two-layer hull does not report
 * a breach until the inner layer goes too.
 */
@CalledOn(ThreadRole.GAME)
public final class CompartmentTopologySystem
        implements ShipStructureListener, ShipLifecycleListener, ComponentListener,
                DamageCommitObserver, CompartmentTopologySource, DoorMutationPort {

    /** Faces shared by every neighbourhood probe, in +x, -x, +y, -y, +z, -z order. */
    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private static final Set<CausalConsumer> DIAGNOSTIC_CONSUMERS =
            Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST);
    private static final Set<InvalidationTopic> TOPICS =
            Set.of(InvalidationTopic.ATMOSPHERE_TOPOLOGY);

    /** Loose cells beyond which a ship's pending list collapses into its region job. */
    public static final int DEFAULT_LOOSE_CELL_CAPACITY = 4_096;

    /**
     * Distinct pending regions one ship retains before they are unioned into one box.
     *
     * <p>This is the number that decides whether "a localized edit costs its own cell" survives
     * more than one edit per tick. Coalescing two far-apart edits into their bounding box would
     * re-read everything between them — on a 2,197-cell ship, independent review measured 1,331
     * samples for two corner edits — so distinct regions stay distinct until there are more of
     * them than this, and only then does the bounded degradation to one box happen.
     */
    public static final int DEFAULT_PENDING_REGION_CAPACITY = 64;

    private final CompartmentTopologyScheduler scheduler;
    private final SealCatalog seals;
    private final ShipBlockPort blocks;
    private final ComponentRegistry components;
    private final Optional<BoundedCausalJournal> journal;
    private final int looseCellCapacity;
    private final int pendingRegionCapacity;
    private final Map<ShipKey, ShipAtmosphere> ships = new LinkedHashMap<>();
    private final Deque<ShipKey> jobOrder = new ArrayDeque<>();
    private final Set<ShipKey> retiredShips = new LinkedHashSet<>();
    private final Set<ShipKey> breachReviewShips = new LinkedHashSet<>();
    private AtmosphereTickResult lastTickResult = AtmosphereTickResult.idle(0, 0);

    /**
     * @param scheduler the ADR-0032 scheduler this system feeds
     * @param seals the production seal table
     * @param blocks the authoritative block reads
     * @param components the registry that owns door state
     */
    public CompartmentTopologySystem(
            CompartmentTopologyScheduler scheduler,
            SealCatalog seals,
            ShipBlockPort blocks,
            ComponentRegistry components) {
        this(
                scheduler,
                seals,
                blocks,
                components,
                Optional.empty(),
                DEFAULT_LOOSE_CELL_CAPACITY,
                DEFAULT_PENDING_REGION_CAPACITY);
    }

    /**
     * @param scheduler the ADR-0032 scheduler this system feeds
     * @param seals the production seal table
     * @param blocks the authoritative block reads
     * @param components the registry that owns door state
     * @param journal causal journal for queued obligations, empty in tests asserting cells only
     * @param looseCellCapacity loose cells retained before collapsing into the region job
     * @param pendingRegionCapacity distinct regions retained before they are unioned into one box
     */
    public CompartmentTopologySystem(
            CompartmentTopologyScheduler scheduler,
            SealCatalog seals,
            ShipBlockPort blocks,
            ComponentRegistry components,
            Optional<BoundedCausalJournal> journal,
            int looseCellCapacity,
            int pendingRegionCapacity) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.seals = Objects.requireNonNull(seals, "seals");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.components = Objects.requireNonNull(components, "components");
        this.journal = Objects.requireNonNull(journal, "journal");
        if (looseCellCapacity < 1) {
            throw new IllegalArgumentException(
                    "loose cell capacity must be positive, got " + looseCellCapacity);
        }
        if (pendingRegionCapacity < 1) {
            throw new IllegalArgumentException(
                    "pending region capacity must be positive, got " + pendingRegionCapacity);
        }
        this.looseCellCapacity = looseCellCapacity;
        this.pendingRegionCapacity = pendingRegionCapacity;
    }

    /** The scheduler's configured algorithm name. */
    public String algorithm() {
        return scheduler.algorithm();
    }

    /** The scheduler owning derived state and publication. */
    public CompartmentTopologyScheduler scheduler() {
        return scheduler;
    }

    /** The most recent {@link #applyStructureEvents(TickStamp, int)} metrics. */
    public AtmosphereTickResult lastTickResult() {
        return lastTickResult;
    }

    /** Ships this system currently mirrors. */
    public Set<ShipKey> trackedShips() {
        return Set.copyOf(ships.keySet());
    }

    /**
     * Whether a tracked ship's derived state is live rather than released.
     *
     * <p>A suspended ship is still tracked — it keeps its durable claim on its breaches — but
     * {@link #suspend(ShipKey)} has moved those breaches back into staging, so {@link #breachCells}
     * answers empty for it. That is correct for a ship nothing is simulating and wrong for anything
     * that treats the answer as the ship's durable state: a persister that wrote it would replace a
     * real hull opening with nothing. Callers that persist must ask this first.
     *
     * @param ship the ship
     * @return true when the ship is tracked and resident; false when suspended or unknown
     */
    public boolean resident(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state != null && state.resident;
    }

    /**
     * Admit a ship and schedule its initial whole-extent mirror build.
     *
     * @param handle the incarnation
     * @param tick the admitting tick
     * @return true when the ship is now tracked; false when the scheduler refused it
     */
    public boolean register(ShipHandle handle, TickStamp tick) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(tick, "tick");
        ShipAtmosphere existing = ships.get(handle.ship());
        if (existing != null) {
            existing.handle = handle;
            // Without this the scheduler keeps the older incarnation and refuses every write with
            // EPOCH_MISMATCH, so the rebuild "completes" over a mirror nothing can write to.
            // Found by independent review.
            scheduler.rebind(handle);
            seedDoors(existing);
            enqueueWholeShip(existing, InvalidationSource.RELOAD_REVALIDATION, tick);
            return true;
        }
        if (!scheduler.register(handle)) {
            return false;
        }
        ShipAtmosphere state = new ShipAtmosphere(handle);
        ships.put(handle.ship(), state);
        seedDoors(state);
        enqueueWholeShip(state, InvalidationSource.ASSEMBLY, tick);
        return true;
    }

    /**
     * Forget a ship, releasing its mirror, its durable breaches, and its queued work.
     *
     * @param ship the ship
     */
    public void unregister(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (ships.remove(ship) != null) {
            jobOrder.remove(ship);
            scheduler.unregister(ship);
        }
    }

    /**
     * Release a ship's derived state without forgetting that it exists.
     *
     * <p>Leaving {@code ACTIVE} means the mirror and the engine are dead weight — ADR-0002 D4
     * cancels this ship's jobs — and holding the scheduler slot would let ordinary churn fill a
     * tier's admission bound with ships nobody is playing. Nothing is lost by releasing them: the
     * mirror is derived, and a reload rebuilds it from authored blocks. What is <em>not</em>
     * derived is the breach set, so it moves back into staging and is re-applied by the rebuild.
     *
     * @param ship the ship leaving the loaded set
     */
    private void suspend(ShipKey ship) {
        ShipAtmosphere state = ships.get(ship);
        if (state == null) {
            return;
        }
        state.clearQueuedWork();
        jobOrder.remove(ship);
        scheduler.unregister(ship);
        state.resident = false;
        state.breachCandidates.addAll(state.breaches);
        state.breaches.clear();
        state.breachReview.clear();
    }

    /**
     * Ships that were retired since the last {@link #acknowledgeRetired(Set)}.
     *
     * <p>A retired ship's durable breaches must be deleted from disk, and it is no longer in
     * {@link #dirtyShips()} to say so — exactly the shape {@code ShieldPersister} already follows.
     *
     * @return the retired ships
     */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retiredShips);
    }

    /**
     * Acknowledge that retired ships' durable state has been deleted.
     *
     * @param ships the ships whose files are gone
     */
    public void acknowledgeRetired(Set<ShipKey> ships) {
        retiredShips.removeAll(Objects.requireNonNull(ships, "ships"));
    }

    /**
     * The published view later phases read.
     *
     * <p>A view whose ship still has queued classification work is answered <b>dirty</b> even
     * when the engine itself has converged. The engine can only be as current as the mirror, and
     * the mirror is behind the world until the last sampled cell lands; a consumer that treated a
     * half-built initial index as solvable would flow gas through a wall it has not read yet.
     *
     * @param ship the ship
     * @return the view, or empty when the ship is not tracked
     */
    @Override
    public Optional<CompartmentPublishedView> published(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<CompartmentPublishedView> view = scheduler.published(ship);
        if (view.isEmpty() || !mirrorBehind(ship)) {
            return view;
        }
        return view.map(CompartmentTopologySystem::asDirty);
    }

    /**
     * The live mirror, for bounded diagnostics only. Consumers read {@link #published(ShipKey)}.
     *
     * @param ship the ship
     * @return the mirror, or empty when the ship is not tracked
     */
    public Optional<CompartmentGrid> grid(ShipKey ship) {
        return scheduler.grid(Objects.requireNonNull(ship, "ship"));
    }

    /** Whether derived topology for a ship is behind its mirror, or the mirror behind the world. */
    public boolean dirty(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return scheduler.dirty(ship) || mirrorBehind(ship);
    }

    private boolean mirrorBehind(ShipKey ship) {
        ShipAtmosphere state = ships.get(ship);
        return state != null && state.hasWork();
    }

    private static CompartmentPublishedView asDirty(CompartmentPublishedView view) {
        if (view.dirty()) {
            return view;
        }
        return new CompartmentPublishedView(
                view.ship(), view.topologyVersion(), view.ownershipValid(), true,
                view.compartments(), view.connections(), view.lookup());
    }

    /**
     * Cells still queued for classification on one ship: the diagnostic backlog figure.
     *
     * <p>A whole-ship rebuild whose extent has not been read yet contributes nothing here,
     * because nothing honest is known about its size until the Ship API answers; ask
     * {@link #wholeShipPending(ShipKey)} alongside it.
     *
     * @param ship the ship
     * @return queued cells, zero when the ship is clean or untracked
     */
    public long pendingCells(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? 0L : state.pendingCellCount();
    }

    /** Whether a ship has an unsized whole-ship rebuild queued. */
    public boolean wholeShipPending(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state != null && state.wholeShipPending;
    }

    /**
     * Why this ship's mirror was last marked dirty.
     *
     * @param ship the ship
     * @return the retained cause, or empty when nothing has queued work yet
     */
    public Optional<CompartmentCause> lastCause(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? Optional.empty() : Optional.ofNullable(state.lastCause);
    }

    /**
     * The durable breach cells of one ship: the only atmosphere state that is not reconstructible
     * from authored blocks.
     *
     * @param ship the ship
     * @return the breach cells, in mint order
     */
    public List<BlockCell> breachCells(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? List.of() : List.copyOf(state.breaches);
    }

    /**
     * At most {@code limit} of one ship's durable breach cells, in mint order, without copying the
     * rest of the set.
     *
     * @param ship the ship
     * @param limit the most cells to return, not negative
     * @return the first cells
     */
    public List<BlockCell> breachCells(ShipKey ship, int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("breach limit must not be negative, got " + limit);
        }
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null || limit == 0) {
            return List.of();
        }
        List<BlockCell> first = new ArrayList<>(Math.min(limit, state.breaches.size()));
        for (BlockCell cell : state.breaches) {
            if (first.size() == limit) {
                break;
            }
            first.add(cell);
        }
        return List.copyOf(first);
    }

    /**
     * How many durable breach cells one ship holds, in constant time.
     *
     * @param ship the ship
     * @return the count; zero for a ship this system does not track
     */
    public int breachCount(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        return state == null ? 0 : state.breaches.size();
    }

    /**
     * Reinstate durable breach cells after a reload, before the mirror build classifies them.
     *
     * <p>A cell is only accepted as a breach once the rebuild finds it empty: a breach whose hull
     * was repaired while the ship was unloaded is silently dropped rather than punching a hole in
     * a wall that is physically there. Cells are staged, not written, so the ordinary bounded
     * pipeline stays the only thing that mutates the mirror.
     *
     * @param ship the ship
     * @param cells the persisted breach cells
     * @return how many cells were staged
     */
    public int installBreaches(ShipKey ship, Collection<BlockCell> cells) {
        Objects.requireNonNull(cells, "cells");
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state == null) {
            return 0;
        }
        int staged = 0;
        for (BlockCell cell : cells) {
            Objects.requireNonNull(cell, "cell");
            if (state.breachCandidates.add(cell)) {
                staged++;
                // Schedule the cell as well as staging it. Staging alone is only correct while a
                // rebuild has not yet swept past the cell, which makes the method's behaviour
                // depend on the caller's position in the tick; scheduling makes it independent of
                // that. Found by independent review.
                enqueueCell(
                        state, cell, InvalidationSource.RELOAD_REVALIDATION, state.lastCauseTick());
            }
        }
        return staged;
    }

    /** Ships whose durable breach set changed since the last {@link #markClean(ShipKey)}. */
    public Set<ShipKey> dirtyShips() {
        Set<ShipKey> dirty = new LinkedHashSet<>();
        for (Map.Entry<ShipKey, ShipAtmosphere> entry : ships.entrySet()) {
            if (entry.getValue().persistDirty) {
                dirty.add(entry.getKey());
            }
        }
        return dirty;
    }

    /**
     * Acknowledge that a ship's durable breaches have been written.
     *
     * @param ship the ship
     */
    public void markClean(ShipKey ship) {
        ShipAtmosphere state = ships.get(Objects.requireNonNull(ship, "ship"));
        if (state != null) {
            state.persistDirty = false;
        }
    }

    /**
     * Move whole mirror regions to a successor ship, for a supported split or merge.
     *
     * <p>ADR-0032 D5 makes a ship split region migration: both ships re-derive from the structure
     * they are left with, and compartment ids never cross ships. The durable breaches move with
     * their cells, because a hull opening belongs to the hull it was blown in, and both ships
     * queue a whole-ship rebuild so their mirrors are re-read from the blocks each of them now
     * actually owns.
     *
     * @param source the ship losing the regions
     * @param successor the ship gaining them
     * @param regions the regions to move
     * @param tick the migrating tick
     */
    @CalledIn({TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT})
    public void migrate(
            ShipHandle source, ShipHandle successor, Iterable<RegionKey> regions, TickStamp tick) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(successor, "successor");
        Objects.requireNonNull(regions, "regions");
        Objects.requireNonNull(tick, "tick");
        ShipAtmosphere from = ships.get(source.ship());
        ShipAtmosphere to = ships.get(successor.ship());
        if (from == null || to == null) {
            throw new IllegalArgumentException(
                    "both ships must be tracked to migrate regions between them");
        }
        Set<RegionKey> moved = new LinkedHashSet<>();
        for (RegionKey region : regions) {
            moved.add(Objects.requireNonNull(region, "region"));
        }
        scheduler.migrate(source, successor, moved);
        // Everything cell-keyed moves, not just the committed breaches: a cell staged by a damage
        // commit earlier in this same P8 would otherwise reach neither ship — the source stops
        // covering it and the successor never hears about it — and would sit in the source's
        // staging set for ever. Found by independent review.
        migrateCells(from.breaches, to.breachCandidates, moved, from, true);
        migrateCells(from.breachCandidates, to.breachCandidates, moved, from, false);
        from.breachReview.removeIf(cell -> moved.contains(RegionKey.of(cell)));
        for (BlockCell cell : List.copyOf(from.doors.keySet())) {
            if (moved.contains(RegionKey.of(cell))) {
                to.doors.put(cell, from.doors.remove(cell));
            }
        }
        enqueueWholeShip(from, InvalidationSource.OWNERSHIP_MIGRATION, tick);
        enqueueWholeShip(to, InvalidationSource.OWNERSHIP_MIGRATION, tick);
    }

    /**
     * Move the cells of one staging set into the successor's staging set.
     *
     * <p>The successor stages rather than owns: a migrated breach becomes durable there only when
     * the rebuild classifies the cell and finds it empty, which is the same rule a reload follows.
     * That is also why the successor is not marked persist-dirty here — claiming it before the
     * cell lands would write a file that does not yet describe the ship.
     */
    private static void migrateCells(
            LinkedHashSet<BlockCell> fromSet,
            LinkedHashSet<BlockCell> toStaging,
            Set<RegionKey> moved,
            ShipAtmosphere from,
            boolean durable) {
        for (BlockCell cell : List.copyOf(fromSet)) {
            if (!moved.contains(RegionKey.of(cell))) {
                continue;
            }
            fromSet.remove(cell);
            toStaging.add(cell);
            if (durable) {
                from.persistDirty = true;
            }
        }
    }

    /**
     * Command a door's position through the component registry.
     *
     * <p>The registry update is the only mutation path, exactly as it is for a power breaker: the
     * committed event flows back into this listener, which writes one cell. A caller therefore
     * cannot open a door that no door block backs, and cannot reach the mirror directly. Origin
     * validation, actor authority, and the station lease belong to the calling gate; Issue #30
     * owns bulkhead control policy and automatic closing.
     *
     * @param ship the incarnation the caller believes is live
     * @param door the door component
     * @param open the commanded position
     * @param tick the committing tick
     * @return the updated record, or a named component fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> setDoor(
            ShipHandle ship, ComponentKey door, boolean open, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(tick, "tick");
        ComponentResult<ComponentRecord> lookup = components.get(door, ship.ship());
        if (!lookup.isAvailable()) {
            return lookup;
        }
        ComponentRecord record = lookup.orElseThrow();
        if (!AtmosphereTypes.isAtmosphereType(record.typeId())) {
            throw new IllegalArgumentException(door + " is not a door component");
        }
        DoorExtension extension = (DoorExtension) record.extension().orElseThrow();
        return updateDoor(record, extension.withOpen(open), tick);
    }

    /** Commit a door's authoritative position and durable control policy atomically. */
    @CalledIn(TickPhase.P8_COMMIT)
    @Override
    public ComponentResult<ComponentRecord> setDoorControl(
            ShipHandle ship,
            ComponentKey door,
            dev.voidcraft.model.component.ComponentRevision expectedRevision,
            DoorExtension next,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(door, "door");
        Objects.requireNonNull(expectedRevision, "expectedRevision");
        Objects.requireNonNull(next, "next");
        Objects.requireNonNull(tick, "tick");
        ComponentResult<ComponentRecord> lookup = components.get(door, ship.ship());
        if (!lookup.isAvailable()) {
            return lookup;
        }
        ComponentRecord record = lookup.orElseThrow();
        if (!AtmosphereTypes.isAtmosphereType(record.typeId())) {
            throw new IllegalArgumentException(door + " is not a door component");
        }
        return components.update(
                record.key(),
                record.ship(),
                expectedRevision,
                record.health(),
                record.operatingState(),
                Optional.of(next),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }

    private ComponentResult<ComponentRecord> updateDoor(
            ComponentRecord record, DoorExtension extension, TickStamp tick) {
        return components.update(
                record.key(),
                record.ship(),
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(extension),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }

    /**
     * Read every door the registry already holds for a ship.
     *
     * <p>Component events are the live path, but they are not the only path a door reaches the
     * registry by: {@code ComponentPersister.loadAll} restores a ship's components through
     * {@code restoreShip}, which indexes them <b>without publishing anything</b> (ADR-0009 D8 makes
     * drop/restore silent on purpose). A system that learned door positions from events alone would
     * therefore publish every persisted-open door as closed after a restart, for ever, until
     * somebody commanded that door again. This is the capability query {@link AtmosphereTypes}
     * declares {@code DOOR_CONTROLLABLE} for.
     */
    private void seedDoors(ShipAtmosphere state) {
        state.doors.clear();
        for (ComponentRecord record
                : components.byCapability(state.handle.ship(), AtmosphereTypes.DOOR_CONTROLLABLE)) {
            if (!AtmosphereTypes.isAtmosphereType(record.typeId())) {
                continue;
            }
            state.doors.put(record.placement().cell(), openOf(record));
        }
    }

    private static boolean openOf(ComponentRecord record) {
        return record.extension()
                .filter(DoorExtension.class::isInstance)
                .map(DoorExtension.class::cast)
                .map(DoorExtension::open)
                .orElse(false);
    }

    // ---------------------------------------------------------------- callbacks

    /** Callback path: coalesce a bounded obligation and return. Never samples a block here. */
    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Objects.requireNonNull(change, "change");
        ShipAtmosphere state = ships.get(change.ship().ship());
        if (state == null) {
            return;
        }
        if (!state.handle.epoch().equals(change.ship().epoch())) {
            // Refused as stale, as ever. A fence this crossed cannot be carried: the block is in the world.
            state.fenceCarried = false;
            return;
        }
        InvalidationSource source = change.plan().isPresent()
                ? InvalidationSource.COMMITTED_BLOCK_MUTATION
                : InvalidationSource.AUTHORED_BLOCK_EDIT;
        enqueueRegion(state, change.region(), source, change.tick());
    }

    /**
     * A committed damage plan. Its block half was applied without a structure event, so this is
     * where atmosphere learns the cells changed, and the only place a breach is minted.
     */
    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        ShipAtmosphere state = ships.get(plan.ship().ship());
        if (state == null) {
            return;
        }
        if (!state.handle.epoch().equals(plan.ship().epoch())) {
            state.fenceCarried = false;
            return;
        }
        CompartmentGrid mirror = scheduler.grid(plan.ship().ship()).orElse(null);
        // The mirror can only rule a cell out when it has actually read that cell. While a ship's
        // index is still building, an unstored region answers AIR for a cell nobody has looked at,
        // and trusting that would silently decline to breach a ship shot mid-build. So the gate is
        // "the mirror positively knows this cell was already conducting", and everything else is
        // staged; a staged cell that turns out to open nothing dissolves at the next publish.
        boolean mirrorIsCurrent = mirror != null && !state.hasWork();
        for (BlockMutation mutation : plan.mutations()) {
            if (!(mutation instanceof BlockMutation.RemoveBlock removed)) {
                continue;
            }
            if (!mirrorIsCurrent || mirror.substanceAt(removed.cell()).sealsGas()) {
                state.breachCandidates.add(removed.cell());
            }
        }
        // A plan names the exact cells it dirtied, so schedule those rather than the box around
        // them: a blast's eight scattered cells have a bounding region most of which the plan did
        // not touch, and re-reading it would make a damage burst cost several times the ship.
        // Beyond the loose-cell capacity this degrades to the plan's region, and beyond that to a
        // whole-ship rebuild, both bounded.
        List<BlockCell> dirty = plan.dirtyCells();
        if (dirty.isEmpty()) {
            return;
        }
        if (dirty.size() <= looseCellCapacity) {
            for (BlockCell cell : dirty) {
                enqueueCell(state, cell, InvalidationSource.COMMITTED_BLOCK_MUTATION, tick);
            }
            return;
        }
        plan.dirtyRegion().ifPresent(region -> enqueueRegion(
                state, region, InvalidationSource.COMMITTED_BLOCK_MUTATION, tick));
    }

    /** Door components are the only component state compartment topology reads. */
    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            // The only event whose two halves belong to two different ships. Handling just the
            // one `event.ship()` names would leave the losing ship holding a door its registry no
            // longer has — a phantom aperture backed by no component at all, which is precisely
            // what routing every door through the registry is supposed to make impossible.
            // Found by independent review.
            ShipAtmosphere from = ships.get(transferred.before().ship());
            if (from != null) {
                observeDoor(from, transferred.before(), false, event.tick());
            }
            ShipAtmosphere to = ships.get(transferred.after().ship());
            if (to != null) {
                observeDoor(to, transferred.after(), true, event.tick());
            }
            return;
        }
        ShipAtmosphere state = ships.get(event.ship());
        if (state == null) {
            return;
        }
        if (event instanceof ComponentEvent.Registered registered) {
            observeDoor(state, registered.record(), true, event.tick());
        } else if (event instanceof ComponentEvent.Updated updated) {
            // A relocation moves the cell the door occupies, so the old cell has to stop being a
            // door before the new one starts.
            observeDoor(state, updated.before(), false, event.tick());
            observeDoor(state, updated.after(), true, event.tick());
        } else if (event instanceof ComponentEvent.Removed removed) {
            observeDoor(state, removed.record(), false, event.tick());
        }
    }

    /** Lifecycle drives admission, ownership validity, epoch rebuilds, and retirement. */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        ShipAtmosphere state = ships.get(ship);
        if (transition.to() == ShipLifecycleState.RETIRED) {
            if (ships.containsKey(ship)) {
                retiredShips.add(ship);
            }
            unregister(ship);
            return;
        }
        if (transition.to() == ShipLifecycleState.DISCOVERED) {
            // A reload re-derives everything from authored blocks under a fresh incarnation.
            if (state != null) {
                rebuildForNewIncarnation(state, transition);
            } else {
                register(transition.after(), transition.tick());
            }
            return;
        }
        if (state == null) {
            // A ship the scheduler refused at admission gets another chance every time the
            // lifecycle says it is live again, rather than staying invisible for the server's
            // lifetime. Found by independent review.
            if (transition.to() == ShipLifecycleState.ACTIVE) {
                register(transition.after(), transition.tick());
            }
            return;
        }
        if (!state.resident) {
            if (transition.to() == ShipLifecycleState.ACTIVE) {
                rebuildForNewIncarnation(state, transition);
            } else {
                state.handle = transition.after();
            }
            return;
        }
        if (transition.runsLifecycleFence()) {
            // A transfer's fence (a warp move, a planet crossing) moves her with every block where it was in her own
            // frame; what the mirror holds is still hers, and only the queued work the fence drops must be done again
            // (the Cosco hang, 2026-12-29: 1.18 million cells queued again on each of a warp's three moves).
            state.fenceCarried = transition.reason() == LifecycleReason.DIMENSION_CHANGED && !state.hasWork();
            state.clearQueuedWork();
        }
        if (transition.to() != ShipLifecycleState.ACTIVE
                && transition.to() != ShipLifecycleState.RECONCILING) {
            // QUIESCING, SUSPENDED, MISSING: ADR-0002 D4 cancels this ship's jobs, so the mirror
            // and the scheduler slot go with them and `published` answers empty rather than a
            // confident view of a ship nobody is simulating.
            state.handle = transition.after();
            suspend(ship);
            return;
        }
        state.handle = transition.after();
        scheduler.rebind(transition.after());
        if (transition.to() == ShipLifecycleState.RECONCILING) {
            scheduler.markOwnershipInvalid(state.handle);
            state.ownershipValid = false;
            return;
        }
        if (!state.ownershipValid && transition.to() == ShipLifecycleState.ACTIVE) {
            scheduler.markOwnershipValid(state.handle);
            state.ownershipValid = true;
            if (!state.fenceCarried) {
                enqueueWholeShip(state, InvalidationSource.OWNERSHIP_MIGRATION, transition.tick());
            }
            state.fenceCarried = false;
        }
    }

    // ---------------------------------------------------------------- tick phases

    /**
     * P2: spend a cell budget classifying queued cells and regions into the mirrors.
     *
     * <p>Jobs whose region is not resident stay exactly where they are; the cursor only advances
     * after a successful sample batch, so a chunk that unloads mid-job cannot skip cells.
     *
     * @param tick the applying tick
     * @param cellBudget the most authoritative block samples to read this call, positive
     * @return per-call metrics
     */
    @CalledIn({TickPhase.P2_APPLY_STRUCTURE_EVENTS, TickPhase.P8_COMMIT})
    public AtmosphereTickResult applyStructureEvents(TickStamp tick, int cellBudget) {
        Objects.requireNonNull(tick, "tick");
        if (cellBudget < 1) {
            throw new IllegalArgumentException("cell budget must be positive, got " + cellBudget);
        }
        Metrics metrics = new Metrics();
        int attemptsWithoutProgress = 0;
        while (metrics.sampled < cellBudget && !jobOrder.isEmpty()) {
            ShipKey ship = jobOrder.peekFirst();
            ShipAtmosphere state = ships.get(ship);
            if (state == null || !state.hasWork()) {
                jobOrder.pollFirst();
                continue;
            }
            boolean progressed = advance(state, cellBudget - metrics.sampled, metrics);
            if (!progressed) {
                metrics.deferred++;
                rotate();
                if (++attemptsWithoutProgress >= jobOrder.size()) {
                    break;
                }
                continue;
            }
            attemptsWithoutProgress = 0;
            if (!state.hasWork()) {
                jobOrder.remove(ship);
                metrics.completed++;
            } else {
                rotate();
            }
        }
        lastTickResult = metrics.toResult(jobOrder.size(), countDegraded());
        return lastTickResult;
    }

    /**
     * P4: publish completed topology jobs and schedule dirty work, then review minted breaches
     * against what actually published.
     *
     * @return the scheduler's per-call metrics
     */
    @CalledIn(TickPhase.P4_PUBLISH_TOPOLOGY)
    public CompartmentTickResult pumpTopology() {
        CompartmentTickResult result = scheduler.pumpP4(null);
        reviewBreaches();
        return result;
    }

    // ---------------------------------------------------------------- internals

    private void rotate() {
        ShipKey head = jobOrder.pollFirst();
        if (head != null) {
            jobOrder.addLast(head);
        }
    }

    private int countDegraded() {
        int degraded = 0;
        for (ShipAtmosphere state : ships.values()) {
            if (state.wholeShipPending) {
                degraded++;
            }
        }
        return degraded;
    }

    /**
     * Classify one batch for a ship.
     *
     * @return false when nothing could be read and the job must be retried later
     */
    private boolean advance(ShipAtmosphere state, int remainingBudget, Metrics metrics) {
        if (!state.loose.isEmpty()) {
            return advanceLoose(state, remainingBudget, metrics);
        }
        return advanceRegion(state, remainingBudget, metrics);
    }

    private boolean advanceLoose(ShipAtmosphere state, int remainingBudget, Metrics metrics) {
        int batch = Math.min(remainingBudget, state.loose.size());
        List<BlockCell> cells = new ArrayList<>(batch);
        for (BlockCell cell : state.loose) {
            if (cells.size() >= batch) {
                break;
            }
            cells.add(cell);
        }
        CompartmentGrid mirror = scheduler.grid(state.handle.ship()).orElse(null);
        boolean read = false;
        for (BlockCell cell : cells) {
            ShipResult<BlockSample> sampled = blocks.sample(state.handle, cell);
            if (!sampled.isAvailable()) {
                continue;
            }
            read = true;
            state.loose.remove(cell);
            metrics.sampled++;
            classify(state, mirror, sampled.orElseThrow(), metrics);
        }
        return read;
    }

    private boolean advanceRegion(ShipAtmosphere state, int remainingBudget, Metrics metrics) {
        if (!state.initialized && !initialize(state)) {
            return false;
        }
        if (blocks.supportsSectionReads()) {
            return advanceRegionBySection(state, remainingBudget, metrics);
        }
        BlockRegion work = state.region;
        int zRemaining = work.max().z() - state.nextZ + 1;
        int batch = (int) Math.min(
                Math.min((long) remainingBudget, blocks.maxSampleRegionCells()), (long) zRemaining);
        if (batch < 1) {
            state.finishRegion();
            return true;
        }
        BlockCell start = new BlockCell(state.nextX, state.nextY, state.nextZ);
        BlockCell end = new BlockCell(state.nextX, state.nextY, state.nextZ + batch - 1);
        ShipResult<List<BlockSample>> sampled =
                blocks.sampleRegion(state.handle, BlockRegion.between(start, end));
        if (!sampled.isAvailable()) {
            return false;
        }
        List<BlockSample> samples = sampled.orElseThrow();
        if (samples.size() != batch) {
            // The port promises one sample per cell. A short answer would silently skip cells with
            // no fault to retry on, which is the same failure shape as advancing past a deferred
            // batch, so treat it as a deferral rather than trusting the count.
            return false;
        }
        CompartmentGrid mirror = scheduler.grid(state.handle.ship()).orElse(null);
        for (BlockSample sample : samples) {
            classify(state, mirror, sample, metrics);
        }
        metrics.sampled += samples.size();
        if (state.advance(batch)) {
            state.finishRegion();
        }
        return true;
    }

    /**
     * Advances a region walk along z-runs read from whole sections, in exactly the per-cell walk's
     * order (Issue #270).
     *
     * <p>A run is skipped outright — one budget unit — when its section is empty, the mirror stores
     * nothing there, and the ship carries no breach identity that an air cell could resolve to: each
     * cell of it would classify as air over air, which writes nothing. Every other cell is classified
     * exactly as the per-cell walk classifies it, at one unit each.
     *
     * @return false when the first section needed could not be read
     */
    private boolean advanceRegionBySection(ShipAtmosphere state, int remainingBudget, Metrics metrics) {
        BlockRegion work = state.region;
        boolean noBreaches = state.breaches.isEmpty() && state.breachCandidates.isEmpty();
        boolean progressed = false;
        int spent = 0;
        long skippingRow = Long.MIN_VALUE;
        while (spent < remainingBudget) {
            int x = state.nextX;
            int y = state.nextY;
            int z = state.nextZ;
            BlockSection section = state.cachedSection(x, y, z);
            if (section == null) {
                ShipResult<BlockSection> read = blocks.readSection(state.handle, Math.floorDiv(x, BlockSection.EDGE),
                        Math.floorDiv(y, BlockSection.EDGE), Math.floorDiv(z, BlockSection.EDGE));
                if (!read.isAvailable()) {
                    break;
                }
                section = read.orElseThrow();
                state.cacheSection(x, section);
            }
            int runEnd = Math.min(work.max().z(), section.min().z() + BlockSection.EDGE - 1);
            int run = runEnd - z + 1;
            CompartmentGrid mirror = scheduler.grid(state.handle.ship()).orElse(null);
            boolean skip = section.isEmpty() && noBreaches && (mirror == null
                    || (!mirror.stored(RegionKey.of(new BlockCell(x, y, z)))
                    && !mirror.stored(RegionKey.of(new BlockCell(x, y, runEnd)))));
            if (skip) {
                // A row of consecutive skippable runs costs one unit however many sections it crosses.
                long row = ((long) x << 32) ^ (y & 0xffffffffL);
                if (row != skippingRow) {
                    spent++;
                    metrics.sampled++;
                    skippingRow = row;
                }
            } else {
                skippingRow = Long.MIN_VALUE;
                int dx = x - section.min().x();
                int dy = y - section.min().y();
                for (int cz = z; cz <= runEnd; cz++) {
                    classify(state, mirror, section.sample(dx, dy, cz - section.min().z()), metrics);
                }
                spent += run;
                metrics.sampled += run;
            }
            progressed = true;
            if (state.advance(run)) {
                state.finishRegion();
                break;
            }
        }
        return progressed;
    }

    private boolean initialize(ShipAtmosphere state) {
        if (state.wholeShipPending) {
            ShipResult<BlockRegion> extent = blocks.extentOf(state.handle);
            if (!extent.isAvailable()) {
                return false;
            }
            state.beginRegion(rebuildRegion(state, extent.orElseThrow()));
            return true;
        }
        BlockRegion work = state.takePendingRegion();
        if (work == null) {
            return false;
        }
        state.beginRegion(work);
        return true;
    }

    /**
     * The region a whole-ship rebuild walks: the ship's extent, plus whatever the mirror still
     * holds outside it.
     *
     * <p>An extent shrinks — mining a hull face moves the ship's own bound inward — and a cell the
     * new extent excludes is not automatically gone from the mirror. Walking the extent alone
     * would leave those cells behind as phantom walls the topology then reports as sealing a room
     * that is open to space, and the lifecycle fence makes that easy to reach: it clears queued
     * work on the way out of ACTIVE, so the edits that shrank the ship are gone by the time the
     * rebuild runs. Extending the walk to the mirror's own stored box is bounded by the memory the
     * ship already occupies, not by the world. Found by independent review.
     *
     * @param state the ship
     * @param extent the ship's current block extent
     * @return the region to walk
     */
    private BlockRegion rebuildRegion(ShipAtmosphere state, BlockRegion extent) {
        Optional<RegionBounds> stored = scheduler.grid(state.handle.ship())
                .flatMap(CompartmentGrid::bounds);
        if (stored.isEmpty()) {
            return extent;
        }
        RegionBounds bounds = stored.orElseThrow();
        BlockCell min = new BlockCell(
                Math.min(extent.min().x(), bounds.minX() * RegionKey.SIZE),
                Math.min(extent.min().y(), bounds.minY() * RegionKey.SIZE),
                Math.min(extent.min().z(), bounds.minZ() * RegionKey.SIZE));
        BlockCell max = new BlockCell(
                Math.max(extent.max().x(), bounds.maxX() * RegionKey.SIZE + RegionKey.SIZE - 1),
                Math.max(extent.max().y(), bounds.maxY() * RegionKey.SIZE + RegionKey.SIZE - 1),
                Math.max(extent.max().z(), bounds.maxZ() * RegionKey.SIZE + RegionKey.SIZE - 1));
        return BlockRegion.between(min, max);
    }

    /**
     * Turn one authoritative block observation into at most one mirror write.
     *
     * <p>Nothing is recorded until the write is committed. Breach identity, the persistence dirty
     * flag, and the metrics all follow the mirror rather than leading it, so a refused write — a
     * superseded epoch, an unloaded ship — cannot leave the durable set claiming a cell the mirror
     * never took.
     */
    private void classify(
            ShipAtmosphere state, CompartmentGrid mirror, BlockSample sample, Metrics metrics) {
        BlockCell cell = sample.cell();
        CellState base = seals.classify(sample);
        CellState resolved = base;
        boolean breachHere = false;
        if (base.substance() == CellSubstance.DOOR_CLOSED
                && Boolean.TRUE.equals(state.doors.get(cell))) {
            resolved = new CellState(CellSubstance.DOOR_OPEN, base.bulkhead());
        } else if (base.substance() == CellSubstance.AIR) {
            breachHere = state.breaches.contains(cell) || state.breachCandidates.contains(cell);
            if (breachHere) {
                resolved = CellState.BREACH;
            }
        }
        if (!applyWrite(state, mirror, cell, resolved, metrics)) {
            return;
        }
        if (base.substance() == CellSubstance.AIR) {
            if (breachHere) {
                state.breachCandidates.remove(cell);
                if (state.breaches.add(cell)) {
                    state.persistDirty = true;
                    metrics.minted++;
                }
                state.breachReview.add(cell);
                breachReviewShips.add(state.handle.ship());
            }
            return;
        }
        if (seals.retainsBreach(sample.type())
                && (state.breaches.contains(cell) || state.breachCandidates.contains(cell))) {
            // ADR-0148: an emergency breach field holds the hole shut. The cell seals like plating while
            // the field stands, but it is still a breach: when the field drops it vents again.
            if (state.breachCandidates.remove(cell) && state.breaches.add(cell)) {
                state.persistDirty = true;
                metrics.minted++;
            }
            return;
        }
        // A solid, a door, or a vent is physically there again: any breach identity the cell
        // carried is repaired, and a staged candidate never becomes one.
        state.breachCandidates.remove(cell);
        if (state.breaches.remove(cell)) {
            state.persistDirty = true;
            state.breachReview.remove(cell);
            metrics.healed++;
        }
    }

    /**
     * Apply one classification.
     *
     * @return true when the mirror now holds {@code resolved}, whether this call wrote it or it
     *     already did; false when the write was refused
     */
    private boolean applyWrite(
            ShipAtmosphere state,
            CompartmentGrid mirror,
            BlockCell cell,
            CellState resolved,
            Metrics metrics) {
        if (mirror != null && mirror.stateAt(cell).equals(resolved)) {
            return true;
        }
        Optional<CompartmentTopologyFault> fault =
                scheduler.apply(state.handle, new CellWrite(cell, resolved));
        if (fault.isPresent()) {
            return false;
        }
        metrics.writes++;
        // A write beside a breach can strand it: re-examine those clusters at the next publish.
        for (int[] face : FACES) {
            BlockCell neighbour = cell.offset(face[0], face[1], face[2]);
            if (state.breaches.contains(neighbour)) {
                state.breachReview.add(neighbour);
                breachReviewShips.add(state.handle.ship());
            }
        }
        return true;
    }

    private void observeDoor(
            ShipAtmosphere state, ComponentRecord record, boolean live, TickStamp tick) {
        if (!AtmosphereTypes.isAtmosphereType(record.typeId())) {
            return;
        }
        BlockCell cell = record.placement().cell();
        boolean changed;
        if (!live) {
            changed = state.doors.remove(cell) != null;
        } else {
            boolean open = openOf(record);
            changed = !Boolean.valueOf(open).equals(state.doors.put(cell, open));
        }
        if (changed) {
            enqueueCell(state, cell, InvalidationSource.COMPONENT_TRANSITION, tick);
        }
    }

    /**
     * A minted breach only earns its identity if the published topology uses it. A cluster with
     * fewer than two sides conducts between nothing, so it dissolves back into air.
     */
    private void reviewBreaches() {
        if (breachReviewShips.isEmpty()) {
            return;
        }
        for (ShipKey ship : List.copyOf(breachReviewShips)) {
            ShipAtmosphere state = ships.get(ship);
            if (state == null) {
                breachReviewShips.remove(ship);
                continue;
            }
            if (state.breachReview.isEmpty()) {
                breachReviewShips.remove(ship);
                continue;
            }
            if (!state.ownershipValid || scheduler.dirty(state.handle.ship())) {
                continue;
            }
            // The engine converges on whatever the mirror holds, and the mirror is behind the
            // world until the last queued cell is classified. Reviewing a breach against a hull
            // nobody has read yet dissolves every one of them — including the durable set a reload
            // just staged, which then persists as an empty file. Found by independent review.
            if (state.hasWork()) {
                continue;
            }
            CompartmentPublishedView view = scheduler.published(state.handle.ship()).orElse(null);
            CompartmentGrid mirror = scheduler.grid(state.handle.ship()).orElse(null);
            if (view == null || mirror == null || view.dirty() || !view.ownershipValid()) {
                continue;
            }
            List<BlockCell> review = List.copyOf(state.breachReview);
            state.breachReview.clear();
            Set<BlockCell> dissolved = new LinkedHashSet<>();
            Set<BlockCell> examined = new LinkedHashSet<>();
            for (BlockCell seed : review) {
                if (examined.contains(seed) || !state.breaches.contains(seed)) {
                    continue;
                }
                if (mirror.substanceAt(seed) != CellSubstance.BREACH) {
                    // A breach a field holds shut (ADR-0148) is mirrored solid: it conducts nothing
                    // while sealed, and must not be dissolved to air for that.
                    continue;
                }
                List<BlockCell> cluster = clusterOf(mirror, seed);
                examined.addAll(cluster);
                if (!conducts(mirror, view, cluster)) {
                    dissolved.addAll(cluster);
                }
            }
            for (BlockCell cell : dissolved) {
                if (state.breaches.remove(cell)) {
                    state.persistDirty = true;
                }
                scheduler.apply(state.handle, new CellWrite(cell, CellState.AIR));
            }
        }
    }

    private static List<BlockCell> clusterOf(CompartmentGrid mirror, BlockCell seed) {
        List<BlockCell> cluster = new ArrayList<>();
        Set<BlockCell> seen = new LinkedHashSet<>();
        Deque<BlockCell> walk = new ArrayDeque<>();
        walk.add(seed);
        seen.add(seed);
        while (!walk.isEmpty()) {
            BlockCell cell = walk.poll();
            cluster.add(cell);
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (mirror.substanceAt(next) == CellSubstance.BREACH && seen.add(next)) {
                    walk.add(next);
                }
            }
        }
        return cluster;
    }

    private static boolean conducts(
            CompartmentGrid mirror, CompartmentPublishedView view, List<BlockCell> cluster) {
        Set<CompartmentId> endpoints = new LinkedHashSet<>();
        boolean vacuum = false;
        for (BlockCell cell : cluster) {
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (mirror.substanceAt(next) != CellSubstance.AIR) {
                    continue;
                }
                Optional<CompartmentId> compartment = view.lookup().compartmentAt(next);
                if (compartment.isPresent()) {
                    endpoints.add(compartment.orElseThrow());
                } else {
                    vacuum = true;
                }
            }
        }
        return endpoints.size() + (vacuum ? 1 : 0) >= 2;
    }

    private void rebuildForNewIncarnation(
            ShipAtmosphere state, ShipLifecycleTransition transition) {
        state.clearQueuedWork();
        state.handle = transition.after();
        scheduler.unregister(transition.after().ship());
        if (!scheduler.register(transition.after())) {
            // The unregister above always frees this ship's own slot, so a refusal here would mean
            // the scheduler's bound moved underneath us. Keep the ship tracked and unresident
            // rather than dropping it with its durable breaches.
            state.resident = false;
            return;
        }
        state.resident = true;
        state.ownershipValid = true;
        // Doors are read back from the registry, not remembered: a reload restores components
        // silently, so nothing would re-publish the positions this map used to hold.
        seedDoors(state);
        // Derived membership is never persisted: the durable breach cells are re-staged and the
        // mirror is rebuilt from authored blocks through the same bounded pipeline.
        state.breachCandidates.addAll(state.breaches);
        state.breaches.clear();
        enqueueWholeShip(state, InvalidationSource.RELOAD_REVALIDATION, transition.tick());
    }

    private void enqueueWholeShip(
            ShipAtmosphere state, InvalidationSource source, TickStamp tick) {
        // A block changed: sections the region walk has cached may no longer be what the ship holds,
        // and the walk may yet reach the changed cell (covers). Read them live again from here on.
        state.clearSlab();
        state.collapseToWholeShip();
        record(state, Optional.empty(), source, tick);
        queue(state.handle.ship());
    }

    private void enqueueRegion(
            ShipAtmosphere state, BlockRegion region, InvalidationSource source, TickStamp tick) {
        // A block changed: sections the region walk has cached may no longer be what the ship holds,
        // and the walk may yet reach the changed cell (covers). Read them live again from here on.
        state.clearSlab();
        if (state.wholeShipPending) {
            record(state, Optional.empty(), InvalidationSource.COALESCED, tick);
            queue(state.handle.ship());
            return;
        }
        boolean coalesced = state.mergeRegion(region, pendingRegionCapacity);
        record(
                state,
                Optional.of(region),
                coalesced ? InvalidationSource.COALESCED : source,
                tick);
        queue(state.handle.ship());
    }

    private void enqueueCell(
            ShipAtmosphere state, BlockCell cell, InvalidationSource source, TickStamp tick) {
        // A block changed: sections the region walk has cached may no longer be what the ship holds,
        // and the walk may yet reach the changed cell (covers). Read them live again from here on.
        state.clearSlab();
        if (state.wholeShipPending || state.covers(cell)) {
            // Queued work is already going to visit the cell; nothing more to schedule.
            record(state, Optional.of(BlockRegion.of(cell)), source, tick);
            queue(state.handle.ship());
            return;
        }
        state.loose.add(cell);
        if (state.loose.size() > looseCellCapacity) {
            state.collapseToWholeShip();
            record(state, Optional.empty(), InvalidationSource.COALESCED, tick);
        } else {
            record(state, Optional.of(BlockRegion.of(cell)), source, tick);
        }
        queue(state.handle.ship());
    }

    private void queue(ShipKey ship) {
        if (!jobOrder.contains(ship)) {
            jobOrder.addLast(ship);
        }
    }

    private void record(
            ShipAtmosphere state,
            Optional<BlockRegion> region,
            InvalidationSource source,
            TickStamp tick) {
        long causeCount = state.lastCause == null ? 1L : state.lastCause.causeCount() + 1L;
        state.lastCause = new CompartmentCause(source, region, tick, causeCount);
        journal.ifPresent(entries -> entries.append(new BoundedCausalJournal.Draft(
                state.handle.ship(),
                tick,
                CausalKind.STRUCTURE_OBSERVED,
                source.name(),
                InvalidationTopic.ATMOSPHERE_TOPOLOGY,
                region,
                Optional.empty(),
                0L,
                causeCount,
                new CausalOutcome.Invalidation(source, TOPICS, causeCount),
                DIAGNOSTIC_CONSUMERS,
                CausalSeverity.INFO)));
    }

    /** Mutable per-call counters, kept out of the metrics record so it can stay immutable. */
    private static final class Metrics {
        private int sampled;
        private int writes;
        private int minted;
        private int healed;
        private int completed;
        private int deferred;

        private AtmosphereTickResult toResult(int pending, int degraded) {
            return new AtmosphereTickResult(
                    sampled, writes, minted, healed, completed, deferred, pending, degraded);
        }
    }

    private static final class ShipAtmosphere {
        private ShipHandle handle;
        private final LinkedHashSet<BlockCell> loose = new LinkedHashSet<>();
        private final LinkedHashSet<BlockCell> breaches = new LinkedHashSet<>();
        private final LinkedHashSet<BlockCell> breachCandidates = new LinkedHashSet<>();
        private final LinkedHashSet<BlockCell> breachReview = new LinkedHashSet<>();
        private final Map<BlockCell, Boolean> doors = new LinkedHashMap<>();
        private final List<BlockRegion> pendingRegions = new ArrayList<>();
        private BlockRegion region;
        private boolean wholeShipPending;
        private boolean initialized;
        private boolean ownershipValid = true;
        /** Whether the fence she is under dropped nothing and was a transfer's, so her mirror is carried over it. */
        private boolean fenceCarried;
        private boolean persistDirty;
        private boolean resident = true;
        private int nextX;
        private int nextY;
        private int nextZ;
        private int slabSectionX = Integer.MIN_VALUE;
        private final Map<Long, BlockSection> slab = new java.util.HashMap<>();
        private CompartmentCause lastCause;

        /** The section holding a cell, when the current x slab has already read it. */
        private BlockSection cachedSection(int x, int y, int z) {
            if (Math.floorDiv(x, BlockSection.EDGE) != slabSectionX) {
                return null;
            }
            return slab.get(slabKey(y, z));
        }

        private void cacheSection(int x, BlockSection section) {
            int sectionX = Math.floorDiv(x, BlockSection.EDGE);
            if (sectionX != slabSectionX) {
                slab.clear();
                slabSectionX = sectionX;
            }
            slab.put(slabKey(section.min().y(), section.min().z()), section);
        }

        private static long slabKey(int y, int z) {
            return ((long) Math.floorDiv(y, BlockSection.EDGE) << 32)
                    ^ (Math.floorDiv(z, BlockSection.EDGE) & 0xffffffffL);
        }

        private void clearSlab() {
            slab.clear();
            slabSectionX = Integer.MIN_VALUE;
        }

        /** The tick the last obligation was recorded at; zero before anything queued work. */
        private TickStamp lastCauseTick() {
            return lastCause == null ? new TickStamp(0L) : lastCause.tick();
        }

        private ShipAtmosphere(ShipHandle handle) {
            this.handle = handle;
        }

        private boolean hasWork() {
            return !loose.isEmpty() || !pendingRegions.isEmpty() || wholeShipPending || initialized;
        }

        /** Whether queued work already covers a cell, so scheduling it again would be waste. */
        private boolean covers(BlockCell cell) {
            if (initialized && region != null && region.contains(cell)) {
                return true;
            }
            for (BlockRegion pending : pendingRegions) {
                if (pending.contains(cell)) {
                    return true;
                }
            }
            return loose.contains(cell);
        }

        private long pendingCellCount() {
            long cells = loose.size();
            if (initialized && region != null) {
                cells += remainingRegionCells();
            }
            for (BlockRegion pending : pendingRegions) {
                cells += pending.cellCount();
            }
            return cells;
        }

        private long remainingRegionCells() {
            long spanZ = region.max().z() - region.min().z() + 1L;
            long spanY = region.max().y() - region.min().y() + 1L;
            long rowsLeftInPlane = region.max().y() - nextY;
            long planesLeft = region.max().x() - nextX;
            return (region.max().z() - nextZ + 1L)
                    + rowsLeftInPlane * spanZ
                    + planesLeft * spanY * spanZ;
        }

        /**
         * Queue one more dirty region, keeping distinct regions distinct.
         *
         * <p>A region already walking cannot change shape under its own cursor, so a new region is
         * always pending work that starts once the current pass finishes.
         *
         * @param next the dirtied region
         * @param capacity distinct regions to retain before unioning them all into one box
         * @return true when the queue degraded to a single union box
         */
        private boolean mergeRegion(BlockRegion next, int capacity) {
            for (BlockRegion pending : pendingRegions) {
                if (contains(pending, next)) {
                    return false;
                }
            }
            pendingRegions.removeIf(pending -> contains(next, pending));
            pendingRegions.add(next);
            if (pendingRegions.size() <= capacity) {
                return false;
            }
            BlockRegion all = pendingRegions.get(0);
            for (int i = 1; i < pendingRegions.size(); i++) {
                all = union(all, pendingRegions.get(i));
            }
            pendingRegions.clear();
            pendingRegions.add(all);
            return true;
        }

        private static boolean contains(BlockRegion outer, BlockRegion inner) {
            return outer.contains(inner.min()) && outer.contains(inner.max());
        }

        /**
         * Escalate to a whole-ship rebuild without discarding what is already queued.
         *
         * <p>The rebuild is bounded by the ship's <em>current</em> extent, and an extent can
         * shrink — a mined hull face leaves cells outside the new bound. Clearing the queue on the
         * assumption the rebuild covers it strands those cells as phantom walls the topology then
         * reports as sealed. Both retained shapes are already bounded: the loose list by its
         * capacity, the pending region by being one box.
         */
        private void collapseToWholeShip() {
            wholeShipPending = true;
            initialized = false;
            region = null;
        }

        private BlockRegion takePendingRegion() {
            return pendingRegions.isEmpty() ? null : pendingRegions.remove(0);
        }

        private void beginRegion(BlockRegion work) {
            clearSlab();
            region = work;
            wholeShipPending = false;
            nextX = work.min().x();
            nextY = work.min().y();
            nextZ = work.min().z();
            initialized = true;
        }

        /** Advances along z, then y, then x; true when the inclusive region is complete. */
        private boolean advance(int cells) {
            nextZ += cells;
            if (nextZ <= region.max().z()) {
                return false;
            }
            nextZ = region.min().z();
            nextY++;
            if (nextY <= region.max().y()) {
                return false;
            }
            nextY = region.min().y();
            nextX++;
            return nextX > region.max().x();
        }

        private void finishRegion() {
            initialized = false;
            region = null;
        }

        private void clearQueuedWork() {
            loose.clear();
            pendingRegions.clear();
            region = null;
            wholeShipPending = false;
            initialized = false;
        }

        private static BlockRegion union(BlockRegion a, BlockRegion b) {
            return BlockRegion.between(
                    new BlockCell(
                            Math.min(a.min().x(), b.min().x()),
                            Math.min(a.min().y(), b.min().y()),
                            Math.min(a.min().z(), b.min().z())),
                    new BlockCell(
                            Math.max(a.max().x(), b.max().x()),
                            Math.max(a.max().y(), b.max().y()),
                            Math.max(a.max().z(), b.max().z())));
        }
    }
}
