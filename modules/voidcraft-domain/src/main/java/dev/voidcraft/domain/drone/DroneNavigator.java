package dev.voidcraft.domain.drone;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.function.Predicate;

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
 * hit re-reads the boxes intersecting the full class envelope. If any revision changed, the route is planned again.
 * Unchanged routes cost only those box reads.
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

    /** A work approach ends face-on, outside the target. A return ends at the exact bay mouth. */
    public record Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking,
            boolean limp) {
        public Request {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(grade, "grade");
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking) {
            this(ship, from, target, grade, docking, false);
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target) {
            this(ship, from, target, ComponentGrade.LIGHT, false);
        }

        int estimate(BlockCell cell) {
            int dx = Math.abs(cell.x() - target.x());
            int dy = Math.abs(cell.y() - target.y());
            int dz = Math.abs(cell.z() - target.z());
            if (docking) {
                return dx + dy + dz;
            }
            DroneEnvelope envelope = DroneEnvelope.of(grade, false);
            int h = (int) Math.ceil(envelope.workDistance(0));
            int v = (int) Math.ceil(envelope.workDistance(cell.y() >= target.y() ? 1 : -1));
            return Math.min(dy + Math.min(Math.abs(dx - h) + dz, dx + Math.abs(dz - h)),
                    dx + Math.abs(dy - v) + dz);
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
    /** One node plus all boxes touched by the six neighbours and their footprints: the most one expansion can cost. */
    private static final int EXPANSION_WORST_CASE = 1 + 8 * BOX_COST;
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
            Map<BlockCell, Long> revisions = search.revisions(found.path());
            if (revisions.size() * BOX_COST > SHIP_NODES_PER_TICK) {
                return plan; // a path too costly to revalidate in one tick cannot be reused
            }
            cache.put(request, new Cached(found.path(), revisions));
            while (cache.size() > MAX_CACHED) {
                Iterator<Request> eldest = cache.keySet().iterator();
                eldest.next();
                eldest.remove();
            }
        }
        return plan;
    }

    /** Checks every occupied voxel of a class envelope at a waypoint, including neighbouring section boxes. */
    public boolean clear(ShipKey ship, List<BlockCell> path, int fromIndex, TickStamp now) {
        Map<BlockCell, DroneAirspace.Box> boxes = new HashMap<>();
        for (int i = Math.max(0, fromIndex); i < path.size(); i++) {
            if (!clearCell(ship, path.get(i), ComponentGrade.LIGHT, boxes, now)) {
                return false;
            }
        }
        return true;
    }

    private final Map<ShipKey, Map<BlockCell, DroneAirspace.Box>> flightBoxes = new HashMap<>();

    boolean clearStep(ShipKey ship, BlockCell next, ComponentGrade grade, TickStamp now) {
        resetBudgets(now);
        return clearCell(ship, next, grade, flightBoxes.computeIfAbsent(ship, ignored -> new HashMap<>()), now);
    }

    /** Solid target itself, or a surviving edge beside an empty repair cell on the approached face. */
    Optional<BlockCell> support(ShipKey ship, BlockCell target, BlockCell station, TickStamp now) {
        resetBudgets(now);
        Map<BlockCell, DroneAirspace.Box> boxes = flightBoxes.computeIfAbsent(ship, ignored -> new HashMap<>());
        var targetState = cellState(ship, target, boxes, now);
        if (targetState == DroneAirspace.Passage.BLOCKED) {
            return Optional.of(target);
        }
        if (targetState == DroneAirspace.Passage.OPEN) {
            for (int[] face : FACES) {
                int normal = face[0] * (station.x() - target.x()) + face[1] * (station.y() - target.y())
                        + face[2] * (station.z() - target.z());
                if (normal == 0) {
                    BlockCell edge = target.offset(face[0], face[1], face[2]);
                    if (cellState(ship, edge, boxes, now) == DroneAirspace.Passage.BLOCKED) {
                        return Optional.of(edge);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private DroneAirspace.Passage cellState(ShipKey ship, BlockCell cell, Map<BlockCell, DroneAirspace.Box> boxes,
            TickStamp now) {
        DroneAirspace.Box box = boxes.computeIfAbsent(boxOrigin(cell),
                origin -> airspace.read(ship, boxAt(origin), now));
        return box.passage(cell);
    }

    /** Tests a flight segment or a taut bay retrieval line. Callers bound the reach to 32 m. */
    boolean clearSweep(ShipKey ship, ModelPoint from, ModelPoint to, ComponentGrade grade, TickStamp now) {
        return clearSweep(ship, from, to, DroneEnvelope.of(grade, false), now);
    }

    boolean clearSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope, TickStamp now) {
        resetBudgets(now);
        Map<BlockCell, DroneAirspace.Box> boxes = flightBoxes.computeIfAbsent(ship, ignored -> new HashMap<>());
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();
        int spans = Math.max(1, (int) Math.ceil(2 * Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)))));
        double r = envelope.radius;
        double x = from.x(), y = from.y(), z = from.z();
        for (int i = 1; i <= spans; i++) {
            double t = (double) i / spans;
            double nx = from.x() + dx * t, ny = from.y() + dy * t, nz = from.z() + dz * t;
            int maxX = (int) Math.ceil(Math.max(x, nx) + r) - 1;
            int maxY = (int) Math.ceil(Math.max(y, ny) + envelope.above) - 1;
            int maxZ = (int) Math.ceil(Math.max(z, nz) + r) - 1;
            for (int cx = (int) Math.floor(Math.min(x, nx) - r); cx <= maxX; cx++) {
                for (int cy = (int) Math.floor(Math.min(y, ny) - envelope.below); cy <= maxY; cy++) {
                    for (int cz = (int) Math.floor(Math.min(z, nz) - r); cz <= maxZ; cz++) {
                        double gapX = Math.max(0, Math.max(cx - Math.max(x, nx), Math.min(x, nx) - cx - 1));
                        double gapZ = Math.max(0, Math.max(cz - Math.max(z, nz), Math.min(z, nz) - cz - 1));
                        if (gapX * gapX + gapZ * gapZ >= r * r) {
                            continue;
                        }
                        BlockCell cell = new BlockCell(cx, cy, cz);
                        if (cellState(ship, cell, boxes, now) != DroneAirspace.Passage.OPEN) {
                            return false;
                        }
                    }
                }
            }
            x = nx;
            y = ny;
            z = nz;
        }
        return true;
    }

    private boolean clearCell(ShipKey ship, BlockCell centre, ComponentGrade grade,
            Map<BlockCell, DroneAirspace.Box> boxes, TickStamp now) {
        for (BlockCell offset : DroneEnvelope.of(grade, false).footprint) {
            BlockCell cell = centre.offset(offset.x(), offset.y(), offset.z());
            if (cellState(ship, cell, boxes, now) != DroneAirspace.Passage.OPEN) {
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
            flightBoxes.clear();
            searches.values().removeIf(search -> now.tick() - search.lastRequest > 100);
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
        for (Map.Entry<BlockCell, Long> entry : cached.boxes.entrySet()) {
            DroneAirspace.Box box = airspace.read(ship, boxAt(entry.getKey()), now);
            charge(ship, BOX_COST);
            if (box.revision() != entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    /** The fractional last approach leaves space for the turning body beside a vertical surface. */
    static ModelPoint workStation(BlockCell target, BlockCell staging, ComponentGrade grade) {
        int dx = Integer.compare(staging.x(), target.x()), dy = Integer.compare(staging.y(), target.y());
        int dz = Integer.compare(staging.z(), target.z());
        double d = DroneEnvelope.of(grade, false).workDistance(dy);
        ModelPoint centre = target.centreInModel();
        return new ModelPoint(centre.x() + dx * d, centre.y() + dy * d, centre.z() + dz * d);
    }

    /** Clearance for the turning body and deployed tools, up to the surface of the target. */
    boolean canWork(ShipKey ship, BlockCell target, ModelPoint station, ComponentGrade grade, TickStamp now) {
        resetBudgets(now);
        Map<BlockCell, DroneAirspace.Box> boxes = flightBoxes.computeIfAbsent(ship, ignored -> new HashMap<>());
        return workspace(target, station, grade,
                cell -> cellState(ship, cell, boxes, now) == DroneAirspace.Passage.OPEN);
    }

    private static boolean workspace(BlockCell target, ModelPoint station, ComponentGrade grade,
            Predicate<BlockCell> open) {
        double r = DroneEnvelope.of(grade, false).workingRadius;
        int nx = Double.compare(station.x(), target.x() + .5);
        int ny = Double.compare(station.y(), target.y() + .5);
        int nz = Double.compare(station.z(), target.z() + .5);
        for (int x = (int) Math.floor(station.x() - r); x < station.x() + r; x++) {
            double dx = Math.max(0, Math.abs(x + .5 - station.x()) - .5);
            for (int y = (int) Math.floor(station.y() - r); y < station.y() + r; y++) {
                double dy = Math.max(0, Math.abs(y + .5 - station.y()) - .5);
                for (int z = (int) Math.floor(station.z() - r); z < station.z() + r; z++) {
                    if ((x - target.x()) * nx + (y - target.y()) * ny + (z - target.z()) * nz <= 0) {
                        continue; // the contacted plane contains the repair area and may be solid
                    }
                    double dz = Math.max(0, Math.abs(z + .5 - station.z()) - .5);
                    if (dx * dx + dy * dy + dz * dz < r * r && !open.test(new BlockCell(x, y, z))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Rejoin the flight grid from a subcell pose, including a pose restored from disk midway through work. */
    BlockCell departure(ShipKey ship, ModelPoint pose, DroneEnvelope envelope, TickStamp now) {
        BlockCell cell = pose.containingCell();
        if (clearSweep(ship, pose, cell.centreInModel(), envelope, now)) {
            return cell;
        }
        for (int[] face : FACES) {
            BlockCell other = cell.offset(face[0], face[1], face[2]);
            if (clearSweep(ship, pose, other.centreInModel(), envelope, now)) {
                return other;
            }
        }
        return cell; // the search returns the physical reason if no neighbouring centre can be approached
    }

    private static BlockCell boxOrigin(BlockCell cell) {
        int edge = DroneAirspace.BOX_EDGE;
        return new BlockCell(Math.floorDiv(cell.x(), edge) * edge, Math.floorDiv(cell.y(), edge) * edge,
                Math.floorDiv(cell.z(), edge) * edge);
    }

    private static BlockRegion boxAt(BlockCell origin) {
        int extent = DroneAirspace.BOX_EDGE - 1;
        return BlockRegion.between(origin, origin.offset(extent, extent, extent));
    }

    private record Cached(List<BlockCell> path, Map<BlockCell, Long> boxes) {
    }

    private record Node(BlockCell cell, int score, int remaining, long order) {
    }

    private final class Search {
        private final Request request;
        private final BlockRegion bounds;
        private final PriorityQueue<Node> open = new PriorityQueue<>(
                Comparator.comparingInt(Node::score).thenComparingInt(Node::remaining).thenComparingLong(Node::order));
        private final Map<BlockCell, Integer> cost = new HashMap<>();
        private final Map<BlockCell, BlockCell> parent = new HashMap<>();
        private final Map<BlockCell, DroneAirspace.Box> boxes = new HashMap<>();
        private long lastRequest;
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
            cost.put(a, 0);
            int remaining = request.estimate(a);
            open.add(new Node(a, remaining, remaining, order++));
        }

        Plan run(TickStamp now) {
            lastRequest = now.tick();
            ShipKey ship = request.ship();
            while (!open.isEmpty()) {
                if (remaining(ship) < EXPANSION_WORST_CASE) {
                    return PENDING;
                }
                Node head = open.poll();
                BlockCell cell = head.cell();
                int g = cost.get(cell);
                if (head.score() > g + request.estimate(cell)) {
                    continue;
                }
                charge(ship, 1);
                nodesExpanded++;
                if (++expanded > MAX_NODES_PER_SEARCH) {
                    return new Plan.Unreachable(unknownSeen);
                }
                if (g == 0 && !passable(cell, now)) {
                    return new Plan.Unreachable(unknownSeen);
                }
                if (request.estimate(cell) == 0 && (request.docking() || workspace(request.target(),
                        workStation(request.target(), cell, request.grade()), request.grade(),
                        v -> openCell(v, now)))) {
                    return new Plan.Found(walkBack(cell));
                }
                for (int[] face : FACES) {
                    BlockCell next = cell.offset(face[0], face[1], face[2]);
                    if (!bounds.contains(next)) {
                        continue;
                    }
                    int nextCost = g + 1;
                    Integer known = cost.get(next);
                    if (known != null && known <= nextCost) {
                        continue;
                    }
                    if (!passable(next, now)) {
                        continue;
                    }
                    cost.put(next, nextCost);
                    parent.put(next, cell);
                    int remaining = request.estimate(next);
                    open.add(new Node(next, nextCost + remaining, remaining, order++));
                }
            }
            return new Plan.Unreachable(unknownSeen);
        }

        private boolean passable(BlockCell centre, TickStamp now) {
            for (BlockCell offset : DroneEnvelope.of(request.grade(), request.limp()).footprint) {
                BlockCell cell = centre.offset(offset.x(), offset.y(), offset.z());
                if (!request.docking() && cell.equals(request.target())) {
                    return false; // the route must also fit after the missing block has been restored
                }
                if (!openCell(cell, now)) {
                    return false;
                }
            }
            return true;
        }

        private boolean openCell(BlockCell cell, TickStamp now) {
            DroneAirspace.Box box = boxes.computeIfAbsent(boxOrigin(cell), origin -> {
                charge(request.ship(), BOX_COST);
                return airspace.read(request.ship(), boxAt(origin), now);
            });
            DroneAirspace.Passage passage = box.passage(cell);
            unknownSeen |= passage == DroneAirspace.Passage.UNKNOWN;
            return passage == DroneAirspace.Passage.OPEN;
        }

        private List<BlockCell> walkBack(BlockCell end) {
            List<BlockCell> path = new ArrayList<>();
            for (BlockCell at = end; at != null; at = parent.get(at)) {
                path.add(at);
            }
            Collections.reverse(path);
            return path;
        }

        Map<BlockCell, Long> revisions(List<BlockCell> path) {
            Map<BlockCell, Long> revisions = new LinkedHashMap<>();
            for (BlockCell centre : path) {
                for (BlockCell offset : DroneEnvelope.of(request.grade(), request.limp()).footprint) {
                    BlockCell key = boxOrigin(centre.offset(offset.x(), offset.y(), offset.z()));
                    revisions.computeIfAbsent(key, k -> boxes.get(k).revision());
                }
            }
            if (!request.docking()) {
                BlockCell end = path.get(path.size() - 1);
                workspace(request.target(), workStation(request.target(), end, request.grade()), request.grade(),
                        cell -> {
                            BlockCell key = boxOrigin(cell);
                            revisions.computeIfAbsent(key, k -> boxes.get(k).revision());
                            return true;
                        });
            }
            return revisions;
        }
    }
}
