package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * The parts every compartment algorithm shares: edit routing, connector clusters, publication,
 * and the fingerprint. Subclasses own only the air partition.
 *
 * <p>The routing is where the door-cycle rule lives: an edit that changes membership schedules
 * partition work, an edit that touches a connector schedules cluster work, and a door toggle
 * schedules cluster work alone — so cycling a door costs no partition visits, which a test pins.
 * An edit that moves the stored-region box schedules a full rebuild instead; identity continuity
 * still applies through the overlap votes, but bounded incremental repair across a moving
 * exterior boundary is future work the decision record calls out.
 *
 * <p>Publication is incremental too: connection records, aggregates, and the frozen lookup
 * tables persist between publishes, and a commit re-derives only the connections whose regions
 * changed and the compartments whose figures moved. The work is charged to the same visit
 * counter as the partition, so the comparison between algorithms includes what publishing costs.
 * Pumps honour their budget at unit granularity — one region scan, one connector-repair batch,
 * one partition unit — so a call may overshoot by at most the unit it finishes.
 */
abstract class AbstractCompartmentEngine implements CompartmentEngine {

    /** Neighbour faces in +x, -x, +y, -y, +z, -z order, shared by every walk. */
    static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /** {@code labelOf} answer for a cell that is not a member of anything. */
    static final long NONE = 0L;

    /** {@code labelOf} answer for exterior air. */
    static final long EXTERIOR = -1L;

    protected CompartmentGrid grid;
    private boolean ownershipValid = true;
    private int visits;
    private final ClusterIndex clusterIndex = new ClusterIndex();
    private final LinkedHashSet<BlockCell> clusterDirty = new LinkedHashSet<>();
    private final ArrayDeque<RegionKey> connectorScan = new ArrayDeque<>();
    private final LinkedHashSet<ConnectionId> dirtyConnections = new LinkedHashSet<>();
    private final LinkedHashSet<CompartmentId> dirtyCompartments = new LinkedHashSet<>();
    private final LinkedHashSet<CompartmentId> retiredCompartments = new LinkedHashSet<>();
    private final LinkedHashSet<CompartmentId> breachDirty = new LinkedHashSet<>();
    private final Map<ConnectionId, CompartmentConnection> publishedConnections =
            new LinkedHashMap<>();
    private final Map<CompartmentId, int[]> publishedFigures = new LinkedHashMap<>();
    private final Map<CompartmentId, BlockCell> publishedAnchors = new LinkedHashMap<>();
    private final Map<CompartmentId, CompartmentAggregates> publishedAggregates =
            new LinkedHashMap<>();
    private final Map<CompartmentId, Integer> breachSources = new LinkedHashMap<>();
    private boolean viewDirty;
    private RegionBounds observedBounds;
    private CompartmentPublishedView committed;
    private CompartmentChecksum cachedChecksum;

    @Override
    public final void attach(CompartmentGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
        clusterIndex.clear();
        clusterDirty.clear();
        connectorScan.clear();
        connectorScan.addAll(grid.regions().keySet());
        dirtyConnections.clear();
        dirtyCompartments.clear();
        retiredCompartments.clear();
        breachDirty.clear();
        publishedConnections.clear();
        publishedFigures.clear();
        publishedAnchors.clear();
        publishedAggregates.clear();
        breachSources.clear();
        viewDirty = true;
        observedBounds = grid.bounds().orElse(null);
        committed = CompartmentPublishedView.empty(grid.ship(), grid.version());
        cachedChecksum = null;
        resetPartition();
        scheduleFullRebuild();
    }

    @Override
    public final void attach(
            CompartmentGrid grid, CompartmentPublishedView continuity, long mintWatermark) {
        attach(grid);
        if (continuity != null) {
            seedContinuity(continuity.lookup(), mintWatermark);
        }
    }

    /**
     * Seed the coming full rebuild with a previous view's identities. One-shot: engines consult
     * the seed while rebuilding and drop it at their first convergence.
     */
    protected abstract void seedContinuity(CompartmentLookup previous, long mintWatermark);

    @Override
    public final void onWrite(BlockCell cell, CellState before, CellState after) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (before.equals(after)) {
            return;
        }
        if (before.substance() != after.substance()) {
            // Any substance change can flip what an adjacent cluster's endpoint probe reads —
            // exterior air turning solid beside a door flips its vacuum flag with no label
            // moving anywhere — so the clusters on and beside the cell re-derive regardless of
            // which kind they are. Found by the differential storms.
            invalidateBesideCell(cell);
        }
        if (before.substance().connector() || after.substance().connector()) {
            clusterDirty.add(cell);
            viewDirty = true;
        }
        if (before.member() != after.member()) {
            viewDirty = true;
            RegionBounds now = grid.bounds().orElse(null);
            if (!Objects.equals(now, observedBounds)) {
                observedBounds = now;
                scheduleFullRebuild();
            } else {
                schedulePartitionEdit(cell);
            }
        }
    }

    @Override
    public final int pump(int visitBudget) {
        if (visitBudget <= 0) {
            throw new IllegalArgumentException("visit budget must be positive");
        }
        int used = 0;
        while (!connectorScan.isEmpty() && used < visitBudget) {
            used += scanConnectors(connectorScan.poll());
        }
        if (connectorScan.isEmpty() && !clusterDirty.isEmpty() && used < visitBudget) {
            ClusterIndex.Absorbed absorbed = clusterIndex.absorb(clusterDirty, grid);
            clusterDirty.clear();
            dirtyConnections.addAll(absorbed.removed());
            dirtyConnections.addAll(absorbed.created());
            used += absorbed.visits();
        }
        if (used < visitBudget && partitionPending()) {
            used += pumpPartition(visitBudget - used);
        }
        if (!connectorScan.isEmpty() || !clusterDirty.isEmpty()) {
            visits += used;
            return used;
        }
        if (!partitionPending() && viewDirty) {
            used += rebuildView();
            viewDirty = false;
        }
        visits += used;
        return used;
    }

    @Override
    public final boolean hasPendingWork() {
        return !connectorScan.isEmpty() || !clusterDirty.isEmpty()
                || partitionPending() || viewDirty;
    }

    @Override
    public final CompartmentPublishedView view() {
        return committed;
    }

    @Override
    public final CompartmentChecksum checksum() {
        if (cachedChecksum == null) {
            cachedChecksum = fingerprint();
        }
        return cachedChecksum;
    }

    @Override
    public final int visitCount() {
        return visits;
    }

    @Override
    public final void resetVisitCount() {
        visits = 0;
    }

    @Override
    public final void markOwnershipInvalid() {
        ownershipValid = false;
        committed = withOwnership(committed, false);
    }

    @Override
    public final void markOwnershipValid() {
        ownershipValid = true;
        committed = withOwnership(committed, true);
        viewDirty = true;
    }

    @Override
    public final boolean ownershipValid() {
        return ownershipValid;
    }

    /** Reset partition state for a fresh attach. */
    protected abstract void resetPartition();

    /** Schedule a rebuild of the whole partition, keeping overlap votes for id continuity. */
    protected abstract void scheduleFullRebuild();

    /** Schedule bounded repair around one membership-changing edit. */
    protected abstract void schedulePartitionEdit(BlockCell cell);

    /** Whether the partition is still catching up. */
    protected abstract boolean partitionPending();

    /**
     * Advance partition work.
     *
     * @param visitBudget remaining budget; whole units may overshoot by at most one unit
     * @return visits consumed
     */
    protected abstract int pumpPartition(int visitBudget);

    /**
     * A cell's converged label: a compartment id value, {@link #EXTERIOR}, or {@link #NONE}.
     * Only meaningful while no partition work is pending.
     */
    protected abstract long labelOf(BlockCell cell);

    /**
     * Volume and boundary for one live compartment.
     *
     * @param id the compartment
     * @return {@code {volume, boundary}}, or null when the compartment no longer exists
     */
    protected abstract int[] figuresFor(CompartmentId id);

    /**
     * The member cell that identifies one live compartment across id changes and reloads.
     *
     * <p>ADR-0032 D5's rebinding key for Issue #29's gas state. Every engine already maintains one
     * to drive {@code ContinuityPolicy}'s deterministic ordering; this is the accessor that
     * publishes it, and the contract is that the cell is genuinely a member of the compartment and
     * that a rebuild from the same blocks produces the same cell.
     *
     * @param id the compartment
     * @return the anchor, or null when the compartment no longer exists
     */
    protected abstract BlockCell anchorFor(CompartmentId id);

    /** An immutable member-resolution snapshot of the converged partition. */
    protected abstract CompartmentLookup buildLookup();

    /** Enumerate every member of every compartment; test-time fingerprints only. */
    protected abstract void forEachMember(BiConsumer<CompartmentId, BlockCell> consumer);

    /**
     * Partition commits call this with every region whose labels changed. Clusters holding
     * cells in those regions — or beside them, because endpoint air sits one face away — have
     * their connection records re-derived at the next publish.
     *
     * @param regions regions whose cell labels changed
     */
    protected final void invalidateRegions(Collection<RegionKey> regions) {
        for (RegionKey region : regions) {
            for (ClusterIndex.Cluster cluster : clusterIndex.clustersIn(region)) {
                dirtyConnections.add(cluster.id());
            }
            for (int[] face : FACES) {
                RegionKey next = region.offset(face[0], face[1], face[2]);
                for (ClusterIndex.Cluster cluster : clusterIndex.clustersIn(next)) {
                    dirtyConnections.add(cluster.id());
                }
            }
        }
        viewDirty = true;
    }

    private void invalidateBesideCell(BlockCell cell) {
        ClusterIndex.Cluster own = clusterIndex.clusterAt(cell);
        if (own != null) {
            dirtyConnections.add(own.id());
            viewDirty = true;
        }
        for (int[] face : FACES) {
            ClusterIndex.Cluster beside =
                    clusterIndex.clusterAt(cell.offset(face[0], face[1], face[2]));
            if (beside != null) {
                dirtyConnections.add(beside.id());
                viewDirty = true;
            }
        }
    }

    /** Partition commits call this for every compartment whose figures may have moved. */
    protected final void compartmentChanged(long id) {
        dirtyCompartments.add(new CompartmentId(id));
        viewDirty = true;
    }

    /** Partition commits call this for every compartment that no longer exists. */
    protected final void compartmentRetired(long id) {
        CompartmentId retired = new CompartmentId(id);
        retiredCompartments.add(retired);
        dirtyCompartments.remove(retired);
        viewDirty = true;
    }

    private int scanConnectors(RegionKey region) {
        RegionState state = grid.region(region);
        for (int index = 0; index < RegionKey.CELLS; index++) {
            if (state.substanceAt(index).connector()) {
                clusterDirty.add(region.cellAt(index));
            }
        }
        return RegionKey.CELLS;
    }

    /** Re-derive what changed, then assemble an immutable view from the persistent tables. */
    private int rebuildView() {
        int used = 0;
        for (ConnectionId id : List.copyOf(dirtyConnections)) {
            used++;
            retireConnectionRecord(id);
            ClusterIndex.Cluster cluster = clusterIndex.cluster(id);
            if (cluster == null) {
                continue;
            }
            boolean open = false;
            boolean vacuum = false;
            LinkedHashSet<CompartmentId> endpoints = new LinkedHashSet<>();
            for (BlockCell cell : cluster.cells()) {
                used++;
                open |= grid.substanceAt(cell).openAsConnection();
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    if (grid.substanceAt(next) != CellSubstance.AIR) {
                        continue;
                    }
                    long label = labelOf(next);
                    if (label == EXTERIOR) {
                        vacuum = true;
                    } else if (label != NONE) {
                        endpoints.add(new CompartmentId(label));
                    }
                }
            }
            if (endpoints.size() + (vacuum ? 1 : 0) >= 2) {
                boolean bulkheadCapable = cluster.kind() == ConnectionKind.DOOR
                        && cluster.cells().stream().allMatch(cell -> grid.stateAt(cell).bulkhead());
                publishConnectionRecord(new CompartmentConnection(
                        id, cluster.kind(), open, cluster.cells().size(),
                        List.copyOf(cluster.cells()), bulkheadCapable,
                        List.copyOf(endpoints), vacuum));
            }
        }
        dirtyConnections.clear();

        for (CompartmentId id : retiredCompartments) {
            used++;
            publishedFigures.remove(id);
            publishedAnchors.remove(id);
            publishedAggregates.remove(id);
            breachDirty.remove(id);
        }
        retiredCompartments.clear();
        for (CompartmentId id : dirtyCompartments) {
            used++;
            int[] figures = figuresFor(id);
            BlockCell anchor = figures == null ? null : anchorFor(id);
            if (figures == null || anchor == null) {
                publishedFigures.remove(id);
                publishedAnchors.remove(id);
                publishedAggregates.remove(id);
                breachDirty.remove(id);
            } else {
                publishedFigures.put(id, figures);
                publishedAnchors.put(id, anchor);
                breachDirty.add(id);
            }
        }
        dirtyCompartments.clear();
        for (CompartmentId id : breachDirty) {
            used++;
            int[] figures = publishedFigures.get(id);
            BlockCell anchor = publishedAnchors.get(id);
            if (figures != null && anchor != null) {
                publishedAggregates.put(id, new CompartmentAggregates(
                        figures[0], figures[1], breachSources.containsKey(id), anchor));
            }
        }
        breachDirty.clear();

        committed = new CompartmentPublishedView(
                grid.ship(), grid.version(), ownershipValid, false,
                publishedAggregates, publishedConnections, buildLookup());
        cachedChecksum = null;
        return used;
    }

    private void retireConnectionRecord(ConnectionId id) {
        CompartmentConnection old = publishedConnections.remove(id);
        if (old == null || !old.open() || !old.vacuum()) {
            return;
        }
        for (CompartmentId endpoint : old.endpoints()) {
            Integer count = breachSources.get(endpoint);
            if (count != null) {
                if (count <= 1) {
                    breachSources.remove(endpoint);
                } else {
                    breachSources.put(endpoint, count - 1);
                }
                breachDirty.add(endpoint);
            }
        }
    }

    private void publishConnectionRecord(CompartmentConnection record) {
        publishedConnections.put(record.id(), record);
        if (record.open() && record.vacuum()) {
            for (CompartmentId endpoint : record.endpoints()) {
                breachSources.merge(endpoint, 1, Integer::sum);
                breachDirty.add(endpoint);
            }
        }
    }

    private CompartmentChecksum fingerprint() {
        Map<CompartmentId, List<BlockCell>> members = new LinkedHashMap<>();
        forEachMember((id, cell) ->
                members.computeIfAbsent(id, unused -> new ArrayList<>()).add(cell));
        Map<CompartmentId, BlockCell> anchors = new HashMap<>();
        CompartmentChecksum.Builder builder = CompartmentChecksum.builder();
        for (Map.Entry<CompartmentId, List<BlockCell>> entry : members.entrySet()) {
            BlockCell anchor = entry.getValue().get(0);
            for (BlockCell cell : entry.getValue()) {
                if (CompartmentChecksum.CELL_ORDER.compare(cell, anchor) < 0) {
                    anchor = cell;
                }
            }
            anchors.put(entry.getKey(), anchor);
            CompartmentAggregates aggregates = committed.compartments().get(entry.getKey());
            if (aggregates == null) {
                throw new IllegalStateException(
                        entry.getKey() + " has members but no published aggregates");
            }
            builder.compartment(
                    entry.getValue(), aggregates.boundaryFaces(), aggregates.breached());
        }
        for (CompartmentConnection connection : committed.connections().values()) {
            ClusterIndex.Cluster cluster = clusterIndex.cluster(connection.id());
            List<BlockCell> endpointAnchors = new ArrayList<>();
            for (CompartmentId endpoint : connection.endpoints()) {
                endpointAnchors.add(anchors.get(endpoint));
            }
            builder.connection(
                    connection.kind(), connection.open(), cluster.cells(),
                    endpointAnchors, connection.vacuum());
        }
        return builder.build();
    }

    private static CompartmentPublishedView withOwnership(
            CompartmentPublishedView view, boolean valid) {
        return new CompartmentPublishedView(
                view.ship(), view.topologyVersion(), valid, view.dirty(),
                view.compartments(), view.connections(), view.lookup());
    }
}
