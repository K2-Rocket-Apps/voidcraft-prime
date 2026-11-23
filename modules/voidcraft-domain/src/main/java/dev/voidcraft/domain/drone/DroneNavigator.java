package dev.voidcraft.domain.drone;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;

/**
 * Bounded A* over ship-local cells (spec section 12).
 *
 * <p><b>Budgets.</b> Every expanded node and every box read is charged to the requesting ship's per-tick budget
 * ({@link #SHIP_NODES_PER_TICK}) and to the server's ({@link #SERVER_NODES_PER_TICK}). A search that runs out of budget
 * is kept and resumed on a later tick, so one request never costs more than its share and a long search never starves
 * the rest. A search is abandoned as unreachable after {@link #MAX_NODES_PER_SEARCH} nodes or when it leaves its
 * bounding box (the two ends' box grown by {@link #SEARCH_MARGIN}).
 *
 * <p><b>Cache.</b> A found path is cached per (ship, from, target) with the revision of every box it crosses. A cache
 * hit re-reads those boxes; a box whose revision changed has the path's cells in it checked again, so a path through
 * a newly placed block is dropped and planned again, and an untouched one is reused at the cost of its box reads.
 */
public final class DroneNavigator {

    public static final int SHIP_NODES_PER_TICK = 2_000;
    public static final int SERVER_NODES_PER_TICK = 8_000;
    public static final int MAX_NODES_PER_SEARCH = 24_000;
    public static final int SEARCH_MARGIN = 16;
    public static final int MAX_CACHED = 256;
    public static final int MAX_SEARCHES = 64;
    /** What one box read is charged, in nodes. */
    public static final int BOX_COST = 4;

    /** One question: a path from a cell to any open cell within one cell of the target (the target itself too). */
    public record Request(ShipKey ship, BlockCell from, BlockCell target) {
        public Request {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(target, "target");
        }
    }

    /** An answer. */
    public sealed interface Plan permits Plan.Pending, Plan.Found, Plan.Unreachable {

        /** Out of budget this tick; ask again next tick. */
        record Pending() implements Plan {
        }

        /** A path of face-adjacent cells from {@code from} to a cell next to the target. */
        record Found(List<BlockCell> path) implements Plan {
            public Found {
                path = List.copyOf(path);
            }
        }

        /** No path; {@code unknownSeen} when unread cells may hide one and a later try may succeed. */
        record Unreachable(boolean unknownSeen) implements Plan {
        }
    }

    private static final Plan PENDING = new Plan.Pending();
    /** One node plus a first read of all six neighbours' boxes: the most one expansion can cost. */
    private static final int EXPANSION_WORST_CASE = 1 + 6 * BOX_COST;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final DroneAirspace airspace;
    private final Map<Request, Search> searches = new LinkedHashMap<>();
    private final LinkedHashMap<Request, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<ShipKey, Integer> shipUsed = new HashMap<>();
    private long budgetTick = Long.MIN_VALUE;
    private int serverUsed;
    private long nodesExpanded;
    private long cacheHits;

    public DroneNavigator(DroneAirspace airspace) {
        this.airspace = Objects.requireNonNull(airspace, "airspace");
    }

    /**
     * Plans, resumes or reuses one path within this tick's budgets.
     *
     * @param request the question
     * @param now this tick
     * @return the answer so far
     */
    public Plan plan(Request request, TickStamp now) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(now, "now");
        resetBudgets(now);
        if (near(request.from(), request.target())) {
            return new Plan.Found(List.of(request.from()));
        }
        Cached cached = cache.get(request);
        if (cached != null) {
            if (remaining(request.ship()) < cached.boxes.size() * BOX_COST) {
                return PENDING;
            }
            if (stillClear(request.ship(), cached, now)) {
                cacheHits++;
                return new Plan.Found(cached.path);
            }
            cache.remove(request);
        }
        Search search = searches.get(request);
        if (search == null) {
            if (searches.size() >= MAX_SEARCHES) {
                return PENDING;
            }
            search = new Search(request);
            searches.put(request, search);
        }
        Plan plan = search.run(now);
        if (!(plan instanceof Plan.Pending)) {
            searches.remove(request);
        }
        if (plan instanceof Plan.Found found) {
            cache.put(request, new Cached(found.path(), search.revisions(found.path())));
            while (cache.size() > MAX_CACHED) {
                Iterator<Request> eldest = cache.keySet().iterator();
                eldest.next();
                eldest.remove();
            }
        }
        return plan;
    }

    /**
     * Whether the rest of a path is still open, re-reading only the boxes it crosses. Used by a flying drone when it
     * enters a new box, so a block placed across its path stops it and it plans again.
     *
     * @param ship the carrier
     * @param path the path
     * @param fromIndex the first cell still ahead
     * @param now this tick
     * @return whether every cell ahead is open
     */
    public boolean clear(ShipKey ship, List<BlockCell> path, int fromIndex, TickStamp now) {
        Map<Long, DroneAirspace.Box> boxes = new HashMap<>();
        for (int i = Math.max(0, fromIndex); i < path.size(); i++) {
            BlockCell cell = path.get(i);
            DroneAirspace.Box box = boxes.computeIfAbsent(boxKey(cell), key -> airspace.read(ship, boxOf(cell), now));
            if (box.passage(cell) != DroneAirspace.Passage.OPEN) {
                return false;
            }
        }
        return true;
    }

    /** Forgets a retired ship's searches and paths. */
    public void forget(ShipKey ship) {
        searches.keySet().removeIf(request -> request.ship().equals(ship));
        cache.keySet().removeIf(request -> request.ship().equals(ship));
        shipUsed.remove(ship);
    }

    /** @return nodes this tick's searches have used on a ship */
    public int used(ShipKey ship) {
        return shipUsed.getOrDefault(ship, 0);
    }

    /** @return nodes used this tick server-wide */
    public int serverUsed() {
        return serverUsed;
    }

    /** @return every node ever expanded, for tests and status */
    public long nodesExpanded() {
        return nodesExpanded;
    }

    /** @return cache hits, for tests and status */
    public long cacheHits() {
        return cacheHits;
    }

    /** @return searches kept for a later tick */
    public int searchesInProgress() {
        return searches.size();
    }

    private void resetBudgets(TickStamp now) {
        if (now.tick() != budgetTick) {
            budgetTick = now.tick();
            serverUsed = 0;
            shipUsed.clear();
        }
    }

    private int remaining(ShipKey ship) {
        return Math.min(SHIP_NODES_PER_TICK - shipUsed.getOrDefault(ship, 0), SERVER_NODES_PER_TICK - serverUsed);
    }

    private void charge(ShipKey ship, int nodes) {
        shipUsed.merge(ship, nodes, Integer::sum);
        serverUsed += nodes;
    }

    private boolean stillClear(ShipKey ship, Cached cached, TickStamp now) {
        Map<Long, DroneAirspace.Box> fresh = new HashMap<>();
        for (Map.Entry<Long, Long> entry : cached.boxes.entrySet()) {
            DroneAirspace.Box box = airspace.read(ship, boxOfKey(entry.getKey()), now);
            charge(ship, BOX_COST);
            if (box.revision() != entry.getValue()) {
                fresh.put(entry.getKey(), box);
            }
        }
        if (fresh.isEmpty()) {
            return true;
        }
        for (BlockCell cell : cached.path) {
            DroneAirspace.Box box = fresh.get(boxKey(cell));
            if (box != null && box.passage(cell) != DroneAirspace.Passage.OPEN) {
                return false;
            }
        }
        fresh.forEach((key, box) -> cached.boxes.put(key, box.revision()));
        return true;
    }

    private static boolean near(BlockCell a, BlockCell b) {
        return Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.y() - b.y()) <= 1 && Math.abs(a.z() - b.z()) <= 1;
    }

    private static int heuristic(BlockCell cell, BlockCell target) {
        int dx = Math.max(0, Math.abs(cell.x() - target.x()) - 1);
        int dy = Math.max(0, Math.abs(cell.y() - target.y()) - 1);
        int dz = Math.max(0, Math.abs(cell.z() - target.z()) - 1);
        return dx + dy + dz;
    }

    static long boxKey(BlockCell cell) {
        long bx = Math.floorDiv(cell.x(), DroneAirspace.BOX_EDGE) & 0x1F_FFFFL;
        long by = Math.floorDiv(cell.y(), DroneAirspace.BOX_EDGE) & 0x1F_FFFFL;
        long bz = Math.floorDiv(cell.z(), DroneAirspace.BOX_EDGE) & 0x1F_FFFFL;
        return bx << 42 | by << 21 | bz;
    }

    static BlockRegion boxOf(BlockCell cell) {
        return boxOfKey(boxKey(cell));
    }

    static BlockRegion boxOfKey(long key) {
        int edge = DroneAirspace.BOX_EDGE;
        int bx = signed21(key >>> 42);
        int by = signed21(key >>> 21);
        int bz = signed21(key);
        BlockCell min = new BlockCell(bx * edge, by * edge, bz * edge);
        return BlockRegion.between(min, min.offset(edge - 1, edge - 1, edge - 1));
    }

    private static int signed21(long bits) {
        int value = (int) (bits & 0x1F_FFFFL);
        return value >= 0x10_0000 ? value - 0x20_0000 : value;
    }

    private static long pack(BlockCell cell) {
        return ((long) (cell.x() & 0x1F_FFFF)) << 42 | ((long) (cell.y() & 0x1F_FFFF)) << 21 | (cell.z() & 0x1F_FFFF);
    }

    private static BlockCell unpack(long key) {
        return new BlockCell(signed21(key >>> 42), signed21(key >>> 21), signed21(key));
    }

    private record Cached(List<BlockCell> path, Map<Long, Long> boxes) {
    }

    private final class Search {
        private final Request request;
        private final BlockRegion bounds;
        private final PriorityQueue<long[]> open = new PriorityQueue<>(
                (a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        private final Map<Long, Integer> cost = new HashMap<>();
        private final Map<Long, Long> parent = new HashMap<>();
        private final Map<Long, DroneAirspace.Box> boxes = new HashMap<>();
        private int expanded;
        private boolean unknownSeen;
        private long order;

        Search(Request request) {
            this.request = request;
            BlockCell a = request.from();
            BlockCell b = request.target();
            this.bounds = BlockRegion.between(
                    new BlockCell(Math.min(a.x(), b.x()) - SEARCH_MARGIN, Math.min(a.y(), b.y()) - SEARCH_MARGIN,
                            Math.min(a.z(), b.z()) - SEARCH_MARGIN),
                    new BlockCell(Math.max(a.x(), b.x()) + SEARCH_MARGIN, Math.max(a.y(), b.y()) + SEARCH_MARGIN,
                            Math.max(a.z(), b.z()) + SEARCH_MARGIN));
            long start = pack(a);
            cost.put(start, 0);
            open.add(new long[] {heuristic(a, b), order++, start});
        }

        Plan run(TickStamp now) {
            ShipKey ship = request.ship();
            while (!open.isEmpty()) {
                if (remaining(ship) < EXPANSION_WORST_CASE) {
                    return PENDING;
                }
                long[] head = open.poll();
                long key = head[2];
                BlockCell cell = unpack(key);
                int g = cost.get(key);
                if (head[0] > g + heuristic(cell, request.target())) {
                    continue;
                }
                charge(ship, 1);
                nodesExpanded++;
                if (++expanded > MAX_NODES_PER_SEARCH) {
                    return new Plan.Unreachable(unknownSeen);
                }
                if (near(cell, request.target())) {
                    return new Plan.Found(walkBack(key));
                }
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    if (!bounds.contains(next)) {
                        continue;
                    }
                    long nextKey = pack(next);
                    int nextCost = g + 1;
                    Integer known = cost.get(nextKey);
                    if (known != null && known <= nextCost) {
                        continue;
                    }
                    DroneAirspace.Passage passage = passage(next, now);
                    if (passage == DroneAirspace.Passage.UNKNOWN) {
                        unknownSeen = true;
                    }
                    if (passage != DroneAirspace.Passage.OPEN) {
                        continue;
                    }
                    cost.put(nextKey, nextCost);
                    parent.put(nextKey, key);
                    open.add(new long[] {nextCost + heuristic(next, request.target()), order++, nextKey});
                }
            }
            return new Plan.Unreachable(unknownSeen);
        }

        private DroneAirspace.Passage passage(BlockCell cell, TickStamp now) {
            long boxKey = boxKey(cell);
            DroneAirspace.Box box = boxes.get(boxKey);
            if (box == null) {
                charge(request.ship(), BOX_COST);
                box = airspace.read(request.ship(), boxOfKey(boxKey), now);
                boxes.put(boxKey, box);
            }
            return box.passage(cell);
        }

        private List<BlockCell> walkBack(long end) {
            List<BlockCell> path = new ArrayList<>();
            Long at = end;
            while (at != null) {
                path.add(unpack(at));
                at = parent.get(at);
            }
            Collections.reverse(path);
            return path;
        }

        Map<Long, Long> revisions(List<BlockCell> path) {
            Map<Long, Long> revisions = new LinkedHashMap<>();
            for (BlockCell cell : path) {
                long key = boxKey(cell);
                DroneAirspace.Box box = boxes.get(key);
                revisions.put(key, box == null ? -1L : box.revision());
            }
            return revisions;
        }
    }
}
