package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Which cells of a hole a breach field must fill first to hold the air in, and which it fills after (ADR-0148 D3, as
 * amended 2026-11-03). Pure and engine-agnostic.
 *
 * <p>A hole is the face-connected cells a hit removed. Some of them touch open space and some touch the ship's rooms;
 * the <b>seal</b> is the fewest of them that, once filled, leave no face-connected path through the hole from space
 * to a room: a minimum vertex cut, found by unit-capacity max-flow over the hole's own cells. Among cuts of the same
 * size the one nearest open space is taken, so the field stands where the hull's outer face was and keeps as much of
 * the hole as possible on the inside. Every other cell of the hole is <b>fill</b>, ordered outward from the seal, so
 * a field patches the whole hole once the seal holds.
 *
 * <p>A hole that touches no room (a crater) has no seal: all of it is fill. A hole larger than {@link #MAX_CUT_CELLS}
 * is not cut: its cells that touch open space are taken as the seal, which always separates it, if not minimally.
 */
public final class BreachSealPlan {

    /** The largest hole the minimum cut is searched over. */
    public static final int MAX_CUT_CELLS = 1_024;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    /** What lies beyond a face of the hole. */
    public enum Neighbour {
        /** Open space, or air connected to it. */
        SPACE,
        /** One of the ship's rooms. */
        ROOM,
        /** Anything else: hull, a breach field, or a cell not known. */
        CLOSED
    }

    private final List<BlockCell> seal;
    private final List<BlockCell> fill;

    private BreachSealPlan(List<BlockCell> seal, List<BlockCell> fill) {
        this.seal = List.copyOf(seal);
        this.fill = List.copyOf(fill);
    }

    /**
     * Plans one hole.
     *
     * @param hole the hole's cells, face-connected or not
     * @param neighbour what lies in a cell outside the hole; only asked about face-neighbours of the hole
     * @return the plan; its seal and fill together are exactly the hole's cells, each once
     */
    public static BreachSealPlan of(Collection<BlockCell> hole, Function<BlockCell, Neighbour> neighbour) {
        Objects.requireNonNull(hole, "hole");
        Objects.requireNonNull(neighbour, "neighbour");
        List<BlockCell> cells = new ArrayList<>(new LinkedHashSet<>(hole));
        Map<BlockCell, Integer> index = new HashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            index.put(cells.get(i), i);
        }
        int n = cells.size();
        boolean[] space = new boolean[n];
        boolean[] room = new boolean[n];
        Map<BlockCell, Neighbour> asked = new HashMap<>();
        boolean anySpace = false;
        boolean anyRoom = false;
        for (int i = 0; i < n; i++) {
            BlockCell cell = cells.get(i);
            for (int[] face : FACES) {
                BlockCell next = cell.offset(face[0], face[1], face[2]);
                if (index.containsKey(next)) {
                    continue;
                }
                Neighbour kind = asked.computeIfAbsent(next, c -> {
                    Neighbour answer = neighbour.apply(c);
                    return answer == null ? Neighbour.CLOSED : answer;
                });
                if (kind == Neighbour.SPACE) {
                    space[i] = true;
                } else if (kind == Neighbour.ROOM) {
                    room[i] = true;
                }
            }
            anySpace |= space[i];
            anyRoom |= room[i];
        }
        if (!anySpace || !anyRoom) {
            // Nothing to hold in: a crater, or a pocket with no way to space.
            return new BreachSealPlan(List.of(), cells);
        }
        boolean[] cut;
        if (n > MAX_CUT_CELLS) {
            cut = space.clone();
        } else {
            cut = minimumCut(cells, index, space, room);
        }
        List<BlockCell> seal = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (cut[i]) {
                seal.add(cells.get(i));
            }
        }
        return new BreachSealPlan(seal, outwardFrom(cells, index, cut));
    }

    /**
     * Vertex capacities by node splitting: cell {@code i} is {@code in = 2i} and {@code out = 2i + 1}, joined by an
     * arc of capacity one; source and sink are {@code 2n} and {@code 2n + 1}, joined to the cells touching space and
     * rooms by arcs no cut can take.
     */
    private static boolean[] minimumCut(List<BlockCell> cells, Map<BlockCell, Integer> index, boolean[] space,
            boolean[] room) {
        int n = cells.size();
        int source = 2 * n;
        int sink = 2 * n + 1;
        Graph graph = new Graph(2 * n + 2);
        int infinite = n + 1;
        for (int i = 0; i < n; i++) {
            graph.arc(2 * i, 2 * i + 1, 1);
            if (space[i]) {
                graph.arc(source, 2 * i, infinite);
            }
            if (room[i]) {
                graph.arc(2 * i + 1, sink, infinite);
            }
            BlockCell cell = cells.get(i);
            for (int[] face : FACES) {
                Integer j = index.get(cell.offset(face[0], face[1], face[2]));
                if (j != null) {
                    graph.arc(2 * i + 1, 2 * j, infinite);
                }
            }
        }
        // Edmonds-Karp: every augmenting path carries one unit, and there are at most n of them.
        int[] parentArc = new int[graph.nodes];
        while (true) {
            Arrays.fill(parentArc, -1);
            Deque<Integer> queue = new ArrayDeque<>();
            queue.add(source);
            parentArc[source] = -2;
            while (!queue.isEmpty() && parentArc[sink] == -1) {
                int at = queue.removeFirst();
                for (int arc = graph.first[at]; arc >= 0; arc = graph.next[arc]) {
                    int to = graph.to[arc];
                    if (graph.capacity[arc] > 0 && parentArc[to] == -1) {
                        parentArc[to] = arc;
                        queue.addLast(to);
                    }
                }
            }
            if (parentArc[sink] == -1) {
                break;
            }
            for (int at = sink; at != source; at = graph.to[parentArc[at] ^ 1]) {
                graph.capacity[parentArc[at]]--;
                graph.capacity[parentArc[at] ^ 1]++;
            }
        }
        // The cut nearest the source: cells whose "in" is still reachable from space and whose "out" is not.
        boolean[] reached = new boolean[graph.nodes];
        Deque<Integer> queue = new ArrayDeque<>();
        queue.add(source);
        reached[source] = true;
        while (!queue.isEmpty()) {
            int at = queue.removeFirst();
            for (int arc = graph.first[at]; arc >= 0; arc = graph.next[arc]) {
                int to = graph.to[arc];
                if (graph.capacity[arc] > 0 && !reached[to]) {
                    reached[to] = true;
                    queue.addLast(to);
                }
            }
        }
        boolean[] cut = new boolean[n];
        for (int i = 0; i < n; i++) {
            cut[i] = reached[2 * i] && !reached[2 * i + 1];
        }
        return cut;
    }

    /** The cells not in the seal, nearest the seal first (face steps through the hole); unreachable ones last. */
    private static List<BlockCell> outwardFrom(List<BlockCell> cells, Map<BlockCell, Integer> index, boolean[] cut) {
        int n = cells.size();
        int[] step = new int[n];
        Arrays.fill(step, -1);
        Deque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (cut[i]) {
                step[i] = 0;
                queue.add(i);
            }
        }
        List<BlockCell> order = new ArrayList<>();
        while (!queue.isEmpty()) {
            int i = queue.removeFirst();
            if (!cut[i]) {
                order.add(cells.get(i));
            }
            BlockCell cell = cells.get(i);
            for (int[] face : FACES) {
                Integer j = index.get(cell.offset(face[0], face[1], face[2]));
                if (j != null && step[j] < 0) {
                    step[j] = step[i] + 1;
                    queue.addLast(j);
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (step[i] < 0) {
                order.add(cells.get(i));
            }
        }
        return order;
    }

    /** @return the cells that hold the air in, filled first; empty when the hole reaches no room */
    public List<BlockCell> seal() {
        return seal;
    }

    /** @return every other cell of the hole, nearest the seal first */
    public List<BlockCell> fill() {
        return fill;
    }

    /**
     * The cells a field takes, seal first, then as much fill as {@code limit} allows.
     *
     * @param limit the most cells the field may hold
     * @return the cells, never more than {@code limit} unless the seal alone is larger
     */
    public List<BlockCell> cells(int limit) {
        List<BlockCell> cells = new ArrayList<>(seal);
        for (BlockCell cell : fill) {
            if (cells.size() >= limit) {
                break;
            }
            cells.add(cell);
        }
        return cells;
    }

    /** A residual graph in arc arrays: arc {@code a ^ 1} is the reverse of {@code a}. */
    private static final class Graph {
        final int nodes;
        final int[] first;
        int[] to = new int[64];
        int[] next = new int[64];
        int[] capacity = new int[64];
        int arcs;

        Graph(int nodes) {
            this.nodes = nodes;
            this.first = new int[nodes];
            Arrays.fill(first, -1);
        }

        void arc(int from, int target, int cap) {
            add(from, target, cap);
            add(target, from, 0);
        }

        private void add(int from, int target, int cap) {
            if (arcs == to.length) {
                to = Arrays.copyOf(to, arcs * 2);
                next = Arrays.copyOf(next, arcs * 2);
                capacity = Arrays.copyOf(capacity, arcs * 2);
            }
            to[arcs] = target;
            capacity[arcs] = cap;
            next[arcs] = first[from];
            first[from] = arcs;
            arcs++;
        }
    }
}
