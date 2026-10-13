package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Wires the USS Strake's loads to her reactors with real conduit, and says exactly why when it
 * cannot.
 *
 * <p>ADR-0016 attaches a load to a power network only through a face-adjacent power node, and a
 * conduit is an ordinary block that any later placement can overwrite. The old Strake leaned on a
 * long stack of "stitch" passes that each assumed the last had not undone them, and spawned with
 * degraded systems because one of them did. This class does one thing instead: after every
 * component is placed it walks the finished blueprint, finds each load that has no face-adjacent
 * power node on the generating network, and lays the cheapest unbroken run of conduit through cells
 * that are already hidden structure (hull liner, wing and nacelle core, nose and stern core) to the
 * nearest powered node. It never writes into interior air a crew member walks through, never onto
 * the outer skin, and never over a cell that is reserved for equipment; if no such run exists it
 * throws, naming the load, rather than leaving the load dark.
 */
final class StrakePower {

    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;

    private static final int[][] OFFSETS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int TURN_COST = 3;
    /** Exposure bit set of a cell that only sees open space below it. */
    private static final int KEEL_CORNER = 8;

    private final Blueprint ship;
    private final StrakeVolume volume;
    private final Set<BlockCell> reserved;
    private final Set<BlockCell> powered = new HashSet<>();

    /**
     * Creates a router over a blueprint.
     *
     * @param ship the blueprint, already holding every component
     * @param volume her envelope
     * @param reserved cells that hold, or are held for, equipment: conduit never replaces them
     */
    StrakePower(Blueprint ship, StrakeVolume volume, Collection<BlockCell> reserved) {
        this.ship = ship;
        this.volume = volume;
        this.reserved = new HashSet<>(reserved);
    }

    static boolean isNode(BlockTypeId type) {
        return type.equals(CONDUIT)
                || type.equals(PowerTypes.REACTOR_CORE_BLOCK)
                || type.equals(PowerTypes.GENERATOR_BLOCK)
                || type.equals(PowerTypes.STORAGE_BLOCK)
                || type.equals(PowerTypes.BREAKER_BLOCK)
                || type.equals(PowerTypes.CONSUMER_BLOCK);
    }

    private boolean node(BlockCell cell) {
        Blueprint.Placement placement = ship.blocks().get(cell);
        return placement != null && isNode(placement.type());
    }

    /**
     * Floods the generating network from {@code sources} through face-adjacent power nodes.
     *
     * @param sources the reactor cores
     */
    void flood(Collection<BlockCell> sources) {
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        for (BlockCell source : sources) {
            if (node(source) && powered.add(source)) {
                queue.add(source);
            }
        }
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] o : OFFSETS) {
                BlockCell next = new BlockCell(cell.x() + o[0], cell.y() + o[1], cell.z() + o[2]);
                if (node(next) && powered.add(next)) {
                    queue.add(next);
                }
            }
        }
    }

    /** Whether a cell is on the generating network. */
    boolean powered(BlockCell cell) {
        return powered.contains(cell);
    }

    /** The first face-adjacent powered node of a load, if any. */
    boolean fed(BlockCell load) {
        for (int[] o : OFFSETS) {
            if (powered.contains(new BlockCell(load.x() + o[0], load.y() + o[1], load.z() + o[2]))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Feeds every load that is not already fed, in the order given.
     *
     * @param loads the attached loads
     */
    void feed(List<BlockCell> loads) {
        for (BlockCell load : loads) {
            if (!fed(load)) {
                connect(load);
            }
        }
    }

    /**
     * Whether conduit may be laid in a cell. Hidden structure always may. So may the single row of
     * keel-corner cells, under a wing root, that see only the open space beneath them: a hull whose
     * floor and flank skins meet at a rounded corner has no other way to carry a feed from the deck
     * out to the wing, and the cell is on her underside where the wing hides it from above.
     */
    private boolean routable(BlockCell cell) {
        if (reserved.contains(cell) || !volume.contains(cell) || volume.interior(cell)) {
            return false;
        }
        Blueprint.Placement placement = ship.blocks().get(cell);
        if (placement == null) {
            return false;
        }
        if (isNode(placement.type())) {
            return true;
        }
        if (!isStructure(placement.type())) {
            return false;
        }
        int exposed = volume.exposure(cell);
        return exposed == 0 || (exposed == KEEL_CORNER && cell.y() == 1);
    }

    private int stepCost(BlockCell cell) {
        return volume.exposure(cell) == 0 ? 1 : 6;
    }

    private static boolean isStructure(BlockTypeId type) {
        String path = type.path();
        return path.equals("hull_plating") || path.equals("hull_plate") || path.equals("belt_armor")
                || path.equals("hull_marking") || path.equals("hull_marking_light");
    }

    private record Step(BlockCell cell, int dir, int cost) {
    }

    private void connect(BlockCell load) {
        PriorityQueue<Step> open = new PriorityQueue<>((a, b) -> Integer.compare(a.cost, b.cost));
        Map<BlockCell, Integer> best = new HashMap<>();
        Map<BlockCell, BlockCell> from = new HashMap<>();
        Map<BlockCell, Integer> heading = new HashMap<>();
        for (int d = 0; d < OFFSETS.length; d++) {
            BlockCell start = new BlockCell(load.x() + OFFSETS[d][0], load.y() + OFFSETS[d][1],
                    load.z() + OFFSETS[d][2]);
            if (routable(start) && !node(start)) {
                open.add(new Step(start, d, stepCost(start)));
                best.put(start, stepCost(start));
                heading.put(start, d);
            }
        }
        BlockCell goal = null;
        while (!open.isEmpty()) {
            Step step = open.poll();
            if (step.cost > best.getOrDefault(step.cell, Integer.MAX_VALUE)) {
                continue;
            }
            if (touchesPower(step.cell)) {
                goal = step.cell;
                break;
            }
            for (int d = 0; d < OFFSETS.length; d++) {
                BlockCell next = new BlockCell(step.cell.x() + OFFSETS[d][0], step.cell.y() + OFFSETS[d][1],
                        step.cell.z() + OFFSETS[d][2]);
                if (!routable(next) || node(next)) {
                    continue;
                }
                int cost = step.cost + stepCost(next) + (d == step.dir ? 0 : TURN_COST);
                if (cost < best.getOrDefault(next, Integer.MAX_VALUE)) {
                    best.put(next, cost);
                    from.put(next, step.cell);
                    heading.put(next, d);
                    open.add(new Step(next, d, cost));
                }
            }
        }
        if (goal == null) {
            throw new IllegalStateException("USS Strake: no hidden conduit run reaches " + load
                    + " (" + ship.blocks().get(load).type() + ") from the generating network; explored "
                    + best.size() + " hidden cells, " + describe(best.keySet()));
        }
        List<BlockCell> path = new ArrayList<>();
        for (BlockCell at = goal; at != null; at = from.get(at)) {
            path.add(at);
        }
        for (BlockCell cell : path) {
            ship.set(cell, CONDUIT);
            powered.add(cell);
        }
    }

    private static String describe(Collection<BlockCell> cells) {
        if (cells.isEmpty()) {
            return "none";
        }
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (BlockCell cell : cells) {
            lo[0] = Math.min(lo[0], cell.x());
            lo[1] = Math.min(lo[1], cell.y());
            lo[2] = Math.min(lo[2], cell.z());
            hi[0] = Math.max(hi[0], cell.x());
            hi[1] = Math.max(hi[1], cell.y());
            hi[2] = Math.max(hi[2], cell.z());
        }
        return "x " + lo[0] + ".." + hi[0] + ", y " + lo[1] + ".." + hi[1] + ", z " + lo[2] + ".." + hi[2];
    }

    private boolean touchesPower(BlockCell cell) {
        for (int[] o : OFFSETS) {
            if (powered.contains(new BlockCell(cell.x() + o[0], cell.y() + o[1], cell.z() + o[2]))) {
                return true;
            }
        }
        return false;
    }
}
