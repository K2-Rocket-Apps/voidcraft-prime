package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Incremental index of connector clusters: the connection identities both engines share.
 *
 * <p>A cluster is a maximal face-connected set of same-kind connector cells. Edits touching
 * connector cells dissolve only the clusters around them and re-flood those cells, so a door
 * cycle or a growing breach never walks the ship. Identity continuity across the recompute uses
 * {@link ContinuityPolicy} over cell overlap.
 */
final class ClusterIndex {

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /** One live cluster. */
    static final class Cluster {
        private final ConnectionId id;
        private final ConnectionKind kind;
        private final LinkedHashSet<BlockCell> cells;

        private Cluster(ConnectionId id, ConnectionKind kind, LinkedHashSet<BlockCell> cells) {
            this.id = id;
            this.kind = kind;
            this.cells = cells;
        }

        ConnectionId id() {
            return id;
        }

        ConnectionKind kind() {
            return kind;
        }

        Collection<BlockCell> cells() {
            return cells;
        }
    }

    /** What one absorb changed: visits plus the cluster ids that vanished or appeared. */
    record Absorbed(int visits, java.util.Set<ConnectionId> removed,
            java.util.Set<ConnectionId> created) {
    }

    private final Map<BlockCell, Cluster> clusterOf = new HashMap<>();
    private final Map<ConnectionId, Cluster> clusters = new LinkedHashMap<>();
    private final Map<RegionKey, LinkedHashSet<Cluster>> byRegion =
            new HashMap<>();
    private long nextId = 1L;

    /** Live clusters, insertion-stable. */
    Collection<Cluster> clusters() {
        return clusters.values();
    }

    /** One live cluster by id. */
    Cluster cluster(ConnectionId id) {
        return clusters.get(id);
    }

    /** The live cluster holding a cell, or null. */
    Cluster clusterAt(BlockCell cell) {
        return clusterOf.get(cell);
    }

    /** Live clusters holding any cell in the given region. */
    Collection<Cluster> clustersIn(RegionKey region) {
        LinkedHashSet<Cluster> found = byRegion.get(region);
        return found == null ? List.of() : List.copyOf(found);
    }

    /** Drop every cluster, for a fresh attach. */
    void clear() {
        clusterOf.clear();
        clusters.clear();
        byRegion.clear();
        nextId = 1L;
    }

    /**
     * Re-derive the clusters around edited cells.
     *
     * @param edited cells whose state changed since the last absorb
     * @param grid the current grid
     * @return visits consumed plus the removed and created cluster ids
     */
    Absorbed absorb(Collection<BlockCell> edited, CompartmentGrid grid) {
        Objects.requireNonNull(edited, "edited");
        Objects.requireNonNull(grid, "grid");
        int visits = 0;

        // Collect the affected pool: every old cluster touching an edited cell, plus every
        // same-kind cluster beside an edited cell that is a connector now.
        LinkedHashSet<BlockCell> pool = new LinkedHashSet<>();
        LinkedHashSet<Cluster> dissolved = new LinkedHashSet<>();
        for (BlockCell cell : edited) {
            visits++;
            Cluster old = clusterOf.get(cell);
            if (old != null) {
                dissolved.add(old);
            }
            CellSubstance substance = grid.substanceAt(cell);
            if (substance.connector()) {
                pool.add(cell);
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    Cluster neighbour = clusterOf.get(next);
                    if (neighbour != null && neighbour.kind() == substance.connectionKind()) {
                        dissolved.add(neighbour);
                    }
                }
            }
        }
        for (Cluster cluster : dissolved) {
            for (BlockCell cell : cluster.cells()) {
                clusterOf.remove(cell);
                pool.add(cell);
            }
            clusters.remove(cluster.id());
            unindex(cluster);
        }

        // Re-flood the pool by current substance. Cells that stopped being connectors drop out.
        List<ContinuityPolicy.Group> groups = new ArrayList<>();
        List<LinkedHashSet<BlockCell>> flooded = new ArrayList<>();
        List<ConnectionKind> kinds = new ArrayList<>();
        HashMap<BlockCell, Integer> claimed = new HashMap<>();
        for (BlockCell start : pool) {
            visits++;
            CellSubstance substance = grid.substanceAt(start);
            if (!substance.connector() || claimed.containsKey(start)) {
                continue;
            }
            ConnectionKind kind = substance.connectionKind();
            LinkedHashSet<BlockCell> cells = new LinkedHashSet<>();
            ArrayDeque<BlockCell> walk = new ArrayDeque<>();
            walk.add(start);
            claimed.put(start, flooded.size());
            BlockCell anchor = start;
            Map<Long, Long> overlap = new HashMap<>();
            while (!walk.isEmpty()) {
                BlockCell cell = walk.poll();
                visits++;
                cells.add(cell);
                if (CompartmentChecksum.CELL_ORDER.compare(cell, anchor) < 0) {
                    anchor = cell;
                }
                for (Cluster old : dissolved) {
                    if (old.kind() == kind && old.cells.contains(cell)) {
                        overlap.merge(old.id().value(), 1L, Long::sum);
                    }
                }
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    CellSubstance nextSubstance = grid.substanceAt(next);
                    if (!nextSubstance.connector()
                            || nextSubstance.connectionKind() != kind
                            || claimed.containsKey(next)) {
                        continue;
                    }
                    // A cell outside the pool belongs to an untouched cluster only if no edited
                    // cell borders it; bordering an edited connector put its cluster in the pool.
                    if (!pool.contains(next) && clusterOf.containsKey(next)) {
                        continue;
                    }
                    claimed.put(next, flooded.size());
                    walk.add(next);
                }
            }
            groups.add(new ContinuityPolicy.Group(anchor, overlap));
            flooded.add(cells);
            kinds.add(kind);
        }

        long[] assigned = ContinuityPolicy.assign(groups, () -> nextId++);
        LinkedHashSet<ConnectionId> removed = new LinkedHashSet<>();
        for (Cluster cluster : dissolved) {
            removed.add(cluster.id());
        }
        LinkedHashSet<ConnectionId> created = new LinkedHashSet<>();
        for (int i = 0; i < flooded.size(); i++) {
            ConnectionId id = new ConnectionId(assigned[i]);
            Cluster cluster = new Cluster(id, kinds.get(i), flooded.get(i));
            clusters.put(id, cluster);
            index(cluster);
            for (BlockCell cell : flooded.get(i)) {
                clusterOf.put(cell, cluster);
            }
            created.add(id);
            removed.remove(id);
        }
        sortClustersById();
        return new Absorbed(visits, removed, created);
    }

    private void index(Cluster cluster) {
        for (BlockCell cell : cluster.cells()) {
            byRegion.computeIfAbsent(
                    RegionKey.of(cell),
                    unused -> new LinkedHashSet<>()).add(cluster);
        }
    }

    private void unindex(Cluster cluster) {
        for (BlockCell cell : cluster.cells()) {
            RegionKey region =
                    RegionKey.of(cell);
            LinkedHashSet<Cluster> found = byRegion.get(region);
            if (found != null) {
                found.remove(cluster);
                if (found.isEmpty()) {
                    byRegion.remove(region);
                }
            }
        }
    }

    private void sortClustersById() {
        List<Cluster> ordered = new ArrayList<>(clusters.values());
        ordered.sort(Comparator.comparingLong(cluster -> cluster.id().value()));
        clusters.clear();
        for (Cluster cluster : ordered) {
            clusters.put(cluster.id(), cluster);
        }
    }
}
