package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The offline full flood fill: recompute everything from scratch, every time.
 *
 * <p>This is the executable form of the semantics — exterior air is whatever reaches the
 * stored-region box's one-cell shell, compartments are the remaining air components, and
 * connections are same-kind connector clusters read against those labels. It is deliberately
 * written cell-by-cell over plain maps, sharing no code with the incremental engines it judges.
 *
 * <p>It is a test oracle and a documentation of intent, never a production per-tick behaviour.
 * {@link #pump(int)} therefore performs the whole recompute in one call whatever the budget says,
 * while still reporting honest visit counts for comparison.
 */
public final class FullFloodOracle implements CompartmentEngine {

    /** The algorithm name jobs resolve. */
    public static final String NAME = "full-flood-oracle";

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private CompartmentGrid grid;
    private boolean pending;
    private boolean ownershipValid = true;
    private int visits;
    private CompartmentPublishedView committed;
    private CompartmentChecksum checksum = CompartmentChecksum.builder().build();

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void attach(CompartmentGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
        this.committed = CompartmentPublishedView.empty(grid.ship(), grid.version());
        this.pending = true;
    }

    @Override
    public void onWrite(BlockCell cell, CellState before, CellState after) {
        pending = true;
    }

    @Override
    public int pump(int visitBudget) {
        if (visitBudget <= 0) {
            throw new IllegalArgumentException("visit budget must be positive");
        }
        if (!pending) {
            return 0;
        }
        int used = recompute();
        pending = false;
        visits += used;
        return used;
    }

    @Override
    public boolean hasPendingWork() {
        return pending;
    }

    @Override
    public CompartmentPublishedView view() {
        return committed;
    }

    @Override
    public CompartmentChecksum checksum() {
        return checksum;
    }

    @Override
    public int visitCount() {
        return visits;
    }

    @Override
    public void resetVisitCount() {
        visits = 0;
    }

    @Override
    public void markOwnershipInvalid() {
        ownershipValid = false;
    }

    @Override
    public void markOwnershipValid() {
        ownershipValid = true;
        pending = true;
    }

    @Override
    public boolean ownershipValid() {
        return ownershipValid;
    }

    private int recompute() {
        Optional<RegionBounds> maybeBounds = grid.bounds();
        if (maybeBounds.isEmpty()) {
            committed = new CompartmentPublishedView(
                    grid.ship(), grid.version(), ownershipValid, false,
                    Map.of(), Map.of(), cell -> Optional.empty());
            checksum = CompartmentChecksum.builder().build();
            return 1;
        }
        RegionBounds bounds = maybeBounds.get();
        int minX = bounds.minX() * RegionKey.SIZE - 1;
        int minY = bounds.minY() * RegionKey.SIZE - 1;
        int minZ = bounds.minZ() * RegionKey.SIZE - 1;
        int maxX = (bounds.maxX() + 1) * RegionKey.SIZE;
        int maxY = (bounds.maxY() + 1) * RegionKey.SIZE;
        int maxZ = (bounds.maxZ() + 1) * RegionKey.SIZE;
        int used = 0;

        // Exterior flood from the shell. Every shell cell is outside every stored region, so it
        // is air by construction.
        Map<BlockCell, Integer> labels = new HashMap<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    boolean shell = x == minX || x == maxX
                            || y == minY || y == maxY
                            || z == minZ || z == maxZ;
                    if (!shell) {
                        continue;
                    }
                    BlockCell cell = new BlockCell(x, y, z);
                    if (labels.putIfAbsent(cell, -1) == null) {
                        queue.add(cell);
                    }
                }
            }
        }
        used += flood(queue, labels, -1, minX, minY, minZ, maxX, maxY, maxZ);

        // Interior components: every unlabelled air cell in the box starts one.
        List<List<BlockCell>> components = new ArrayList<>();
        for (int x = minX + 1; x < maxX; x++) {
            for (int y = minY + 1; y < maxY; y++) {
                for (int z = minZ + 1; z < maxZ; z++) {
                    used++;
                    BlockCell cell = new BlockCell(x, y, z);
                    if (grid.substanceAt(cell) != CellSubstance.AIR
                            || labels.containsKey(cell)) {
                        continue;
                    }
                    int label = components.size();
                    List<BlockCell> members = new ArrayList<>();
                    labels.put(cell, label);
                    queue.add(cell);
                    used += floodCollect(
                            queue, labels, label, members, minX, minY, minZ, maxX, maxY, maxZ);
                    components.add(members);
                }
            }
        }

        // Connector clusters, from the stored regions only: connectors are authored cells.
        Map<BlockCell, CellSubstance> connectors = new HashMap<>();
        for (Map.Entry<RegionKey, RegionState> entry : grid.regions().entrySet()) {
            for (int index = 0; index < RegionKey.CELLS; index++) {
                used++;
                CellSubstance substance = entry.getValue().substanceAt(index);
                if (substance.connector()) {
                    connectors.put(entry.getKey().cellAt(index), substance);
                }
            }
        }
        List<List<BlockCell>> clusters = new ArrayList<>();
        Map<BlockCell, Integer> clusterOf = new HashMap<>();
        for (BlockCell start : List.copyOf(connectors.keySet())) {
            if (clusterOf.containsKey(start)) {
                continue;
            }
            ConnectionKind kind = connectors.get(start).connectionKind();
            List<BlockCell> cluster = new ArrayList<>();
            ArrayDeque<BlockCell> walk = new ArrayDeque<>();
            walk.add(start);
            clusterOf.put(start, clusters.size());
            while (!walk.isEmpty()) {
                BlockCell cell = walk.poll();
                used++;
                cluster.add(cell);
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    CellSubstance substance = connectors.get(next);
                    if (substance != null
                            && substance.connectionKind() == kind
                            && clusterOf.putIfAbsent(next, clusters.size()) == null) {
                        walk.add(next);
                    }
                }
            }
            clusters.add(cluster);
        }

        committed = assemble(components, clusters, connectors, labels);
        return used;
    }

    private int flood(
            ArrayDeque<BlockCell> queue,
            Map<BlockCell, Integer> labels,
            int label,
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int used = 0;
        while (!queue.isEmpty()) {
            BlockCell cell = queue.poll();
            used++;
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (next.x() < minX || next.x() > maxX
                        || next.y() < minY || next.y() > maxY
                        || next.z() < minZ || next.z() > maxZ) {
                    continue;
                }
                if (grid.substanceAt(next) != CellSubstance.AIR) {
                    continue;
                }
                if (labels.putIfAbsent(next, label) == null) {
                    queue.add(next);
                }
            }
        }
        return used;
    }

    private int floodCollect(
            ArrayDeque<BlockCell> queue,
            Map<BlockCell, Integer> labels,
            int label,
            List<BlockCell> members,
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int used = 0;
        while (!queue.isEmpty()) {
            BlockCell cell = queue.poll();
            used++;
            members.add(cell);
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (next.x() < minX || next.x() > maxX
                        || next.y() < minY || next.y() > maxY
                        || next.z() < minZ || next.z() > maxZ) {
                    continue;
                }
                if (grid.substanceAt(next) != CellSubstance.AIR) {
                    continue;
                }
                if (labels.putIfAbsent(next, label) == null) {
                    queue.add(next);
                }
            }
        }
        return used;
    }

    private CompartmentPublishedView assemble(
            List<List<BlockCell>> components,
            List<List<BlockCell>> clusters,
            Map<BlockCell, CellSubstance> connectors,
            Map<BlockCell, Integer> labels) {
        // Ids mint in anchor order so repeated recomputes are deterministic.
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < components.size(); i++) {
            order.add(i);
        }
        order.sort((a, b) -> CompartmentChecksum.CELL_ORDER.compare(
                anchor(components.get(a)), anchor(components.get(b))));
        CompartmentId[] idOf = new CompartmentId[components.size()];
        long nextId = 1L;
        for (int index : order) {
            idOf[index] = new CompartmentId(nextId++);
        }

        // Connections and per-compartment breach state.
        boolean[] breached = new boolean[components.size()];
        Map<ConnectionId, CompartmentConnection> connections = new LinkedHashMap<>();
        List<Integer> clusterOrder = new ArrayList<>();
        for (int i = 0; i < clusters.size(); i++) {
            clusterOrder.add(i);
        }
        clusterOrder.sort((a, b) -> CompartmentChecksum.CELL_ORDER.compare(
                anchor(clusters.get(a)), anchor(clusters.get(b))));
        long nextConnection = 1L;
        CompartmentChecksum.Builder fingerprint = CompartmentChecksum.builder();
        for (int index : clusterOrder) {
            List<BlockCell> cluster = clusters.get(index);
            ConnectionKind kind = connectors.get(cluster.get(0)).connectionKind();
            boolean open = false;
            boolean vacuum = false;
            List<Integer> endpointComponents = new ArrayList<>();
            for (BlockCell cell : cluster) {
                open |= connectors.get(cell).openAsConnection();
                for (int[] face : FACES) {
                    Integer label = labels.get(cell.offset(face[0], face[1], face[2]));
                    if (label == null) {
                        continue;
                    }
                    if (label == -1) {
                        vacuum = true;
                    } else if (!endpointComponents.contains(label)) {
                        endpointComponents.add(label);
                    }
                }
            }
            if (endpointComponents.size() + (vacuum ? 1 : 0) < 2) {
                continue;
            }
            List<CompartmentId> endpoints = new ArrayList<>();
            List<BlockCell> anchors = new ArrayList<>();
            for (int component : endpointComponents) {
                endpoints.add(idOf[component]);
                anchors.add(anchor(components.get(component)));
                if (open && vacuum) {
                    breached[component] = true;
                }
            }
            ConnectionId id = new ConnectionId(nextConnection++);
            boolean bulkheadCapable = kind == ConnectionKind.DOOR
                    && cluster.stream().allMatch(cell -> grid.stateAt(cell).bulkhead());
            connections.put(
                    id, new CompartmentConnection(
                            id, kind, open, cluster.size(), cluster, bulkheadCapable, endpoints, vacuum));
            fingerprint.connection(kind, open, cluster, anchors, vacuum);
        }

        // Aggregates: volume, and boundary faces counted per member against anything that is not
        // the same component's air.
        Map<CompartmentId, CompartmentAggregates> compartments = new LinkedHashMap<>();
        Map<BlockCell, CompartmentId> membership = new HashMap<>();
        for (int index : order) {
            List<BlockCell> members = components.get(index);
            int boundary = 0;
            for (BlockCell cell : members) {
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    Integer label = labels.get(next);
                    if (label == null || label != index) {
                        boundary++;
                    }
                }
                membership.put(cell, idOf[index]);
            }
            compartments.put(
                    idOf[index],
                    new CompartmentAggregates(
                            members.size(), boundary, breached[index], anchor(members)));
            fingerprint.compartment(members, boundary, breached[index]);
        }
        checksum = fingerprint.build();
        Map<BlockCell, CompartmentId> frozen = Map.copyOf(membership);
        return new CompartmentPublishedView(
                grid.ship(), grid.version(), ownershipValid, false,
                compartments, connections,
                cell -> Optional.ofNullable(frozen.get(cell)));
    }

    private static BlockCell anchor(List<BlockCell> cells) {
        BlockCell min = cells.get(0);
        for (BlockCell cell : cells) {
            if (CompartmentChecksum.CELL_ORDER.compare(cell, min) < 0) {
                min = cell;
            }
        }
        return min;
    }
}
