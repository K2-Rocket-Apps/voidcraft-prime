package dev.voidcraft.replication.systems;

import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The box of cells each compartment of a published topology fills, measured once per topology
 * version.
 *
 * <p>A published view names each compartment's volume and one anchor cell, not its extent. The
 * extent is measured here by walking the compartment's own members outward from that anchor through
 * the view's immutable lookup — one region probe per cell — so it reads only published state and
 * never the live mirror. The walk covers the compartment's own cells and their faces, not the hull
 * around them, and it runs only when the topology version changes and only for a hull whose
 * Captain's seat is being published.
 *
 * <p>It is budgeted: at most {@link #MAXIMUM_CELLS} member cells are visited per version, largest
 * compartments first, and a compartment the budget does not reach is reported without a box rather
 * than with a wrong one.
 *
 * <p>Single-threaded by contract, owned by the projector.
 */
final class CompartmentBounds {

    /** The most member cells measured per topology version. */
    static final int MAXIMUM_CELLS = 65_536;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private final Map<ShipKey, Measured> measured = new HashMap<>();

    /**
     * The box of every compartment the budget reached.
     *
     * @param ship the hull
     * @param view its published topology
     * @return compartment boxes by id; a compartment missing from the map was not measured
     */
    Map<CompartmentId, BlockRegion> of(ShipKey ship, CompartmentPublishedView view) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(view, "view");
        Measured last = measured.get(ship);
        if (last != null && last.version() == view.topologyVersion()) {
            return last.bounds();
        }
        Map<CompartmentId, BlockRegion> bounds = measure(view, MAXIMUM_CELLS);
        measured.put(ship, new Measured(view.topologyVersion(), bounds));
        return bounds;
    }

    /**
     * Forgets every hull not in the given set, so a hull whose Captain stood up holds nothing here.
     *
     * @param ships the hulls still being published
     */
    void retain(Set<ShipKey> ships) {
        measured.keySet().retainAll(ships);
    }

    /**
     * How many hulls hold a measurement, for bounded diagnostics and tests.
     *
     * @return the count
     */
    int retained() {
        return measured.size();
    }

    /**
     * Measures every compartment of one view inside a cell budget, largest first.
     *
     * @param view the published topology
     * @param budget the most member cells to visit
     * @return compartment boxes by id
     */
    static Map<CompartmentId, BlockRegion> measure(CompartmentPublishedView view, int budget) {
        List<Map.Entry<CompartmentId, CompartmentAggregates>> ordered =
                new ArrayList<>(view.compartments().entrySet());
        ordered.sort(Comparator
                .comparingInt((Map.Entry<CompartmentId, CompartmentAggregates> entry) -> entry.getValue().volumeCells())
                .reversed()
                .thenComparingLong(entry -> entry.getKey().value()));
        Map<CompartmentId, BlockRegion> bounds = new HashMap<>();
        int remaining = budget;
        for (Map.Entry<CompartmentId, CompartmentAggregates> entry : ordered) {
            int volume = entry.getValue().volumeCells();
            if (volume > remaining) {
                continue;
            }
            Optional<BlockRegion> box = walk(view.lookup(), entry.getKey(), entry.getValue().anchorCell(), volume);
            remaining -= volume;
            box.ifPresent(region -> bounds.put(entry.getKey(), region));
        }
        return Map.copyOf(bounds);
    }

    /** Walks one compartment's members from its anchor; empty when the anchor is not a member. */
    private static Optional<BlockRegion> walk(
            CompartmentLookup lookup, CompartmentId id, BlockCell anchor, int volume) {
        if (!lookup.compartmentAt(anchor).filter(id::equals).isPresent()) {
            return Optional.empty();
        }
        Set<BlockCell> visited = new HashSet<>();
        ArrayDeque<BlockCell> frontier = new ArrayDeque<>();
        visited.add(anchor);
        frontier.add(anchor);
        int minX = anchor.x();
        int minY = anchor.y();
        int minZ = anchor.z();
        int maxX = anchor.x();
        int maxY = anchor.y();
        int maxZ = anchor.z();
        while (!frontier.isEmpty()) {
            BlockCell cell = frontier.poll();
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
            for (int[] face : FACES) {
                BlockCell next = new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
                if (visited.size() >= volume || visited.contains(next)
                        || !lookup.compartmentAt(next).filter(id::equals).isPresent()) {
                    continue;
                }
                visited.add(next);
                frontier.add(next);
            }
        }
        return Optional.of(BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
    }

    private record Measured(long version, Map<CompartmentId, BlockRegion> bounds) {
    }
}
