package dev.voidcraft.domain.drone;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Resumable ship-local navigation with fine approaches and swept, coarse hull-scale detours.
 *
 * <p>Every new box read and expanded node consumes both a ship/server budget and a request quantum. Geometry
 * dependencies are refreshed between search slices. Missing data and search limits are never proof of obstruction.
 * Routes contain ordinary face-adjacent cells; coarse edges are swept before they are expanded into those cells.
 */
public final class DroneNavigator {
    public static final int SHIP_NODES_PER_TICK = 2_000;
    public static final int SERVER_NODES_PER_TICK = 8_000;
    public static final int MAX_NODES_PER_SEARCH = 24_000;
    public static final int SEARCH_MARGIN = 16;
    public static final int MAX_CACHED = 256;
    public static final int MAX_SEARCHES = 64;
    public static final int BOX_COST = 4;
    public static final int MAX_TOTAL_NODES = 262_144;
    public static final int MAX_TOTAL_BOXES = 16_384;
    public static final int MAX_PATH_CELLS = 8_192;
    /** Eight physical bays have at most one shaft and one roof-pocket region each. */
    public static final int MAX_RESERVED_REGIONS = 16;
    private static final int INITIAL_NODES = 4_000;
    private static final int COARSE_STEP = 8;
    private static final int MAX_MARGIN = 256;
    private static final int MAX_BOXES_PER_SEARCH = 4_096;
    private static final int MAX_CACHED_PATH_CELLS = 65_536;
    private static final int SEARCH_IDLE_TICKS = 100;
    private static final int EXTERNAL_OBSTACLE_TICKS = 100;
    private static final int MAX_EXTERNAL_OBSTACLES = 64;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final int[][] AXIS_ORDERS = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
    private static final DroneAirframeBounds[] BODIES = bodies();

    /** Stable owner tokens isolate cancellations even when two drones happen to ask the same geometric question. */
    public record Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking,
            boolean limp, long ownerToken, Optional<BlockCell> restoredCell, List<BlockRegion> reservedRegions,
            List<ReservedSpace> reservedSpaces, Optional<ModelPoint> arrival) {
        public Request {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(grade, "grade");
            restoredCell = Objects.requireNonNull(restoredCell, "restoredCell");
            Objects.requireNonNull(reservedRegions, "reservedRegions");
            Objects.requireNonNull(reservedSpaces, "reservedSpaces");
            if (reservedRegions.size() + reservedSpaces.size() > MAX_RESERVED_REGIONS) {
                throw new IllegalArgumentException("too many reserved regions");
            }
            reservedRegions = List.copyOf(reservedRegions);
            reservedSpaces = List.copyOf(reservedSpaces);
            arrival = Objects.requireNonNull(arrival, "arrival");
            if (arrival.isPresent()) {
                ModelPoint point = arrival.orElseThrow();
                if (!docking || !Double.isFinite(point.x()) || !Double.isFinite(point.y())
                        || !Double.isFinite(point.z()) || Math.abs(point.x() - (target.x() + .5)) > .5
                        || Math.abs(point.y() - (target.y() + .5)) > .5
                        || Math.abs(point.z() - (target.z() + .5)) > .5) {
                    throw new IllegalArgumentException("physical arrival must lie within the docking target cell");
                }
            }
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking,
                boolean limp, long ownerToken, Optional<BlockCell> restoredCell) {
            this(ship, from, target, grade, docking, limp, ownerToken, restoredCell, List.of(), List.of(),
                    Optional.empty());
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking,
                boolean limp) {
            this(ship, from, target, grade, docking, limp, 0, Optional.empty());
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target, ComponentGrade grade, boolean docking) {
            this(ship, from, target, grade, docking, false);
        }

        public Request(ShipKey ship, BlockCell from, BlockCell target) {
            this(ship, from, target, ComponentGrade.LIGHT, false);
        }

        public Request ownedBy(long owner) {
            return new Request(ship, from, target, grade, docking, limp, owner, restoredCell, reservedRegions,
                    reservedSpaces, arrival);
        }

        public Request withBlockedCell(BlockCell cell) {
            return new Request(ship, from, target, grade, docking, limp, ownerToken, Optional.of(cell),
                    reservedRegions, reservedSpaces, arrival);
        }

        public Request avoiding(List<BlockRegion> regions) {
            return new Request(ship, from, target, grade, docking, limp, ownerToken, restoredCell, regions,
                    reservedSpaces, arrival);
        }

        /** Plans round bodies and claimed routes, which do not end on cell edges. */
        public Request avoidingSpaces(List<ReservedSpace> spaces) {
            return new Request(ship, from, target, grade, docking, limp, ownerToken, restoredCell, reservedRegions,
                    spaces, arrival);
        }

        public Request arrivingAt(ModelPoint position) {
            return new Request(ship, from, target, grade, docking, limp, ownerToken, restoredCell, reservedRegions,
                    reservedSpaces, Optional.of(position));
        }

        public Request startingAt(BlockCell position) {
            return new Request(ship, position, target, grade, docking, limp, ownerToken, restoredCell, reservedRegions,
                    reservedSpaces, arrival);
        }

        boolean reserves(ModelPoint from, ModelPoint to, DroneAirframeBounds body) {
            return reservedRegions.stream().anyMatch(region -> DroneTraffic.intersects(from, to, body, region))
                    || reservedSpaces.stream().anyMatch(space -> DroneTraffic.intersects(from, to, body, space));
        }

        ModelPoint position(BlockCell cell) {
            return cell.equals(target) ? arrival.orElseGet(cell::centreInModel) : cell.centreInModel();
        }

        int estimate(BlockCell cell) {
            int best = Integer.MAX_VALUE;
            for (BlockCell goal : goals()) {
                best = Math.min(best, distance(cell, goal));
            }
            return best;
        }

        List<BlockCell> goals() {
            if (docking) {
                return List.of(target);
            }
            List<BlockCell> goals = new ArrayList<>(6);
            DroneEnvelope envelope = DroneEnvelope.of(grade, false);
            for (int[] face : FACES) {
                int distance = (int) Math.ceil(envelope.workDistance(face[1]));
                goals.add(target.offset(face[0] * distance, face[1] * distance, face[2] * distance));
            }
            return goals;
        }

        Optional<BlockCell> obstacle() {
            return docking ? restoredCell : Optional.of(target);
        }
    }

    public enum WaitReason {
        BUDGET, AIRSPACE_UNKNOWN, GEOMETRY_CHANGED, SEARCH_EXPANDING, CAPACITY
    }

    public enum FailureReason {
        START_BLOCKED, NO_WORK_POSITION, NO_ROUTE, SEARCH_LIMIT
    }

    /** DEFERRED is a scheduling delay; UNKNOWN is an actual missing geometry answer. Both must hold position. */
    public enum Clearance {
        CLEAR, BLOCKED, UNKNOWN, DEFERRED
    }

    public sealed interface Plan permits Plan.Pending, Plan.Found, Plan.Unreachable {
        record Pending(WaitReason reason) implements Plan {
            public Pending {
                Objects.requireNonNull(reason, "reason");
            }

            public Pending() {
                this(WaitReason.BUDGET);
            }
        }

        record Found(List<BlockCell> path) implements Plan {
            public Found {
                path = List.copyOf(path);
            }
        }

        record Unreachable(FailureReason reason, boolean unknownSeen) implements Plan {
            public Unreachable {
                Objects.requireNonNull(reason, "reason");
            }

            public Unreachable(boolean unknownSeen) {
                this(FailureReason.NO_ROUTE, unknownSeen);
            }
        }
    }

    /** One bounded snapshot for console/debug use; it never exposes an unbounded search graph. */
    public record Diagnostics(long expanded, int frontier, int retainedNodes, int regionBoxes, int gridStep,
            int searchMargin, int validatedSegments, int routeLength, Optional<BlockCell> obstruction,
            Optional<WaitReason> waiting) {
    }

    private static final Deferred DEFERRED = new Deferred();
    private static final Limited LIMITED = new Limited();
    private static final AtCapacity AT_CAPACITY = new AtCapacity();
    private static final GeometryChanged GEOMETRY_CHANGED = new GeometryChanged();
    private final DroneAirspace airspace;
    private final Map<Request, Search> searches = new LinkedHashMap<>();
    private final LinkedHashMap<Request, Cached> cache = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<Request, Diagnostics> history = new LinkedHashMap<>(16, .75f, true);
    private final Map<ShipKey, Integer> shipUsed = new HashMap<>();
    private final Map<ShipKey, Map<BlockCell, DroneAirspace.Box>> flightBoxes = new HashMap<>();
    private final Map<ShipKey, Long> flightRevisions = new HashMap<>();
    private final Map<ShipKey, List<ExternalObstacle>> externalObstacles = new HashMap<>();
    private final LinkedHashMap<SnapshotKey, Boolean> snapshots = new LinkedHashMap<>(16, .75f, true);
    private final DroneSearchSchedule schedule = new DroneSearchSchedule();
    private long budgetTick = Long.MIN_VALUE;
    private int serverUsed;
    private int cachedPathCells;
    private long nodesExpanded;
    private long cacheHits;

    public DroneNavigator(DroneAirspace airspace) {
        this.airspace = Objects.requireNonNull(airspace, "airspace");
    }

    public Plan plan(Request request, TickStamp now) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(now, "now");
        resetBudgets(now);
        prepareShip(request.ship(), now);
        Cached cached = cache.get(request);
        if (cached != null) {
            int cost = cached.boxes.size() * BOX_COST;
            if (remaining(request) < cost) {
                return pending(request, WaitReason.BUDGET);
            }
            if (stillClear(request.ship(), cached, now, request)) {
                if (searches.size() >= MAX_SEARCHES && !searches.containsKey(request)) {
                    return pending(request, WaitReason.CAPACITY);
                }
                cacheHits++;
                Search validation = new Search(request, now);
                validation.completed = cached.path;
                searches.put(request, validation);
            }
            removeCached(request);
        }
        Search search = searches.get(request);
        if (search == null) {
            if (searches.size() >= MAX_SEARCHES || retainedNodes() >= MAX_TOTAL_NODES) {
                return pending(request, WaitReason.CAPACITY);
            }
            search = new Search(request, now);
            searches.put(request, search);
        }
        search.lastRequest = now.tick();
        if (schedule.available(request) <= 0) {
            return pending(request, WaitReason.BUDGET);
        }
        Plan result;
        try {
            result = search.run(now);
        } catch (Deferred ignored) {
            result = new Plan.Pending(search.hasUnknown() ? WaitReason.AIRSPACE_UNKNOWN : WaitReason.BUDGET);
        } catch (Limited ignored) {
            result = new Plan.Unreachable(FailureReason.SEARCH_LIMIT, false);
        } catch (AtCapacity ignored) {
            result = new Plan.Pending(WaitReason.CAPACITY);
        } catch (GeometryChanged ignored) {
            search.reset(now);
            result = new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
        }
        remember(request, search.diagnostics(result instanceof Plan.Pending wait ? Optional.of(wait.reason())
                : Optional.empty()));
        if (!(result instanceof Plan.Pending)) {
            searches.remove(request);
            search.releaseSnapshots();
            schedule.cancel(request);
        }
        if (result instanceof Plan.Found found) {
            Map<BlockCell, Long> revisions = search.revisions(found.path());
            if (revisions.size() * BOX_COST <= DroneSearchSchedule.QUANTUM) {
                cache.put(request, new Cached(found.path(), revisions));
                cachedPathCells += found.path().size();
                while (cache.size() > MAX_CACHED || cachedPathCells > MAX_CACHED_PATH_CELLS) {
                    removeCached(cache.keySet().iterator().next());
                }
            }
        }
        return result;
    }

    public Optional<Diagnostics> diagnostics(Request request) {
        return Optional.ofNullable(history.get(request));
    }

    public void cancel(Request request) {
        Search removed = searches.remove(request);
        if (removed != null) {
            removed.releaseSnapshots();
        }
        schedule.cancel(request);
    }

    public void forget(ShipKey ship) {
        List<Request> retiring = searches.keySet().stream().filter(r -> r.ship().equals(ship)).toList();
        retiring.forEach(this::cancel);
        List<Request> cached = cache.keySet().stream().filter(r -> r.ship().equals(ship)).toList();
        cached.forEach(this::removeCached);
        history.keySet().removeIf(r -> r.ship().equals(ship));
        shipUsed.remove(ship);
        flightBoxes.remove(ship);
        flightRevisions.remove(ship);
        externalObstacles.remove(ship);
        airspace.forget(ship);
    }

    public int used(ShipKey ship) {
        return shipUsed.getOrDefault(ship, 0);
    }

    public int serverUsed() {
        return serverUsed;
    }

    public long nodesExpanded() {
        return nodesExpanded;
    }

    public long cacheHits() {
        return cacheHits;
    }

    public int searchesInProgress() {
        return searches.size();
    }

    public int retainedNodes() {
        int count = 0;
        for (Search search : searches.values()) {
            count += search.cost.size();
        }
        return count;
    }

    public int retainedBoxes() {
        return snapshots.size();
    }

    public boolean clear(ShipKey ship, List<BlockCell> path, int fromIndex, TickStamp now) {
        for (int i = Math.max(0, fromIndex); i < path.size(); i++) {
            if (!clearStep(ship, path.get(i), ComponentGrade.LIGHT, now)) {
                return false;
            }
        }
        return true;
    }

    boolean clearStep(ShipKey ship, BlockCell next, ComponentGrade grade, TickStamp now) {
        return sweep(ship, next.centreInModel(), next.centreInModel(), grade, now) == Clearance.CLEAR;
    }

    boolean clearSweep(ShipKey ship, ModelPoint from, ModelPoint to, ComponentGrade grade, TickStamp now) {
        return sweep(ship, from, to, grade, now) == Clearance.CLEAR;
    }

    boolean clearSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope, TickStamp now) {
        return sweep(ship, from, to, envelope, now) == Clearance.CLEAR;
    }

    public Clearance sweep(ShipKey ship, ModelPoint from, ModelPoint to, ComponentGrade grade, TickStamp now) {
        return sweep(ship, from, to, DroneEnvelope.of(grade, false), now);
    }

    public DroneAirspace.PoseStep stabilizePose(ShipKey ship, ModelPoint pose, DroneAirframeBounds bounds,
            TickStamp now) {
        resetBudgets(now);
        prepareShip(ship, now);
        return airspace.stabilizePose(ship, pose, bounds, now);
    }

    public Clearance localSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope,
            TickStamp now) {
        resetBudgets(now);
        prepareShip(ship, now);
        if (Math.max(Math.abs(to.x() - from.x()), Math.max(Math.abs(to.y() - from.y()),
                Math.abs(to.z() - from.z()))) > 32) {
            return Clearance.DEFERRED;
        }
        try {
            return localSweep(ship, from, to, envelope, new FlightReader(ship, now), Optional.empty());
        } catch (Deferred ignored) {
            return Clearance.DEFERRED;
        }
    }

    Clearance sweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope, TickStamp now) {
        resetBudgets(now);
        prepareShip(ship, now);
        if (Math.max(Math.abs(to.x() - from.x()), Math.max(Math.abs(to.y() - from.y()),
                Math.abs(to.z() - from.z()))) > 32) {
            return Clearance.DEFERRED;
        }
        try {
            Clearance local = localSweep(ship, from, to, envelope, new FlightReader(ship, now), Optional.empty());
            if (local != Clearance.CLEAR) {
                return local;
            }
            DroneAirspace.Passage external = airspace.externalClearance(ship, from, to, body(envelope), now);
            if (external == DroneAirspace.Passage.BLOCKED) {
                rememberObstacle(ship, from, to, now);
                return Clearance.BLOCKED;
            }
            return external == DroneAirspace.Passage.UNKNOWN ? Clearance.UNKNOWN : Clearance.CLEAR;
        } catch (Deferred ignored) {
            return Clearance.DEFERRED;
        }
    }

    Optional<BlockCell> support(ShipKey ship, BlockCell target, BlockCell station, TickStamp now) {
        resetBudgets(now);
        FlightReader reader = new FlightReader(ship, now);
        try {
            DroneAirspace.Passage state = reader.box(target).passage(target);
            if (state == DroneAirspace.Passage.BLOCKED) {
                return Optional.of(target);
            }
            if (state == DroneAirspace.Passage.OPEN) {
                for (int[] face : FACES) {
                    int normal = face[0] * (station.x() - target.x()) + face[1] * (station.y() - target.y())
                            + face[2] * (station.z() - target.z());
                    BlockCell edge = target.offset(face[0], face[1], face[2]);
                    if (normal == 0 && reader.box(edge).passage(edge) == DroneAirspace.Passage.BLOCKED) {
                        return Optional.of(edge);
                    }
                }
            }
        } catch (Deferred ignored) {
            // The caller's work-clearance result distinguishes a deferred read before committing a repair.
        }
        return Optional.empty();
    }

    static ModelPoint workStation(BlockCell target, BlockCell staging, ComponentGrade grade) {
        int dx = Integer.compare(staging.x(), target.x()), dy = Integer.compare(staging.y(), target.y());
        int dz = Integer.compare(staging.z(), target.z());
        double distance = DroneEnvelope.of(grade, false).workDistance(dy);
        ModelPoint centre = target.centreInModel();
        return new ModelPoint(centre.x() + dx * distance, centre.y() + dy * distance,
                centre.z() + dz * distance);
    }

    boolean canWork(ShipKey ship, BlockCell target, ModelPoint station, ComponentGrade grade, TickStamp now) {
        return workClearance(ship, target, station, grade, now) == Clearance.CLEAR;
    }

    public Clearance workClearance(ShipKey ship, BlockCell target, ModelPoint station, ComponentGrade grade,
            TickStamp now) {
        resetBudgets(now);
        try {
            return workspace(target, station, grade, new FlightReader(ship, now));
        } catch (Deferred ignored) {
            return Clearance.DEFERRED;
        }
    }

    BlockCell departure(ShipKey ship, ModelPoint pose, DroneEnvelope envelope, TickStamp now) {
        BlockCell cell = pose.containingCell();
        if (sweep(ship, pose, cell.centreInModel(), envelope, now) == Clearance.CLEAR) {
            return cell;
        }
        for (int[] face : FACES) {
            BlockCell other = cell.offset(face[0], face[1], face[2]);
            if (sweep(ship, pose, other.centreInModel(), envelope, now) == Clearance.CLEAR) {
                return other;
            }
        }
        return cell;
    }

    /** A safe continuous escape must not round back into a reservation or treat a deferred read as blocked. */
    Optional<BlockCell> departureAvoiding(Request request, ModelPoint pose, TickStamp now) {
        return selectDeparture(request, pose, now).cell();
    }

    /** Keeps a proven blocked departure distinct from unavailable geometry or this tick's exhausted budget. */
    record Departure(Optional<BlockCell> cell, Clearance clearance) {
        Departure {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(clearance, "clearance");
            if (cell.isPresent() != (clearance == Clearance.CLEAR)) {
                throw new IllegalArgumentException("a clear departure needs exactly one selected cell");
            }
        }
    }

    Departure selectDeparture(Request request, ModelPoint pose, TickStamp now) {
        DroneEnvelope envelope = DroneEnvelope.of(request.grade(), request.limp());
        List<BlockCell> candidates = new ArrayList<>();
        BlockCell containing = pose.containingCell();
        candidates.add(containing);
        for (int[] face : FACES) {
            candidates.add(containing.offset(face[0], face[1], face[2]));
        }
        // A hold flush with two reservations is off the lattice twice: only a corner cell clears both.
        for (int corner = 0; corner < 27; corner++) {
            int dx = corner / 9 - 1, dy = corner / 3 % 3 - 1, dz = corner % 3 - 1;
            if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 1) {
                candidates.add(containing.offset(dx, dy, dz));
            }
        }
        Clearance unavailable = Clearance.BLOCKED;
        for (BlockCell candidate : candidates) {
            ModelPoint first = request.position(candidate);
            if (request.reserves(pose, first, body(envelope))) {
                continue;
            }
            Clearance clearance = sweep(request.ship(), pose, first, envelope, now);
            if (clearance == Clearance.CLEAR) {
                return new Departure(Optional.of(candidate), Clearance.CLEAR);
            }
            if (clearance == Clearance.DEFERRED
                    || clearance == Clearance.UNKNOWN && unavailable != Clearance.DEFERRED) {
                unavailable = clearance;
            }
        }
        return new Departure(Optional.empty(), unavailable);
    }

    private Plan pending(Request request, WaitReason reason) {
        Search search = searches.get(request);
        if (search != null) {
            remember(request, search.diagnostics(Optional.of(reason)));
        }
        return new Plan.Pending(reason);
    }

    private void remember(Request request, Diagnostics diagnostics) {
        history.put(request, diagnostics);
        while (history.size() > MAX_CACHED) {
            history.remove(history.keySet().iterator().next());
        }
    }

    private void resetBudgets(TickStamp now) {
        if (now.tick() == budgetTick) {
            return;
        }
        budgetTick = now.tick();
        serverUsed = 0;
        shipUsed.clear();
        flightBoxes.clear();
        List<Request> expired = searches.entrySet().stream()
                .filter(e -> now.tick() - e.getValue().lastRequest > SEARCH_IDLE_TICKS)
                .map(Map.Entry::getKey).toList();
        expired.forEach(this::cancel);
        externalObstacles.values().forEach(list -> list.removeIf(o -> now.tick() >= o.expires));
        externalObstacles.values().removeIf(List::isEmpty);
        schedule.begin(searches.keySet());
    }

    private int remaining(ShipKey ship) {
        return Math.min(SHIP_NODES_PER_TICK - shipUsed.getOrDefault(ship, 0), SERVER_NODES_PER_TICK - serverUsed);
    }

    private void prepareShip(ShipKey ship, TickStamp now) {
        long revision = airspace.revision(ship, now);
        Long previous = flightRevisions.put(ship, revision);
        if (revision >= 0 && previous != null && previous.longValue() != revision) {
            flightBoxes.remove(ship);
        }
    }

    private int remaining(Request request) {
        return Math.min(remaining(request.ship()), schedule.available(request));
    }

    private void charge(ShipKey ship, Request request, int amount) {
        int available = request == null ? remaining(ship) : remaining(request);
        if (available < amount) {
            throw DEFERRED;
        }
        shipUsed.merge(ship, amount, Integer::sum);
        serverUsed += amount;
        if (request != null) {
            schedule.charge(request, amount);
        }
    }

    private DroneAirspace.Box currentBox(ShipKey ship, BlockCell origin, TickStamp now, Request request) {
        Map<BlockCell, DroneAirspace.Box> shared = flightBoxes.computeIfAbsent(ship, ignored -> new HashMap<>());
        DroneAirspace.Box box = shared.get(origin);
        if (box == null) {
            charge(ship, request, BOX_COST);
            box = airspace.read(ship, boxAt(origin), now);
            shared.put(origin, box);
        }
        return box;
    }

    private boolean stillClear(ShipKey ship, Cached cached, TickStamp now, Request request) {
        if (externalObstacles.containsKey(ship)) {
            return false;
        }
        for (Map.Entry<BlockCell, Long> entry : cached.boxes.entrySet()) {
            if (currentBox(ship, entry.getKey(), now, request).revision() != entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    private void removeCached(Request request) {
        Cached old = cache.remove(request);
        if (old != null) {
            cachedPathCells -= old.path.size();
        }
    }

    private interface Reader {
        DroneAirspace.Box box(BlockCell cell);

        default void unknown(BlockCell cell) {
        }

        default void blocked(BlockCell cell) {
        }
    }

    private final class FlightReader implements Reader {
        private final ShipKey ship;
        private final TickStamp now;

        FlightReader(ShipKey ship, TickStamp now) {
            this.ship = ship;
            this.now = now;
            prepareShip(ship, now);
        }

        @Override
        public DroneAirspace.Box box(BlockCell cell) {
            return currentBox(ship, boxOrigin(cell), now, null);
        }
    }

    private static Clearance localSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope,
            Reader reader, Optional<BlockCell> restored) {
        return localSweep(ship, from, to, envelope, reader, restored, List.of(), List.of());
    }

    private static Clearance localSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope,
            Reader reader, Request request) {
        return localSweep(ship, from, to, envelope, reader, request.obstacle(), request.reservedRegions(),
                request.reservedSpaces());
    }

    private static Clearance localSweep(ShipKey ship, ModelPoint from, ModelPoint to, DroneEnvelope envelope,
            Reader reader, Optional<BlockCell> restored, List<BlockRegion> reserved, List<ReservedSpace> spaces) {
        DroneAirframeBounds body = body(envelope);
        for (ReservedSpace space : spaces) {
            if (DroneTraffic.intersects(from, to, body, space)) {
                reader.blocked(space.corner());
                return Clearance.BLOCKED;
            }
        }
        for (BlockRegion region : reserved) {
            if (DroneTraffic.intersects(from, to, body, region)) {
                reader.blocked(region.min());
                return Clearance.BLOCKED;
            }
        }
        if (restored.isPresent() && DroneCollision.sweep(from, to, body, restored.orElseThrow(),
                List.of(BlockCollisionBox.FULL_CELL))) {
            reader.blocked(restored.orElseThrow());
            return Clearance.BLOCKED;
        }
        int minX = (int) Math.floor(Math.min(from.x(), to.x()) - body.radius()) - 1;
        int minY = (int) Math.floor(Math.min(from.y(), to.y()) - body.below()) - 1;
        int minZ = (int) Math.floor(Math.min(from.z(), to.z()) - body.radius()) - 1;
        int maxX = (int) Math.ceil(Math.max(from.x(), to.x()) + body.radius());
        int maxY = (int) Math.ceil(Math.max(from.y(), to.y()) + body.above());
        int maxZ = (int) Math.ceil(Math.max(from.z(), to.z()) + body.radius());
        boolean unknown = false;
        // The one-cell ownership halo includes protruding collision boxes, such as a fence's 1.5-block height.
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    DroneAirspace.Box box = reader.box(cell);
                    DroneAirspace.Passage state = box.passage(cell);
                    if (state == DroneAirspace.Passage.UNKNOWN) {
                        unknown = true;
                        reader.unknown(cell);
                    } else if (state == DroneAirspace.Passage.BLOCKED
                            && DroneCollision.sweep(from, to, body, cell, box.collisionShape(cell))) {
                        reader.blocked(cell);
                        return Clearance.BLOCKED;
                    }
                }
            }
        }
        return unknown ? Clearance.UNKNOWN : Clearance.CLEAR;
    }

    private static Clearance workspace(BlockCell target, ModelPoint station, ComponentGrade grade, Reader reader) {
        double radius = DroneEnvelope.of(grade, false).workingRadius;
        int nx = Double.compare(station.x(), target.x() + .5);
        int ny = Double.compare(station.y(), target.y() + .5);
        int nz = Double.compare(station.z(), target.z() + .5);
        boolean unknown = false;
        for (int x = (int) Math.floor(station.x() - radius) - 1; x <= station.x() + radius; x++) {
            for (int y = (int) Math.floor(station.y() - radius) - 1; y <= station.y() + radius; y++) {
                for (int z = (int) Math.floor(station.z() - radius) - 1; z <= station.z() + radius; z++) {
                    if ((x - target.x()) * nx + (y - target.y()) * ny + (z - target.z()) * nz <= 0) {
                        continue;
                    }
                    BlockCell cell = new BlockCell(x, y, z);
                    DroneAirspace.Box box = reader.box(cell);
                    if (box.passage(cell) == DroneAirspace.Passage.UNKNOWN) {
                        unknown = true;
                        reader.unknown(cell);
                    } else {
                        for (BlockCollisionBox shape : box.collisionShape(cell)) {
                            double dx = Math.max(0, Math.max(x + shape.minX() - station.x(),
                                    station.x() - x - shape.maxX()));
                            double dy = Math.max(0, Math.max(y + shape.minY() - station.y(),
                                    station.y() - y - shape.maxY()));
                            double dz = Math.max(0, Math.max(z + shape.minZ() - station.z(),
                                    station.z() - z - shape.maxZ()));
                            if (dx * dx + dy * dy + dz * dz < radius * radius) {
                                reader.blocked(cell);
                                return Clearance.BLOCKED;
                            }
                        }
                    }
                }
            }
        }
        return unknown ? Clearance.UNKNOWN : Clearance.CLEAR;
    }

    private void rememberObstacle(ShipKey ship, ModelPoint from, ModelPoint to, TickStamp now) {
        List<ExternalObstacle> list = externalObstacles.computeIfAbsent(ship, ignored -> new ArrayList<>());
        list.removeIf(o -> o.from.equals(from.containingCell()) && o.to.equals(to.containingCell()));
        list.add(new ExternalObstacle(from.containingCell(), to.containingCell(),
                now.tick() + EXTERNAL_OBSTACLE_TICKS));
        if (list.size() > MAX_EXTERNAL_OBSTACLES) {
            list.remove(0);
        }
    }

    private boolean blockedExternally(ShipKey ship, BlockCell from, BlockCell to) {
        if (from.equals(to)) {
            return false; // A stopped drone may leave its last safe cell on another face.
        }
        for (ExternalObstacle obstacle : externalObstacles.getOrDefault(ship, List.of())) {
            BlockCell blocked = obstacle.to;
            if (!blocked.equals(from) && distance(from, blocked) + distance(blocked, to) == distance(from, to)) {
                return true;
            }
        }
        return false;
    }

    private static int distance(BlockCell a, BlockCell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    private static DroneAirframeBounds[] bodies() {
        DroneAirframeBounds[] bodies = new DroneAirframeBounds[DroneEnvelope.values().length];
        for (DroneEnvelope envelope : DroneEnvelope.values()) {
            bodies[envelope.ordinal()] = new DroneAirframeBounds(envelope.radius, envelope.below, envelope.above);
        }
        return bodies;
    }

    private static DroneAirframeBounds body(DroneEnvelope envelope) {
        return BODIES[envelope.ordinal()];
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

    /** A discarded complete snapshot keeps only its dependency identity, never 512 collision-cell references. */
    private record KnownBoxStamp(long revision) implements DroneAirspace.Box {
        @Override
        public DroneAirspace.Passage passage(BlockCell cell) {
            throw new IllegalStateException("A dependency stamp must be read again before checking a passage");
        }
    }

    private record SnapshotKey(Search search, BlockCell origin) {
    }

    private record ExternalObstacle(BlockCell from, BlockCell to, long expires) {
    }

    private record Node(BlockCell cell, int cost, int remaining, long order) {
        int score() {
            return cost + remaining;
        }
    }

    private static final class Deferred extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Deferred() {
            super(null, null, false, false);
        }
    }

    private static final class Limited extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Limited() {
            super(null, null, false, false);
        }
    }

    private static final class AtCapacity extends RuntimeException {
        private static final long serialVersionUID = 1L;

        AtCapacity() {
            super(null, null, false, false);
        }
    }

    private static final class GeometryChanged extends RuntimeException {
        private static final long serialVersionUID = 1L;

        GeometryChanged() {
            super(null, null, false, false);
        }
    }

    private final class Search implements Reader {
        private final Request request;
        private final DroneEnvelope envelope;
        private final List<BlockCell> goals;
        private final PriorityQueue<Node> open = new PriorityQueue<>(
                Comparator.comparingInt(Node::score).thenComparingInt(Node::remaining).thenComparingLong(Node::order));
        private final Map<BlockCell, Integer> cost = new HashMap<>();
        private final Map<BlockCell, BlockCell> parent = new HashMap<>();
        private final Map<BlockCell, DroneAirspace.Box> boxes = new LinkedHashMap<>();
        private final Map<BlockCell, Map<BlockCell, DroneAirspace.Passage>> unknown = new LinkedHashMap<>();
        private final Set<BlockCell> waitingNodes = new LinkedHashSet<>();
        private Iterator<BlockCell> checking;
        private BlockCell checkKey;
        private long checkedTick = Long.MIN_VALUE;
        private long lastRequest;
        private long totalExpanded;
        private long order;
        private int stage;
        private int margin = SEARCH_MARGIN;
        private int step = 1;
        private int expanded;
        private boolean touchedBoundary;
        private boolean waitingForGeometry;
        private boolean startChecked;
        private Node current;
        private int face;
        private BlockRegion bounds;
        private Optional<BlockRegion> knownHullBounds = Optional.empty();
        private BlockCell obstruction;
        private TickStamp now;
        private int goalIndex;
        private boolean goalPossible;
        private int unknownCells;
        private List<BlockCell> completed;
        private int validatedSegments;
        private final Map<BlockCell, Long> routeRevisions = new LinkedHashMap<>();
        private FailureReason pendingFailure;
        private List<BlockCell> failureDependencies = List.of();
        private int validatedFailureDependencies;
        private long failureGeneration;

        Search(Request request, TickStamp now) {
            this.request = request;
            this.envelope = DroneEnvelope.of(request.grade(), request.limp());
            this.goals = request.goals();
            this.lastRequest = now.tick();
            if (distance(request.from(), request.target()) > 96) {
                stage = 1;
                step = COARSE_STEP;
                margin = SEARCH_MARGIN * 2;
            }
            reset(now);
        }

        Diagnostics diagnostics(Optional<WaitReason> waiting) {
            return new Diagnostics(totalExpanded, open.size() + (current == null ? 0 : 1), cost.size(), boxes.size(),
                    step, margin, validatedSegments, completed == null ? 0 : completed.size(),
                    Optional.ofNullable(obstruction), waiting);
        }

        boolean hasUnknown() {
            return !unknown.isEmpty();
        }

        @Override
        public DroneAirspace.Box box(BlockCell cell) {
            BlockCell origin = boxOrigin(cell);
            DroneAirspace.Box box = boxes.get(origin);
            if (box == null || box instanceof KnownBoxStamp) {
                if (box == null && boxes.size() >= MAX_BOXES_PER_SEARCH) {
                    throw LIMITED;
                }
                DroneAirspace.Box fresh = currentBox(request.ship(), origin, now, request);
                if (box instanceof KnownBoxStamp && fresh.complete() && box.revision() != fresh.revision()) {
                    throw GEOMETRY_CHANGED;
                }
                if (!(box instanceof KnownBoxStamp) || fresh.complete()) {
                    retainSnapshot(origin, fresh);
                }
                box = fresh;
            }
            return box;
        }

        private void retainSnapshot(BlockCell origin, DroneAirspace.Box snapshot) {
            SnapshotKey key = new SnapshotKey(this, origin);
            if (snapshots.get(key) == null && snapshots.size() >= MAX_TOTAL_BOXES) {
                Iterator<SnapshotKey> eviction = snapshots.keySet().iterator();
                boolean freed = false;
                while (eviction.hasNext()) {
                    SnapshotKey old = eviction.next();
                    DroneAirspace.Box previous = old.search.boxes.get(old.origin);
                    if (previous.complete()) {
                        old.search.boxes.put(old.origin, new KnownBoxStamp(previous.revision()));
                        eviction.remove();
                        freed = true;
                        break;
                    }
                }
                if (!freed) {
                    throw AT_CAPACITY;
                }
            }
            boxes.put(origin, snapshot);
            snapshots.put(key, true);
        }

        private void releaseSnapshots() {
            for (BlockCell origin : boxes.keySet()) {
                snapshots.remove(new SnapshotKey(this, origin));
            }
        }

        @Override
        public void unknown(BlockCell cell) {
            Map<BlockCell, DroneAirspace.Passage> cells = unknown.computeIfAbsent(boxOrigin(cell),
                    ignored -> new LinkedHashMap<>());
            if (!cells.containsKey(cell)) {
                if (unknownCells >= MAX_NODES_PER_SEARCH) {
                    throw LIMITED;
                }
                cells.put(cell, DroneAirspace.Passage.UNKNOWN);
                unknownCells++;
            }
        }

        @Override
        public void blocked(BlockCell cell) {
            obstruction = cell;
        }

        private void reset(TickStamp tick) {
            now = tick;
            open.clear();
            cost.clear();
            parent.clear();
            releaseSnapshots();
            boxes.clear();
            unknown.clear();
            waitingNodes.clear();
            unknownCells = 0;
            checking = null;
            checkKey = null;
            checkedTick = tick.tick();
            current = null;
            completed = null;
            validatedSegments = 0;
            routeRevisions.clear();
            pendingFailure = null;
            failureDependencies = List.of();
            validatedFailureDependencies = 0;
            startChecked = false;
            goalIndex = 0;
            goalPossible = false;
            waitingForGeometry = false;
            touchedBoundary = false;
            expanded = 0;
            BlockCell a = request.from(), b = request.target();
            int minX = Math.min(a.x(), b.x()), minY = Math.min(a.y(), b.y()), minZ = Math.min(a.z(), b.z());
            int maxX = Math.max(a.x(), b.x()), maxY = Math.max(a.y(), b.y()), maxZ = Math.max(a.z(), b.z());
            Optional<BlockRegion> hull = Optional.empty();
            if (stage > 0) {
                knownHullBounds = airspace.bounds(request.ship(), tick).or(() -> knownHullBounds);
                hull = knownHullBounds;
            }
            if (hull.isPresent()) {
                BlockRegion extent = hull.orElseThrow();
                minX = Math.min(minX, extent.min().x());
                minY = Math.min(minY, extent.min().y());
                minZ = Math.min(minZ, extent.min().z());
                maxX = Math.max(maxX, extent.max().x());
                maxY = Math.max(maxY, extent.max().y());
                maxZ = Math.max(maxZ, extent.max().z());
            }
            bounds = BlockRegion.between(new BlockCell(minX - margin, minY - margin, minZ - margin),
                    new BlockCell(maxX + margin, maxY + margin, maxZ + margin));
            cost.put(a, 0);
            open.add(new Node(a, 0, estimate(a), order++));
        }

        private int estimate(BlockCell cell) {
            int estimate = Integer.MAX_VALUE;
            for (BlockCell goal : goals) {
                estimate = Math.min(estimate, distance(cell, goal));
            }
            return estimate;
        }

        private WaitReason refresh(TickStamp tick) {
            if (checkedTick == tick.tick()) {
                return null;
            }
            if (checking == null) {
                List<BlockCell> dependencies = new ArrayList<>(unknown.keySet());
                for (BlockCell origin : boxes.keySet()) {
                    if (!unknown.containsKey(origin)) {
                        dependencies.add(origin);
                    }
                }
                checking = dependencies.iterator();
            }
            int slice = 0;
            while (checkKey != null || checking.hasNext()) {
                if (checkKey == null) {
                    checkKey = checking.next();
                }
                DroneAirspace.Box before = boxes.get(checkKey);
                DroneAirspace.Box after = currentBox(request.ship(), checkKey, tick, request);
                slice += BOX_COST;
                boolean changed = after.complete() && before.complete() && before.revision() != after.revision();
                boolean learned = false;
                if (after.complete()) {
                    if (!before.complete()) {
                        changed = knownGeometryChanged(before, after, checkKey);
                        learned = true;
                    }
                    for (BlockCell cell : unknown.getOrDefault(checkKey, Map.of()).keySet()) {
                        learned |= after.passage(cell) != DroneAirspace.Passage.UNKNOWN;
                    }
                }
                if (after.complete()) {
                    retainSnapshot(checkKey, after);
                    Map<BlockCell, DroneAirspace.Passage> old = unknown.get(checkKey);
                    if (old != null) {
                        Iterator<BlockCell> unresolved = old.keySet().iterator();
                        while (unresolved.hasNext()) {
                            if (after.passage(unresolved.next()) != DroneAirspace.Passage.UNKNOWN) {
                                unresolved.remove();
                                unknownCells--;
                            }
                        }
                        if (old.isEmpty()) {
                            unknown.remove(checkKey);
                        }
                    }
                }
                // Losing a cache entry or this tick's read allowance is not a changed hull. Retain stronger
                // speculative knowledge; final route validation and live sweeps still require current answers.
                checkKey = null;
                if (changed) {
                    reset(tick);
                    return WaitReason.GEOMETRY_CHANGED;
                }
                if (learned) {
                    resumeKnowledge(tick);
                    // The retained graph resumes on its next scheduling slice. Readiness alone is not a replan.
                    return hasUnknown() ? WaitReason.AIRSPACE_UNKNOWN : WaitReason.BUDGET;
                }
                if (slice >= 16 * BOX_COST && checking.hasNext()) {
                    // Rotate through dependencies while still making forward progress. A complete route is
                    // separately revalidated before publication, so these background reads need not freeze A*.
                    checkedTick = tick.tick();
                    return null;
                }
            }
            checking = null;
            checkedTick = tick.tick();
            return null;
        }

        private boolean knownGeometryChanged(DroneAirspace.Box before, DroneAirspace.Box after, BlockCell origin) {
            for (int x = 0; x < DroneAirspace.BOX_EDGE; x++) {
                for (int y = 0; y < DroneAirspace.BOX_EDGE; y++) {
                    for (int z = 0; z < DroneAirspace.BOX_EDGE; z++) {
                        BlockCell cell = origin.offset(x, y, z);
                        DroneAirspace.Passage old = before.passage(cell);
                        DroneAirspace.Passage fresh = after.passage(cell);
                        if (old != DroneAirspace.Passage.UNKNOWN && fresh != DroneAirspace.Passage.UNKNOWN
                                && (old != fresh || old == DroneAirspace.Passage.BLOCKED
                                && !before.collisionShape(cell).equals(after.collisionShape(cell)))) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        private void resumeKnowledge(TickStamp tick) {
            for (BlockCell cell : waitingNodes) {
                Integer known = cost.get(cell);
                if (known != null) {
                    if (open.size() >= MAX_NODES_PER_SEARCH) {
                        throw LIMITED;
                    }
                    open.add(new Node(cell, known, estimate(cell), order++));
                }
            }
            waitingNodes.clear();
            waitingForGeometry = false;
            startChecked = false;
            goalIndex = 0;
            goalPossible = false;
            checking = null;
            checkKey = null;
            checkedTick = tick.tick();
        }

        Plan run(TickStamp tick) {
            now = tick;
            if (completed != null) {
                return validateRoute();
            }
            if (pendingFailure != null) {
                return validateFailure();
            }
            WaitReason refreshed = refresh(tick);
            if (refreshed != null) {
                return new Plan.Pending(refreshed);
            }
            if (waitingForGeometry) {
                return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
            }
            if (!startChecked) {
                Clearance start = edge(request.from(), request.from());
                if (start == Clearance.UNKNOWN) {
                    waitingForGeometry = true;
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                if (start == Clearance.BLOCKED) {
                    return failure(FailureReason.START_BLOCKED);
                }
                startChecked = true;
            }
            while (goalIndex < goals.size()) {
                BlockCell goal = goals.get(goalIndex);
                Clearance clearance = edge(goal, goal);
                if (clearance == Clearance.CLEAR && goalClear(goal)) {
                    goalPossible = true;
                }
                goalIndex++;
            }
            if (!goalPossible) {
                if (hasUnknown()) {
                    waitingForGeometry = true;
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                return failure(FailureReason.NO_WORK_POSITION);
            }
            while (current != null || !open.isEmpty()) {
                if (current == null) {
                    charge(request.ship(), request, 1);
                    current = open.poll();
                    if (current.cost() != cost.get(current.cell())) {
                        current = null;
                        continue;
                    }
                    expanded++;
                    totalExpanded++;
                    nodesExpanded++;
                    face = -1;
                }
                BlockCell cell = current.cell();
                if (face == -1) {
                    if (estimate(cell) == 0 && goalClear(cell)) {
                        completed = walkBack(cell);
                        return validateRoute();
                    }
                    if (estimate(cell) == 0 && hasUnknown()) {
                        waitingNodes.add(cell);
                    }
                    if (step > 1 && estimate(cell) <= COARSE_STEP * 2 + 3) {
                        List<BlockCell> connector = connector(cell);
                        if (connector != null) {
                            List<BlockCell> path = walkBack(cell);
                            path.addAll(connector.subList(1, connector.size()));
                            if (path.size() > MAX_PATH_CELLS) {
                                throw LIMITED;
                            }
                            completed = path;
                            return validateRoute();
                        }
                        if (hasUnknown()) {
                            waitingNodes.add(cell);
                        }
                    }
                    face = 0;
                }
                while (face < FACES.length) {
                    int[] direction = FACES[face];
                    BlockCell next = cell.offset(direction[0] * step, direction[1] * step, direction[2] * step);
                    if (!bounds.contains(next)) {
                        touchedBoundary = true;
                        face++;
                        continue;
                    }
                    int nextCost = current.cost() + step;
                    if (cost.getOrDefault(next, Integer.MAX_VALUE) <= nextCost) {
                        face++;
                        continue;
                    }
                    Clearance clear = edge(cell, next);
                    if (clear == Clearance.CLEAR) {
                        if (cost.size() >= MAX_NODES_PER_SEARCH || open.size() >= MAX_NODES_PER_SEARCH
                                || retainedNodes() >= MAX_TOTAL_NODES) {
                            return advance();
                        }
                        cost.put(next, nextCost);
                        parent.put(next, cell);
                        open.add(new Node(next, nextCost, estimate(next), order++));
                    }
                    face++;
                }
                current = null;
                if (expanded >= (stage == 0 ? INITIAL_NODES : MAX_NODES_PER_SEARCH)) {
                    return advance();
                }
            }
            if (hasUnknown()) {
                waitingForGeometry = true;
                return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
            }
            if (touchedBoundary) {
                return advance();
            }
            if (stage == 1) {
                stage = 2; // A coarse lattice can miss a narrow exit or a turn closer than eight cells.
                step = 1;
                reset(now);
                return new Plan.Pending(WaitReason.SEARCH_EXPANDING);
            }
            return failure(FailureReason.NO_ROUTE);
        }

        private Plan failure(FailureReason reason) {
            pendingFailure = reason;
            failureDependencies = List.copyOf(boxes.keySet());
            validatedFailureDependencies = 0;
            failureGeneration = airspace.revision(request.ship(), now);
            return validateFailure();
        }

        private Plan validateFailure() {
            // Old complete snapshots may guide speculative expansion through a temporary cache/read miss.
            // They cannot establish a negative result while the current geometry is unavailable.
            long generation = airspace.revision(request.ship(), now);
            if (generation >= 0 && generation != failureGeneration) {
                validatedFailureDependencies = 0;
                failureGeneration = generation;
            }
            while (validatedFailureDependencies < failureDependencies.size()) {
                BlockCell origin = failureDependencies.get(validatedFailureDependencies);
                DroneAirspace.Box before = boxes.get(origin);
                DroneAirspace.Box after = currentBox(request.ship(), origin, now, request);
                if (!after.complete()) {
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                boolean changed = before.complete() ? before.revision() != after.revision()
                        : knownGeometryChanged(before, after, origin);
                if (changed) {
                    reset(now);
                    return new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
                }
                validatedFailureDependencies++;
            }
            return new Plan.Unreachable(pendingFailure, false);
        }

        private Plan advance() {
            if (hasUnknown()) {
                waitingForGeometry = true;
                return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
            }
            if (stage == 0) {
                stage = 1;
                step = COARSE_STEP;
                margin = SEARCH_MARGIN * 2;
            } else if (stage == 1) {
                knownHullBounds = airspace.bounds(request.ship(), now).or(() -> knownHullBounds);
                boolean extentGrew = knownHullBounds.filter(hull ->
                        !bounds.contains(hull.min().offset(-margin, -margin, -margin))
                                || !bounds.contains(hull.max().offset(margin, margin, margin))).isPresent();
                if (extentGrew) {
                    // A budget-delayed hull extent was not part of the earlier coarse envelope. Its arrival
                    // widens that coarse search before a fine fallback can spend its node allowance inside it.
                    reset(now);
                    return new Plan.Pending(WaitReason.SEARCH_EXPANDING);
                }
                if (margin < MAX_MARGIN && knownHullBounds.isEmpty()) {
                    margin *= 2;
                } else {
                    stage = 2;
                    step = 1;
                }
            } else {
                return new Plan.Unreachable(FailureReason.SEARCH_LIMIT, false);
            }
            reset(now);
            return new Plan.Pending(WaitReason.SEARCH_EXPANDING);
        }

        private Clearance edge(BlockCell from, BlockCell to) {
            if (blockedExternally(request.ship(), request.position(from).containingCell(),
                    request.position(to).containingCell())) {
                obstruction = to;
                return Clearance.BLOCKED;
            }
            Clearance result = localSweep(request.ship(), request.position(from), request.position(to), envelope,
                    this, request);
            if (result == Clearance.UNKNOWN && cost.containsKey(from)) {
                waitingNodes.add(from);
            }
            return result;
        }

        private boolean goalClear(BlockCell cell) {
            if (request.docking()) {
                return true;
            }
            ModelPoint station = workStation(request.target(), cell, request.grade());
            return !blockedExternally(request.ship(), cell, station.containingCell())
                    && localSweep(request.ship(), cell.centreInModel(), station, envelope, this, request)
                    == Clearance.CLEAR
                    && workspace(request.target(), station, request.grade(), this) == Clearance.CLEAR;
        }

        private List<BlockCell> connector(BlockCell from) {
            for (BlockCell goal : goals) {
                if (distance(from, goal) > COARSE_STEP * 2 + 3) {
                    continue;
                }
                for (int[] axes : AXIS_ORDERS) {
                    List<BlockCell> path = new ArrayList<>();
                    path.add(from);
                    BlockCell at = from;
                    boolean clear = true;
                    for (int axis : axes) {
                        int dx = axis == 0 ? goal.x() - at.x() : 0;
                        int dy = axis == 1 ? goal.y() - at.y() : 0;
                        int dz = axis == 2 ? goal.z() - at.z() : 0;
                        BlockCell next = at.offset(dx, dy, dz);
                        if (edge(at, next) != Clearance.CLEAR) {
                            clear = false;
                            break;
                        }
                        appendAxis(path, at, next);
                        at = next;
                    }
                    if (clear && goalClear(goal)) {
                        return path;
                    }
                }
            }
            return null;
        }

        private List<BlockCell> walkBack(BlockCell end) {
            List<BlockCell> skeleton = new ArrayList<>();
            for (BlockCell at = end; at != null; at = parent.get(at)) {
                skeleton.add(at);
                if (skeleton.size() > MAX_PATH_CELLS) {
                    throw LIMITED;
                }
            }
            Collections.reverse(skeleton);
            List<BlockCell> path = new ArrayList<>();
            path.add(skeleton.get(0));
            for (int i = 1; i < skeleton.size(); i++) {
                appendAxis(path, skeleton.get(i - 1), skeleton.get(i));
                if (path.size() > MAX_PATH_CELLS) {
                    throw LIMITED;
                }
            }
            return path;
        }

        Map<BlockCell, Long> revisions(List<BlockCell> path) {
            return Map.copyOf(routeRevisions);
        }

        private Plan validateRoute() {
            Reader reader = new Reader() {
                @Override
                public DroneAirspace.Box box(BlockCell cell) {
                    BlockCell origin = boxOrigin(cell);
                    DroneAirspace.Box current = currentBox(request.ship(), origin, now, request);
                    routeRevisions.put(origin, current.revision());
                    return current;
                }

                @Override
                public void blocked(BlockCell cell) {
                    obstruction = cell;
                }
            };
            while (validatedSegments < completed.size()) {
                charge(request.ship(), request, 1);
                BlockCell from = completed.get(Math.max(0, validatedSegments - 1));
                BlockCell to = completed.get(validatedSegments);
                Clearance local = localSweep(request.ship(), request.position(from), request.position(to),
                        envelope, reader, request);
                if (local == Clearance.UNKNOWN) {
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                if (local == Clearance.BLOCKED) {
                    reset(now);
                    return new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
                }
                DroneAirspace.Passage external = airspace.externalClearance(request.ship(), request.position(from),
                        request.position(to), body(envelope), now);
                if (external == DroneAirspace.Passage.UNKNOWN) {
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                if (external == DroneAirspace.Passage.BLOCKED) {
                    rememberObstacle(request.ship(), request.position(from), request.position(to), now);
                    if (validatedSegments == 0) {
                        return new Plan.Unreachable(FailureReason.START_BLOCKED, false);
                    }
                    reset(now);
                    return new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
                }
                validatedSegments++;
            }
            if (!request.docking()) {
                BlockCell end = completed.get(completed.size() - 1);
                ModelPoint station = workStation(request.target(), end, request.grade());
                Clearance work = workspace(request.target(), station, request.grade(), reader);
                Clearance approach = localSweep(request.ship(), end.centreInModel(), station,
                        envelope, reader, request);
                if (work == Clearance.UNKNOWN || approach == Clearance.UNKNOWN) {
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                if (work == Clearance.BLOCKED || approach == Clearance.BLOCKED) {
                    reset(now);
                    return new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
                }
                DroneAirspace.Passage external = airspace.externalClearance(request.ship(), end.centreInModel(),
                        station, body(envelope), now);
                if (external == DroneAirspace.Passage.UNKNOWN) {
                    return new Plan.Pending(WaitReason.AIRSPACE_UNKNOWN);
                }
                if (external == DroneAirspace.Passage.BLOCKED) {
                    rememberObstacle(request.ship(), end.centreInModel(), station, now);
                    reset(now);
                    return new Plan.Pending(WaitReason.GEOMETRY_CHANGED);
                }
            }
            return new Plan.Found(completed);
        }
    }

    private static void appendAxis(List<BlockCell> path, BlockCell from, BlockCell to) {
        int dx = Integer.compare(to.x(), from.x()), dy = Integer.compare(to.y(), from.y());
        int dz = Integer.compare(to.z(), from.z());
        BlockCell at = from;
        while (!at.equals(to)) {
            at = at.offset(dx, dy, dz);
            path.add(at);
        }
    }
}
