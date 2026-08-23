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
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private boolean clusterScanPending;
    private boolean viewDirty;
    private RegionBounds observedBounds;
    private CompartmentPublishedView committed;
    private CompartmentChecksum cachedChecksum;

    @Override
    public final void attach(CompartmentGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
        clusterIndex.clear();
        clusterDirty.clear();
        clusterScanPending = true;
        viewDirty = true;
        observedBounds = grid.bounds().orElse(null);
        committed = CompartmentPublishedView.empty(grid.ship(), grid.version());
        cachedChecksum = null;
        resetPartition();
        scheduleFullRebuild();
    }

    @Override
    public final void onWrite(BlockCell cell, CellState before, CellState after) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (before.equals(after)) {
            return;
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
        if (clusterScanPending) {
            used += scanConnectors();
            clusterScanPending = false;
        }
        if (!clusterDirty.isEmpty()) {
            used += clusterIndex.absorb(clusterDirty, grid);
            clusterDirty.clear();
        }
        if (used < visitBudget && partitionPending()) {
            used += pumpPartition(visitBudget - used);
        }
        if (!partitionPending() && viewDirty) {
            rebuildView();
            viewDirty = false;
        }
        visits += used;
        return used;
    }

    @Override
    public final boolean hasPendingWork() {
        return clusterScanPending || !clusterDirty.isEmpty() || partitionPending() || viewDirty;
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
     * @param visitBudget remaining budget; whole units may overshoot by at most one region
     * @return visits consumed
     */
    protected abstract int pumpPartition(int visitBudget);

    /**
     * A cell's converged label: a compartment id value, {@link #EXTERIOR}, or {@link #NONE}.
     * Only meaningful while no partition work is pending.
     */
    protected abstract long labelOf(BlockCell cell);

    /** Volume and boundary per compartment, in a stable order. */
    protected abstract Map<CompartmentId, int[]> volumeAndBoundary();

    /** An immutable member-resolution snapshot of the converged partition. */
    protected abstract CompartmentLookup buildLookup();

    /** Enumerate every member of every compartment; test-time fingerprints only. */
    protected abstract void forEachMember(BiConsumer<CompartmentId, BlockCell> consumer);

    private int scanConnectors() {
        int used = 0;
        for (Map.Entry<RegionKey, RegionState> entry : grid.regions().entrySet()) {
            for (int index = 0; index < RegionKey.CELLS; index++) {
                used++;
                if (entry.getValue().substanceAt(index).connector()) {
                    clusterDirty.add(entry.getKey().cellAt(index));
                }
            }
        }
        return used;
    }

    private void rebuildView() {
        Map<CompartmentId, int[]> figures = volumeAndBoundary();
        Set<CompartmentId> breached = new HashSet<>();
        Map<ConnectionId, CompartmentConnection> connections = new LinkedHashMap<>();
        for (ClusterIndex.Cluster cluster : clusterIndex.clusters()) {
            boolean open = false;
            boolean vacuum = false;
            LinkedHashSet<CompartmentId> endpoints = new LinkedHashSet<>();
            for (BlockCell cell : cluster.cells()) {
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
            if (endpoints.size() + (vacuum ? 1 : 0) < 2) {
                continue;
            }
            connections.put(cluster.id(), new CompartmentConnection(
                    cluster.id(), cluster.kind(), open, cluster.cells().size(),
                    List.copyOf(endpoints), vacuum));
            if (open && vacuum) {
                breached.addAll(endpoints);
            }
        }
        Map<CompartmentId, CompartmentAggregates> compartments = new LinkedHashMap<>();
        for (Map.Entry<CompartmentId, int[]> entry : figures.entrySet()) {
            compartments.put(entry.getKey(), new CompartmentAggregates(
                    entry.getValue()[0], entry.getValue()[1], breached.contains(entry.getKey())));
        }
        committed = new CompartmentPublishedView(
                grid.ship(), grid.version(), ownershipValid, false,
                compartments, connections, buildLookup());
        cachedChecksum = null;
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
            builder.compartment(entry.getValue());
        }
        Map<ConnectionId, ClusterIndex.Cluster> byId = new HashMap<>();
        for (ClusterIndex.Cluster cluster : clusterIndex.clusters()) {
            byId.put(cluster.id(), cluster);
        }
        for (CompartmentConnection connection : committed.connections().values()) {
            ClusterIndex.Cluster cluster = byId.get(connection.id());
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
