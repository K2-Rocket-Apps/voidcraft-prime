package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.domain.surface.SurfaceFreshness;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToDoubleBiFunction;

/** Server-side P1 ingestion and P3 contact discovery. No result authorizes a gameplay change. */
public final class CollisionWitnessTracker {
    static final int MAX_PAIR_CHECKS = 2_048;
    static final int MAX_PAIRS = 128;
    static final int MAX_PATCHES_PER_PAIR = 128;
    static final int MAX_TESTS = 16_384;
    private static final int MAX_CELL_PAIRS = MAX_TESTS * 4;
    static final int MAX_QUERY_CELLS = 32_768;
    static final int MAX_TERRAIN_SECTIONS = 8_192;
    /**
     * The most physics steps one server tick's budget covers: {@link #MAX_TESTS} and {@link #MAX_QUERY_CELLS} are per
     * step, and a lagging server drains two or three steps a tick (the live Endeavour drop of Issue #651 ran out of a
     * per-tick budget on its second step). A tick never spends more than this many steps' budgets.
     */
    static final int MAX_STEPS_BUDGETED = 4;
    private static final long MAX_AGE_NANOS = 1_500_000_000L;
    private static final double MAX_PREFETCH_METRES = 60;
    private static final double SIMULTANEOUS_FRACTION_TOLERANCE = 0.0001;
    private static final double MAX_TELEPORT_SLACK_METRES = 0.10;
    private static final double CONTACT_REACH_SLOP_METRES = 0.015;
    private static final double MIN_SWEEP_SPEED = 0.05;
    private static final double MIN_WALL_SPEED = 30;
    private static final int MAX_OUTPUTS = 512;

    public enum Classification { VALIDATED, UNCERTAIN_DEFERRED, NEAR_MISS, NON_DAMAGING_REST, UNAVAILABLE }

    public enum Reason {
        MEASURED, OUT_OF_ENVELOPE, NO_RESPONSE, UNEXPLAINED_RESPONSE, BODY_FROZEN, LOAD_FREEZE, STALE_INCARNATION,
        STALE_FRAME, STEP_GAP, TELEPORTED, UNLOADED, CROSS_DIMENSION, HIGH_ANGULAR_SPEED, MISSING_PHYSICS,
        INITIAL_OVERLAP, SWEEP_UNRESOLVED, PARTIAL_SHAPE, UNMODELLED_FORCES, BUDGET, OVERRUN, TOUCHING, SEPARATED,
        SUPPORT_LOST, SLEEPING, UNREACHED_GEOMETRY,
        /** Issue #676 (C9): a hull sliding on supporting ground: no new contact, measured slip and support. */
        SLIDING,
        /** A removal invalidated the sample without evidence of a teleport. */
        HULL_REMOVED
    }

    public record Result(Classification classification, Reason reason, long callback, ShipHandle bodyA,
            Optional<ShipHandle> shipB, Optional<CollisionWitness> witness) { }

    public record Report(List<Result> results, Map<Reason, Integer> counts, int candidatePairs, int sweptTests,
            int cellsRead, long maxAgeNanos, long gameNanos, List<Long> physicsCaptureCostsNanos, int ringHighWater,
            long ringDropped, List<Pose> poses) {
        public Report {
            results = List.copyOf(results);
            counts = Map.copyOf(counts);
            physicsCaptureCostsNanos = List.copyOf(physicsCaptureCostsNanos);
            poses = List.copyOf(poses);
        }
    }

    /**
     * Where a {@linkplain #watch watched} ship was after one physics step the tracker checked with continuity
     * (Issue #647: the contact episode book judges separation from these, never from the absence of a result).
     */
    public record Pose(DimensionKey dimension, long callback, long dimensionStep, ShipHandle ship, ShipFrame frame,
            boolean separationOnly, boolean terrainClear, Optional<WorldAabb> hull) {
        public Pose(DimensionKey dimension, long callback, long dimensionStep, ShipHandle ship, ShipFrame frame,
                boolean separationOnly, boolean terrainClear) {
            this(dimension, callback, dimensionStep, ship, frame, separationOnly, terrainClear, Optional.empty());
        }

        public Pose(DimensionKey dimension, long callback, long dimensionStep, ShipHandle ship, ShipFrame frame,
                boolean separationOnly) {
            this(dimension, callback, dimensionStep, ship, frame, separationOnly, false);
        }

        public Pose(DimensionKey dimension, long callback, long dimensionStep, ShipHandle ship, ShipFrame frame) {
            this(dimension, callback, dimensionStep, ship, frame, false);
        }
    }

    /**
     * The most poses one report carries: every body of every step a drain can hold, so watching never truncates and
     * no watched ship is starved of the consecutive poses separation needs.
     */
    public static final int MAX_POSES = CollisionStepRing.MAX_DRAIN * CollisionStepRing.MAX_BODIES;

    private record Body(CollisionStepRing.Body before, CollisionStepRing.Body after, BlockRegion extent,
            CollisionSweep.Motion motion, WorldAabb bounds, WorldVector deltaVelocity, CollisionWitness.Engine engine,
            List<BlockCell> removed) {
        boolean historical() { return !removed.isEmpty(); }
        boolean crossesCut() { return historical() && before.motionGeneration() != after.motionGeneration(); }
        ShipHandle ship() { return before.sample().kinematics().ship(); }
    }

    private record Cell(BlockCell at, CollisionGeometryPort.Cell geometry, WorldAabb bounds) { }

    private record Patch(Cell a, Cell b, CollisionSweep.Result sweep) { }

    private record FloorSupport(DimensionKey dimension, BlockCell hull, BlockCell terrain, int state,
            long motionGeneration,
            long afterCallback) { }

    private record PairKey(ShipHandle a, ShipHandle b) { }

    private record PendingContact(Body a, Body b, List<Patch> patches, long revisionA, long revisionB) { }

    private final CollisionStepRing ring;
    private final HullSurfaceIndex surfaces;
    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final CollisionGeometryPort geometry;
    private final Function<ShipKey, ActuatorGeneration> actuatorGeneration;
    private final Map<PairKey, PendingContact> provisional = new HashMap<>();
    // Measured anchors for the very next physics step only. Never resubmit its impulse.
    private final Map<PairKey, PendingContact> loaded = new HashMap<>();
    private final Map<ShipHandle, FloorSupport> supports = new HashMap<>();
    private final Map<DimensionKey, CollisionStepRing.Step> previous = new HashMap<>();
    private CollisionStepRing.Drain pending = new CollisionStepRing.Drain(List.of(), 0, 0);
    private Report latest = new Report(List.of(), Map.of(), 0, 0, 0, 0, 0, List.of(), 0, 0, List.of());
    private Set<ShipKey> watched = Set.of();

    private ToDoubleBiFunction<ShipHandle, BlockCell> resistance;

    /** Game-thread reading of the work needed to crush a full metre of each exposed cell. */
    public void useResistance(ToDoubleBiFunction<ShipHandle, BlockCell> quote) {
        resistance = quote;
    }

    public CollisionWitnessTracker(CollisionStepRing ring, HullSurfaceIndex surfaces, ShipDirectory directory,
            ShipStatePort state, ShipBlockPort blocks, CollisionGeometryPort geometry,
            Function<ShipKey, ActuatorGeneration> actuatorGeneration) {
        this.ring = ring;
        this.surfaces = surfaces;
        this.directory = directory;
        this.state = state;
        this.blocks = blocks;
        this.geometry = geometry;
        this.actuatorGeneration = actuatorGeneration;
    }

    /** P1 after the lifecycle fence. Retain the complete ordered batch until P3 has refreshed occupancy. */
    public void ingest() {
        pending = ring.drain();
        if (pending.dropped() != 0) {
            previous.clear();
            provisional.clear();
            loaded.clear();
            supports.clear();
        }
    }

    public Report latest() {
        return latest;
    }

    /**
     * The ships whose poses the next {@link #discover} reports (Issue #647). The contact episode book passes the
     * participants of its open episodes, so the cost is proportional to open contacts, not to every body.
     *
     * @param ships the ships to report
     */
    public void watch(Set<ShipKey> ships) {
        watched = Set.copyOf(ships);
    }

    public void discover(TickStamp tick, CollisionConfig config, long nowNanos) {
        long started = System.nanoTime();
        Work work = new Work();
        if (pending.dropped() != 0) {
            work.counts.put(Reason.OVERRUN, (int) Math.min(Integer.MAX_VALUE, pending.dropped()));
        }
        previous.keySet().removeIf(dimension -> !enabled(dimension, config));
        supports.values().removeIf(support -> !enabled(support.dimension, config));
        provisional.values().removeIf(value -> !enabled(value.a.bounds.dimension(), config)
                || nowNanos - value.a.before.sample().capturedNanos() > MAX_AGE_NANOS);
        loaded.values().removeIf(value -> !enabled(value.a.bounds.dimension(), config)
                || nowNanos - value.a.before.sample().capturedNanos() > MAX_AGE_NANOS);
        for (var after : pending.steps()) {
            if (!enabled(after.dimension(), config)) {
                continue;
            }
            work.physicsCaptureCostsNanos.add(after.captureCostNanos());
            long age = nowNanos - after.capturedNanos();
            work.age = Math.max(work.age, age);
            if (age < 0 || age > MAX_AGE_NANOS) {
                previous.remove(after.dimension());
                fenceContacts(after.dimension());
                work.count(Reason.STALE_FRAME);
                continue;
            }
            var before = previous.put(after.dimension(), after);
            if (before == null) {
                continue;
            }
            if (!before.engine().equals(after.engine()) || after.dimensionStep() - before.dimensionStep() != 1) {
                fenceContacts(after.dimension());
                work.count(Reason.STEP_GAP);
                continue;
            }
            long previousAge = nowNanos - before.capturedNanos();
            if (previousAge < 0 || previousAge > MAX_AGE_NANOS) {
                fenceContacts(after.dimension());
                work.count(Reason.STALE_FRAME);
                continue;
            }
            work.beginStep();
            discoverStep(before, after, tick, config, work);
            supports.values().removeIf(support -> support.dimension.equals(after.dimension())
                    && support.afterCallback < after.callback());
            provisional.values().removeIf(value -> value.a.bounds.dimension().equals(after.dimension())
                    && value.a.after.sample().callback() < after.callback());
            loaded.values().removeIf(value -> value.a.bounds.dimension().equals(after.dimension())
                    && value.a.after.sample().callback() < after.callback());
        }
        if (resistance != null) {
            forecast(work, tick, config);
        }
        latest = new Report(work.results, work.counts, work.pairs, work.tests, work.cells, work.age,
                System.nanoTime() - started, work.physicsCaptureCostsNanos, pending.highWater(), pending.dropped(),
                work.poses);
        pending = new CollisionStepRing.Drain(List.of(), 0, 0);
    }

    private void fenceContacts(DimensionKey dimension) {
        provisional.values().removeIf(value -> value.a.bounds.dimension().equals(dimension));
        loaded.values().removeIf(value -> value.a.bounds.dimension().equals(dimension));
        supports.values().removeIf(support -> support.dimension.equals(dimension));
    }

    private boolean supportLost(Body body, Work work) {
        var support = supports.remove(body.ship());
        if (support == null || support.motionGeneration != body.before.motionGeneration()
                || support.afterCallback != body.before.sample().callback()) {
            return false;
        }
        var floor = geometry.terrainCell(body.bounds.dimension(), support.terrain);
        if (floor.shape() != CollisionGeometryPort.Shape.FULL_CELL || floor.stateId() != support.state) {
            return false;
        }
        var afterFrame = body.after.sample().kinematics().frame();
        var motion = new CollisionSweep.Motion(afterFrame, body.motion.pivot(), WorldVector.ZERO, WorldVector.ZERO);
        var box = motion.bounds(BlockRegion.of(support.hull));
        double plane = support.terrain.y() + 1.0;
        boolean overSupport = box.min().x() < support.terrain.x() + 1 && box.max().x() > support.terrain.x()
                && box.min().z() < support.terrain.z() + 1 && box.max().z() > support.terrain.z();
        if (!overSupport || box.min().y() > plane + 0.08) {
            return false;
        }
        if (box.min().y() < plane - 0.25) {
            work.add(body, null, Classification.UNCERTAIN_DEFERRED, Reason.SUPPORT_LOST);
            return true;
        }
        supports.put(body.ship(), new FloorSupport(support.dimension, support.hull, support.terrain, support.state,
                support.motionGeneration, body.after.sample().callback()));
        return false;
    }

    private static boolean enabled(DimensionKey dimension, CollisionConfig config) {
        return CollisionDimension.of(dimension).map(config.dimensions()::contains).orElse(false);
    }

    private void discoverStep(CollisionStepRing.Step before, CollisionStepRing.Step after, TickStamp tick,
            CollisionConfig config, Work work) {
        var prior = new HashMap<ShipHandle, CollisionStepRing.Body>();
        for (var body : before.bodies()) {
            prior.put(body.sample().kinematics().ship(), body);
        }
        List<Body> bodies = new ArrayList<>();
        boolean unboundedRefusal = false;
        List<WorldAabb> quarantined = new ArrayList<>();
        for (var sample : after.bodies()) {
            ShipHandle ship = sample.sample().kinematics().ship();
            var old = prior.remove(ship);
            if (old == null) {
                work.add(Classification.UNAVAILABLE, Reason.MISSING_PHYSICS, after.callback(), ship, null);
                unboundedRefusal |= !quarantine(sample, quarantined);
                continue;
            }
            var result = prepare(old, sample, after, work);
            if (result.isEmpty()) {
                unboundedRefusal |= !quarantine(old, quarantined);
                unboundedRefusal |= !quarantine(sample, quarantined);
                continue;
            }
            Body body = result.orElseThrow();
            bodies.add(body);
            if (!body.historical() && tracking(ship, work) && work.poses.size() < MAX_POSES) {
                var frame = sample.sample().kinematics().frame();
                // A swept box predicts forward motion. Clearance requires the actual end pose.
                Optional<WorldAabb> hull = readiness(body) == null
                        && body.motion.spin().length() <= CollisionSweep.MAX_STEP_ROTATION
                        ? Optional.of(new CollisionSweep.Motion(frame, ModelPoint.ORIGIN, WorldVector.ZERO,
                                WorldVector.ZERO).bounds(body.extent)) : Optional.empty();
                work.poses.add(new Pose(after.dimension(), after.callback(), after.dimensionStep(), ship,
                        frame, false, false, hull));
            }
            if (moving(body)) {
                surfaces.demand(body.ship().ship(), tick);
            }
        }
        for (var lost : prior.keySet().stream().sorted(Comparator.comparingLong(key -> key.ship().value())).toList()) {
            work.add(Classification.UNAVAILABLE, Reason.MISSING_PHYSICS, after.callback(), lost, null);
            unboundedRefusal |= !quarantine(prior.get(lost), quarantined);
        }
        if (unboundedRefusal) {
            return;
        }
        // Do not let the historical terrain path claim a possible ship reaction.
        // Quarantine both participants, including when one was already unavailable.
        List<WorldAabb> conflicts = new ArrayList<>();
        for (Body priorBody : bodies) {
            var pending = provisional.get(key(priorBody, null));
            if (!priorBody.historical() && (pending == null || !pending.a.crossesCut())) { continue; }
            for (Body other : bodies) {
                if (other == priorBody) { continue; }
                if (work.pairChecks++ >= MAX_PAIR_CHECKS) {
                    work.count(Reason.BUDGET);
                    return;
                }
                if (intersects(priorBody.bounds, other.bounds)) {
                    if (priorBody.historical()) {
                        conflicts.add(priorBody.bounds);
                    } else {
                        provisional.remove(key(priorBody, null));
                    }
                    break;
                }
            }
        }
        quarantined.addAll(conflicts);
        bodies.removeIf(body -> {
            if (quarantined.stream().noneMatch(bounds -> intersects(bounds, body.bounds))) {
                return false;
            }
            work.add(body, null, Classification.UNAVAILABLE, Reason.MISSING_PHYSICS);
            return true;
        });
        if (resistance != null) { work.latest.put(after.dimension(), bodies); }
        bodies.sort(Comparator.comparingDouble((Body body) -> body.bounds.min().x())
                .thenComparingLong(body -> body.ship().ship().value()));
        for (int i = 0; i < bodies.size(); i++) {
            Body a = bodies.get(i);
            // The previous sample starts this interval. A handoff at the end cannot change
            // which solver supplied the impulse that the tracker would otherwise measure.
            if (a.before.ownership().terrain()) {
                supports.remove(a.ship());
            } else if (a.historical()) {
                terrain(a, tick, config, work, matchProvisional(a, null, config, work));
            } else if (!supportLost(a, work)) {
                List<Patch> matched = matchProvisional(a, null, config, work);
                if (matched.isEmpty() && supports.containsKey(a.ship()) && quietOnSupport(a)) {
                    work.add(a, null, Classification.NON_DAMAGING_REST, Reason.TOUCHING);
                } else if (moving(a)) {
                    terrain(a, tick, config, work, matched);
                }
            }
            if (a.historical()) { continue; }
            for (int j = i + 1; j < bodies.size(); j++) {
                Body b = bodies.get(j);
                if (b.historical()) { continue; }
                if (b.bounds.min().x() > a.bounds.max().x() + MAX_PREFETCH_METRES) {
                    break;
                }
                double lookahead = Math.min(MAX_PREFETCH_METRES,
                        Math.max(a.motion.travel().length(), b.motion.travel().length()) * 12);
                if (work.pairChecks++ >= MAX_PAIR_CHECKS) {
                    work.count(Reason.BUDGET);
                    return;
                }
                if ((moving(a) || moving(b)) && near(a.bounds, b.bounds, lookahead)) {
                    surfaces.demand(a.ship().ship(), tick);
                    surfaces.demand(b.ship().ship(), tick);
                }
                Body first = a.ship().ship().value() < b.ship().ship().value() ? a : b;
                Body second = first == a ? b : a;
                if (first.before.ownsPairWith(second.before)) { continue; }
                List<Patch> matched = matchProvisional(first, second, config, work);
                if ((moving(a) || moving(b)) && intersects(a.bounds, b.bounds)) {
                    ships(first, second, tick, config, work, matched);
                }
            }
        }
    }

    /** Pre-fetch potential material pairs once per tick with a separate, bounded geometric budget.
     * Forecasts never produce witnesses, cause damage, classify an episode, or infer a loaded cell from air.
     */
    private void forecast(Work observed, TickStamp tick, CollisionConfig config) {
        var probe = new Work();
        probe.predicting = true;
        for (var entry : observed.latest.entrySet()) {
            boolean world = config.allows(
                    dev.voidcraft.model.collision.CollisionGate.SHIP_TERRAIN_DAMAGE, entry.getKey());
            boolean pairs = config.allows(dev.voidcraft.model.collision.CollisionGate.SHIP_SHIP_DAMAGE, entry.getKey());
            if ((!world && !pairs) || config.calibration().isEmpty()) { continue; }
            List<Body> future = new ArrayList<>();
            for (var current : entry.getValue()) {
                if (current.historical() || readiness(current) != null
                        || current.deltaVelocity.length() > CollisionResponse.RESPONSE_FLOOR) {
                    continue;
                }
                var last = current.after;
                var k = last.sample().kinematics();
                double duration = last.fixed() ? 0 : Math.min(.15, last.deltaSeconds() * 8);
                var motion = new CollisionSweep.Motion(k.frame(), k.mass().centreOfMassInModel(),
                        k.linearVelocityMetresPerSecond().scaled(duration),
                        k.angularVelocityRadiansPerSecond().scaled(duration));
                var body = new Body(current.before, last, current.extent, motion, motion.bounds(current.extent),
                        WorldVector.ZERO, current.engine, List.of());
                if (world && !last.ownership().terrain() && motion.travel().length() > 2 * duration
                        && probe.pairChecks++ < MAX_PAIRS) {
                    terrain(body, tick, config, probe, List.of());
                }
                if (!pairs) { continue; }
                for (var other : future) {
                    if (probe.pairChecks++ >= MAX_PAIR_CHECKS) { break; }
                    if (last.ownsPairWith(other.after)) { continue; }
                    if (intersects(body.bounds, other.bounds) && (moving(body) || moving(other))) {
                        ships(body, other, tick, config, probe, List.of());
                    }
                }
                future.add(body);
            }
        }
        ring.publishResistance(probe.plans);
    }

    private void quote(Body a, Body b, List<Patch> patches, Work work, double limit) {
        if (patches.isEmpty() || work.plans.size() >= 8 || work.quoted >= MAX_PATCHES_PER_PAIR) { return; }
        var faces = new ArrayList<YieldContact.Face>();
        var seenA = new java.util.HashSet<BlockCell>();
        var seenB = new java.util.HashSet<BlockCell>();
        for (var patch : patches) {
            if (work.quoted++ >= MAX_PATCHES_PER_PAIR) { break; }
            if (seenA.contains(patch.a.at) || seenB.contains(patch.b.at)) { continue; }
            double force = resistance.applyAsDouble(a.ship(), patch.a.at);
            if (b != null) {
                force = Math.min(force, resistance.applyAsDouble(b.ship(), patch.b.at));
            }
            if (force > 0 && Double.isFinite(force)) {
                faces.add(new YieldContact.Face(patch.a.at, patch.b.at, force));
                seenA.add(patch.a.at);
                seenB.add(patch.b.at);
            }
        }
        if (!faces.isEmpty()) {
            work.plans.add(new YieldContact.Plan(a.after, b == null ? null : b.after, faces, limit));
        }
    }

    private boolean tracking(ShipHandle ship, Work work) {
        return watched.contains(ship.ship()) || work.measured.contains(ship);
    }

    private boolean quarantine(CollisionStepRing.Body sample, List<WorldAabb> output) {
        var observed = sample.sample().kinematics();
        var live = directory.resolve(observed.ship().ship());
        if (!live.isAvailable()) {
            return true;
        }
        var extent = blocks.extentOf(live.orElseThrow());
        if (!usable(observed) || !extent.isAvailable()) {
            return false;
        }
        var motion = new CollisionSweep.Motion(observed.frame(), observed.mass().centreOfMassInModel(),
                observed.linearVelocityMetresPerSecond().scaled(sample.deltaSeconds()),
                observed.angularVelocityRadiansPerSecond().scaled(sample.deltaSeconds()));
        output.add(motion.bounds(extent.orElseThrow()));
        return true;
    }

    private Optional<Body> prepare(CollisionStepRing.Body before, CollisionStepRing.Body after,
            CollisionStepRing.Step step, Work work) {
        DimensionKey dimension = step.dimension();
        long callback = step.callback();
        ShipHandle ship = before.sample().kinematics().ship();
        var live = directory.resolve(ship.ship());
        if (!live.isAvailable() || !live.orElseThrow().equals(ship)) {
            return refused(work, Reason.STALE_INCARNATION, callback, ship);
        }
        var frame = state.frameOf(ship);
        ShipKinematics a = before.sample().kinematics();
        ShipKinematics b = after.sample().kinematics();
        if (!frame.isAvailable()) {
            return refused(work, Reason.MISSING_PHYSICS, callback, ship);
        }
        if (!frame.orElseThrow().dimension().equals(dimension) || !a.frame().dimension().equals(dimension)
                || !b.frame().dimension().equals(dimension)) {
            return refused(work, Reason.CROSS_DIMENSION, callback, ship);
        }
        if (b.physTickIndex() - a.physTickIndex() != 1 || after.sample().callback() != callback
                || callback <= before.sample().callback()) {
            return refused(work, Reason.STEP_GAP, callback, ship);
        }
        if (!usable(a) || !usable(b) || after.sample().frameVersion() < before.sample().frameVersion()
                || b.sourceTick().tick() < a.sourceTick().tick()
                || after.sample().capturedNanos() - before.sample().capturedNanos() < 0
                || actuatorGeneration.apply(ship.ship()).isAfter(before.sample().actuatorGeneration())
                || actuatorGeneration.apply(ship.ship()).isAfter(after.sample().actuatorGeneration())
                || !a.mass().equals(b.mass()) || !a.momentOfInertia().equals(b.momentOfInertia())) {
            return refused(work, Reason.STALE_FRAME, callback, ship);
        }
        long liveGeneration = geometry.motionGeneration(ship);
        boolean changed = before.motionGeneration() != liveGeneration;
        if (before.fixed() != after.fixed() || after.motionGeneration() < before.motionGeneration()
                || after.motionGeneration() > liveGeneration
                || changed && !geometry.onlyHullRemovalsSince(ship, before.motionGeneration())) {
            return refused(work, Reason.TELEPORTED, callback, ship);
        }

        var extent = blocks.extentOf(ship);
        if (!extent.isAvailable()) {
            return refused(work, Reason.MISSING_PHYSICS, callback, ship);
        }
        BlockRegion occupiedExtent = surfaces.bounds(ship.ship())
                .filter(bounds -> bounds.freshness() == SurfaceFreshness.CURRENT)
                .flatMap(bounds -> bounds.occupied()).orElse(extent.orElseThrow());
        ModelPoint pivot = a.mass().centreOfMassInModel();
        double dt = before.deltaSeconds();
        WorldVector expected = before.knownLinearAcceleration().orElse(WorldVector.ZERO).scaled(dt);
        WorldVector velocity = a.linearVelocityMetresPerSecond();
        WorldVector afterVelocity = b.linearVelocityMetresPerSecond();
        WorldVector spin = a.angularVelocityRadiansPerSecond().scaled(dt);
        WorldVector travel = velocity.plus(expected.scaled(0.5)).scaled(dt);
        WorldVector observed = b.frame().toWorld(pivot).minus(a.frame().toWorld(pivot));
        double plausibleTravel = Math.max(velocity.length(), afterVelocity.length()) * dt
                + expected.length() * dt + MAX_TELEPORT_SLACK_METRES;
        double plausibleRotation = Math.max(spin.length(), b.angularVelocityRadiansPerSecond().length() * dt) + 0.03;
        if (observed.length() > plausibleTravel
                || angle(a.frame().rotation(), b.frame().rotation()) > plausibleRotation) {
            return refused(work, Reason.TELEPORTED, callback, ship);
        }
        List<BlockCell> removed = List.of();
        if (changed) {
            // A cut can complete between capture and discovery. Retain separation evidence
            // even if the old shape cannot be reconstructed for an independent terrain hit.
            if (tracking(ship, work) && work.poses.size() < MAX_POSES
                    && !before.loadFreeze() && !after.loadFreeze()
                    && velocity.length() <= 300.00001 && spin.length() <= CollisionSweep.MAX_STEP_ROTATION) {
                work.poses.add(new Pose(dimension, callback, step.dimensionStep(), ship, b.frame(), true));
            }
            // The entry can occur one step before braking. Keep the same pre-edit proof on
            // both steps. A response-free sweep alone can never authorize damage.
            if (watched.contains(ship.ship()) && before.motionGeneration() == after.motionGeneration()
                    && after.motionGeneration() == liveGeneration - 1) {
                removed = geometry.removedFullCells(ship, before.motionGeneration(), after.sample().capturedNanos());
            } else if (watched.contains(ship.ship()) && before.motionGeneration() == liveGeneration - 1
                    && after.motionGeneration() == liveGeneration
                    && afterVelocity.minus(velocity).minus(expected).length() < CollisionResponse.RESPONSE_FLOOR) {
                // The edit spans the entry. Only a subsequent, stable step can supply the impulse.
                removed = geometry.removedFullCells(ship, before.motionGeneration(), before.sample().capturedNanos());
            }
            if (removed.isEmpty() || removed.size() > CollisionGeometryPort.MAX_REMOVAL_HISTORY) {
                return refused(work, Reason.HULL_REMOVED, callback, ship);
            }
            for (var cell : removed) {
                if (!work.read(BlockRegion.of(cell))) {
                    return refused(work, Reason.BUDGET, callback, ship);
                }
                if (geometry.hullCell(ship, cell).shape() != CollisionGeometryPort.Shape.EMPTY) {
                    return refused(work, Reason.HULL_REMOVED, callback, ship);
                }
                var low = BlockRegion.between(occupiedExtent.min(), cell).min();
                var high = BlockRegion.between(occupiedExtent.max(), cell).max();
                occupiedExtent = BlockRegion.between(low, high);
            }
        }
        if (velocity.length() > 300.00001 && !before.fixed()) {
            work.add(Classification.UNCERTAIN_DEFERRED, Reason.OUT_OF_ENVELOPE, callback, ship, null);
            return Optional.empty();
        }
        if (before.fixed()) {
            travel = WorldVector.ZERO;
            spin = WorldVector.ZERO;
        }
        var motion = new CollisionSweep.Motion(a.frame(), pivot, travel, spin);
        WorldVector reaction = before.fixed() ? WorldVector.ZERO : afterVelocity.minus(velocity).minus(expected);
        return Optional.of(new Body(before, after, occupiedExtent, motion, motion.bounds(occupiedExtent),
                reaction, step.engine(), removed));
    }

    private static boolean usable(ShipKinematics state) {
        WorldPoint point = state.frame().worldAnchor();
        return Math.abs(point.x()) <= 31_000_000 && Math.abs(point.y()) <= 31_000_000
                && Math.abs(point.z()) <= 31_000_000
                && Double.isFinite(state.linearVelocityMetresPerSecond().length())
                && Double.isFinite(state.angularVelocityRadiansPerSecond().length());
    }

    private static double angle(Rotation a, Rotation b) {
        double dot = a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w();
        return 2 * Math.acos(Math.min(1, Math.abs(dot)));
    }

    private static Optional<Body> refused(Work work, Reason reason, long callback, ShipHandle ship) {
        work.add(Classification.UNAVAILABLE, reason, callback, ship, null);
        return Optional.empty();
    }

    /**
     * A stationary keel has gravitational free travel every step, even when the floor cancels
     * it exactly. After supportLost revalidates the floor and generation, avoid rescanning
     * the terrain if even the fastest tip is quiet at both ends. Ship pairs still run.
     */
    private static boolean quietOnSupport(Body body) {
        if (!rest(body) || readiness(body) != null) { return false; }
        var before = body.before.sample().kinematics();
        var after = body.after.sample().kinematics();
        WorldPoint pivot = before.frame().toWorld(body.motion.pivot());
        double radius = body.bounds.max().minus(body.bounds.min()).length()
                + body.bounds.min().minus(pivot).length();
        return before.linearVelocityMetresPerSecond().length()
                + radius * before.angularVelocityRadiansPerSecond().length() < MIN_SWEEP_SPEED
                && after.linearVelocityMetresPerSecond().length()
                + radius * after.angularVelocityRadiansPerSecond().length() < MIN_SWEEP_SPEED;
    }

    private static boolean moving(Body body) {
        return !body.before.fixed() && (body.motion.travel().length() > MIN_SWEEP_SPEED * body.before.deltaSeconds()
                || body.motion.spin().length() > CollisionSweep.EPSILON
                || body.deltaVelocity.length() > CollisionResponse.RESPONSE_FLOOR);
    }

    private void terrain(Body a, TickStamp tick, CollisionConfig config, Work work, List<Patch> matched) {
        if (!work.pair(a, null)) {
            return;
        }
        if (a.motion.spin().length() > CollisionSweep.MAX_STEP_ROTATION) {
            work.add(a, null, Classification.UNAVAILABLE, Reason.HIGH_ANGULAR_SPEED);
            return;
        }
        Reason blocked = readiness(a);
        if (blocked != null) {
            work.add(a, null, Classification.UNAVAILABLE, blocked);
            return;
        }
        var sweep = grid(a.bounds);
        var nearby = geometry.terrainSections(a.bounds.dimension(), sweep, MAX_TERRAIN_SECTIONS);
        if (!nearby.isAvailable()) {
            Reason reason = nearby.fault().orElseThrow().code() == dev.voidcraft.model.fault.FaultCode.REQUEST_TOO_LARGE
                    ? Reason.BUDGET : Reason.UNLOADED;
            work.add(a, null, Classification.UNAVAILABLE, reason);
            return;
        }
        if (nearby.orElseThrow().isEmpty()) {
            if (matched.isEmpty() && a.deltaVelocity.length() <= CollisionResponse.RESPONSE_FLOOR) {
                confirmTerrainClearance(a, sweep, work);
            }
            work.noHit(a, null);
            return;
        }
        var scan = new PairScan(a, null, work, matched);
        var gridFrame = new ShipFrame(a.bounds.dimension(), ModelPoint.ORIGIN, new WorldPoint(0, 0, 0),
                Rotation.IDENTITY, 1);
        var terrainMotion = new CollisionSweep.Motion(gridFrame, ModelPoint.ORIGIN, WorldVector.ZERO, WorldVector.ZERO);
        for (var region : nearby.orElseThrow()) {
            var focus = intersection(a.bounds, terrainMotion.bounds(region));
            if (focus == null) {
                continue;
            }
            // Only the section's cells inside the hull's swept box can be struck: reading the whole 16^3 section
            // spent a large hull's budget on air and ground she never reaches (the live Endeavour drop of Issue #651).
            BlockRegion reach = clip(region, grid(focus));
            if (reach == null) {
                continue;
            }
            if (!work.read(reach)) {
                scan.fail(Reason.BUDGET);
                break;
            }
            var world = terrainCells(a.bounds.dimension(), terrainMotion, reach, work);
            if (world == null) {
                scan.fail(Reason.UNLOADED);
                break;
            }
            if (world.isEmpty()) {
                continue;
            }
            // Only the hull's cells that can reach solid ground are read: on a flat drop that is her keel, not her
            // whole swept box, which on the Endeavour is fifteen thousand cells a physics step.
            var solid = intersection(focus, span(world));
            if (solid == null) {
                continue;
            }
            var modelCells = cells(a, solid, tick, work);
            if (modelCells == null) {
                scan.fail(work.queryFailure);
                break;
            }
            // Restore removed full cells as obstacles only. A nearer cut or its
            // newly exposed neighbours must never validate an impact on backing.
            if (a.historical()) {
                if (!work.read(a.removed.size())) {
                    scan.fail(Reason.BUDGET);
                    break;
                }
                modelCells = new ArrayList<>(modelCells);
            }
            for (var cell : a.removed) {
                var swept = a.motion.bounds(BlockRegion.of(cell));
                if (intersects(swept, solid)) {
                    var full = new CollisionGeometryPort.Cell(CollisionGeometryPort.Shape.FULL_CELL, 0);
                    modelCells.add(new Cell(cell, full, swept));
                }
            }
            scan.test(modelCells, terrainMotion, world);
            if (scan.idleBearing) {
                work.add(a, null, Classification.NON_DAMAGING_REST, Reason.TOUCHING);
                return;
            }
            if (scan.failure != null) {
                break;
            }
        }
        scan.finish(config);
    }

    private record TerrainRegion(DimensionKey dimension, BlockRegion region) { }

    /** Discovery runs synchronously on the game thread before edits. Reuse only the static side of a sweep.
     * Residency and the entire logical read budget are checked on every step, including cache hits.
     */
    private List<Cell> terrainCells(DimensionKey dimension, CollisionSweep.Motion motion,
            BlockRegion reach, Work work) {
        var key = new TerrainRegion(dimension, reach);
        var known = work.terrain.get(key);
        if (known != null) { return known; }
        List<Cell> world = new ArrayList<>();
        if (!visit(reach, at -> {
            var cell = geometry.terrainCell(dimension, at);
            if (cell.shape() == CollisionGeometryPort.Shape.UNAVAILABLE) { return false; }
            if (cell.shape() != CollisionGeometryPort.Shape.EMPTY) {
                world.add(new Cell(at, cell, motion.bounds(BlockRegion.of(at))));
            }
            return true;
        })) { return null; }
        // Retain at most one step's worth of cells across all bodies and dimensions in this drain.
        if (work.terrain.size() < MAX_TERRAIN_SECTIONS && work.cachedCells + world.size() <= MAX_QUERY_CELLS) {
            work.terrain.put(key, world);
            work.cachedCells += world.size();
        }
        return world;
    }

    // Passing the side of a finite cliff need never produce positive separation along
    // its original normal. Prove a gap around the entire observed hull, not just the
    // predicted sweep. Missing sections and speculative probes supply no evidence.
    private void confirmTerrainClearance(Body body, BlockRegion sweep, Work work) {
        for (int i = work.poses.size() - 1; i >= 0; i--) {
            Pose pose = work.poses.get(i);
            if (pose.callback() != body.after.sample().callback()) { break; }
            if (!pose.ship().equals(body.ship()) || pose.separationOnly()) { continue; }
            var current = new CollisionSweep.Motion(pose.frame(), ModelPoint.ORIGIN,
                    WorldVector.ZERO, WorldVector.ZERO).bounds(body.extent);
            double gap = ContactEpisodeBook.SEPARATION_METRES;
            var pad = new WorldVector(gap, gap, gap);
            var bounds = new WorldAabb(pose.dimension(), current.min().plus(pad.scaled(-1)), current.max().plus(pad));
            var padded = grid(bounds);
            if (!sweep.contains(padded.min()) || !sweep.contains(padded.max())) {
                var terrain = geometry.terrainSections(pose.dimension(), padded, MAX_TERRAIN_SECTIONS);
                if (!terrain.isAvailable() || !terrain.orElseThrow().isEmpty()) { return; }
            }
            work.poses.set(i, new Pose(pose.dimension(), pose.callback(), pose.dimensionStep(),
                    pose.ship(), pose.frame(), false, true, pose.hull()));
            return;
        }
    }

    private void ships(Body a, Body b, TickStamp tick, CollisionConfig config, Work work, List<Patch> matched) {
        if (!work.pair(a, b)) {
            return;
        }
        if (a.motion.spin().length() > CollisionSweep.MAX_STEP_ROTATION
                || b.motion.spin().length() > CollisionSweep.MAX_STEP_ROTATION) {
            work.add(a, b, Classification.UNAVAILABLE, Reason.HIGH_ANGULAR_SPEED);
            return;
        }
        WorldAabb overlap = intersection(a.bounds, b.bounds);
        var scan = new PairScan(a, b, work, matched);
        var cellsA = cells(a, overlap, tick, work);
        var cellsB = cellsA == null ? null : cells(b, overlap, tick, work);
        if (cellsA == null || cellsB == null) {
            scan.fail(work.queryFailure);
        } else {
            scan.test(cellsA, b.motion, cellsB);
        }
        scan.finish(config);
    }

    private List<Cell> cells(Body body, WorldAabb focus, TickStamp tick, Work work) {
        BlockRegion box = localFocus(body, focus);
        if (box == null) {
            return List.of();
        }
        if (!work.read(box)) {
            work.queryFailure = Reason.BUDGET;
            return null;
        }
        surfaces.demand(body.ship().ship(), box, tick);
        var available = surfaces.query(body.ship().ship(), box, tick);
        if (!available.isAvailable() || !available.orElseThrow().usable()) {
            work.queryFailure = Reason.UNLOADED;
            return null;
        }
        List<Cell> found = new ArrayList<>();
        for (BlockCell at : available.orElseThrow().cells(SurfaceCellState.EXTERIOR)) {
            var swept = body.motion.bounds(BlockRegion.of(at));
            if (!intersects(swept, focus)) {
                continue;
            }
            var cell = geometry.hullCell(body.ship(), at);
            if (cell.shape() == CollisionGeometryPort.Shape.UNAVAILABLE) {
                work.queryFailure = Reason.UNLOADED;
                return null;
            }
            if (cell.shape() != CollisionGeometryPort.Shape.EMPTY) {
                found.add(new Cell(at, cell, swept));
            }
        }
        return found;
    }

    private static BlockRegion localFocus(Body body, WorldAabb focus) {
        var motion = body.motion;
        WorldPoint pivot = motion.start().toWorld(motion.pivot());
        double x = 0;
        double y = 0;
        double z = 0;
        double lowX = Double.POSITIVE_INFINITY;
        double lowY = Double.POSITIVE_INFINITY;
        double lowZ = Double.POSITIVE_INFINITY;
        double highX = Double.NEGATIVE_INFINITY;
        double highY = Double.NEGATIVE_INFINITY;
        double highZ = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint point = new WorldPoint((corner & 1) == 0
                    ? focus.min().x() - Math.max(0, motion.travel().x())
                    : focus.max().x() - Math.min(0, motion.travel().x()),
                    (corner & 2) == 0 ? focus.min().y() - Math.max(0, motion.travel().y())
                            : focus.max().y() - Math.min(0, motion.travel().y()),
                    (corner & 4) == 0 ? focus.min().z() - Math.max(0, motion.travel().z())
                            : focus.max().z() - Math.min(0, motion.travel().z()));
            x = Math.max(x, Math.abs(point.x() - pivot.x()));
            y = Math.max(y, Math.abs(point.y() - pivot.y()));
            z = Math.max(z, Math.abs(point.z() - pivot.z()));
            ModelPoint local = motion.start().toModel(point);
            lowX = Math.min(lowX, local.x());
            lowY = Math.min(lowY, local.y());
            lowZ = Math.min(lowZ, local.z());
            highX = Math.max(highX, local.x());
            highY = Math.max(highY, local.y());
            highZ = Math.max(highZ, local.z());
        }
        double pad = motion.spin().length() * Math.hypot(Math.hypot(x, y), z) + CollisionSweep.EPSILON;
        BlockCell lo = body.extent.min();
        BlockCell hi = body.extent.max();
        int lx = Math.max(lo.x(), floor(lowX - pad));
        int ly = Math.max(lo.y(), floor(lowY - pad));
        int lz = Math.max(lo.z(), floor(lowZ - pad));
        int hx = Math.min(hi.x(), floor(highX + pad));
        int hy = Math.min(hi.y(), floor(highY + pad));
        int hz = Math.min(hi.z(), floor(highZ + pad));
        return lx > hx || ly > hy || lz > hz ? null
                : BlockRegion.between(new BlockCell(lx, ly, lz), new BlockCell(hx, hy, hz));
    }

    private static boolean intersects(WorldAabb a, WorldAabb b) {
        return a.dimension().equals(b.dimension()) && near(a, b, 0);
    }

    private static boolean near(WorldAabb a, WorldAabb b, double distance) {
        return a.min().x() <= b.max().x() + distance && b.min().x() <= a.max().x() + distance
                && a.min().y() <= b.max().y() + distance && b.min().y() <= a.max().y() + distance
                && a.min().z() <= b.max().z() + distance && b.min().z() <= a.max().z() + distance;
    }

    private static WorldAabb span(List<Cell> cells) {
        WorldAabb first = cells.get(0).bounds;
        double lx = first.min().x();
        double ly = first.min().y();
        double lz = first.min().z();
        double hx = first.max().x();
        double hy = first.max().y();
        double hz = first.max().z();
        for (Cell cell : cells) {
            lx = Math.min(lx, cell.bounds.min().x());
            ly = Math.min(ly, cell.bounds.min().y());
            lz = Math.min(lz, cell.bounds.min().z());
            hx = Math.max(hx, cell.bounds.max().x());
            hy = Math.max(hy, cell.bounds.max().y());
            hz = Math.max(hz, cell.bounds.max().z());
        }
        return new WorldAabb(first.dimension(), new WorldPoint(lx, ly, lz), new WorldPoint(hx, hy, hz));
    }

    private static WorldAabb intersection(WorldAabb a, WorldAabb b) {
        double lx = Math.max(a.min().x(), b.min().x());
        double ly = Math.max(a.min().y(), b.min().y());
        double lz = Math.max(a.min().z(), b.min().z());
        double hx = Math.min(a.max().x(), b.max().x());
        double hy = Math.min(a.max().y(), b.max().y());
        double hz = Math.min(a.max().z(), b.max().z());
        return lx > hx || ly > hy || lz > hz ? null : new WorldAabb(a.dimension(), new WorldPoint(lx, ly, lz),
                new WorldPoint(hx, hy, hz));
    }

    private static BlockRegion clip(BlockRegion a, BlockRegion b) {
        int lx = Math.max(a.min().x(), b.min().x());
        int ly = Math.max(a.min().y(), b.min().y());
        int lz = Math.max(a.min().z(), b.min().z());
        int hx = Math.min(a.max().x(), b.max().x());
        int hy = Math.min(a.max().y(), b.max().y());
        int hz = Math.min(a.max().z(), b.max().z());
        return lx > hx || ly > hy || lz > hz ? null
                : BlockRegion.between(new BlockCell(lx, ly, lz), new BlockCell(hx, hy, hz));
    }

    private static BlockRegion grid(WorldAabb box) {
        return BlockRegion.between(new BlockCell(floor(box.min().x()), floor(box.min().y()), floor(box.min().z())),
                new BlockCell(floor(box.max().x()), floor(box.max().y()), floor(box.max().z())));
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    private static boolean visit(BlockRegion region, java.util.function.Predicate<BlockCell> visitor) {
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int y = region.min().y(); y <= region.max().y(); y++) {
                for (int z = region.min().z(); z <= region.max().z(); z++) {
                    if (!visitor.test(new BlockCell(x, y, z))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private final class PairScan {
        private final Body a;
        private final Body b;
        private final Work work;
        private final List<Patch> patches = new ArrayList<>();
        private final List<Patch> matched;
        private Reason failure;
        private record Anchor(BlockCell a, BlockCell b) { }
        private final Map<Anchor, Patch> predecessors;
        private final List<Patch> bearing;
        private final Set<BlockCell> embeddedA;
        private final Set<BlockCell> embeddedB;
        private boolean overlapUnavailable;
        private Reason contactWithoutHit;
        private WorldVector firstOverlapNormal;
        // Only the cells actually intersecting at the start can invalidate a parallel
        // entry. A single terrain pair spans the whole landscape around this ship.
        private record Overlap(WorldVector normal, Overlap next) {
            boolean parallel(WorldVector axis) {
                for (var entry = this; entry != null; entry = entry.next) {
                    if (Math.abs(axis.dot(entry.normal)) > 0.95) { return true; }
                }
                return false;
            }
        }

        private final Map<BlockCell, Overlap> hullOverlaps = new HashMap<>();
        private final Map<BlockCell, Overlap> groundOverlaps = new HashMap<>();
        private final boolean seekingRest;
        private boolean idleBearing;
        private Cell supportHull;
        /** Issue #676 (C9): the first overlapping cells of a ship pair, where a flank slide is witnessed. */
        private Cell overlapA;
        private Cell overlapB;
        private Cell supportWorld;
        private double firstFraction = Double.POSITIVE_INFINITY;
        // Support may be discovered after the earliest sweep. Keep the first wave excluding
        // that potential seam too, under the same patch cap. No second geometry pass.
        private List<Patch> beyondSeam;
        private static final Comparator<Patch> ARRIVAL = Comparator
                .comparingDouble((Patch p) -> p.sweep.fraction())
                .thenComparing(p -> p.a.at, ContactPatch.CELL_ORDER)
                .thenComparing(p -> p.b.at, ContactPatch.CELL_ORDER);
        private java.util.PriorityQueue<Patch> alternatives;
        private int seamHeight;
        private double nextFraction;

        PairScan(Body a, Body b, Work work, List<Patch> matched) {
            this.a = a;
            this.b = b;
            this.work = work;
            this.matched = matched;
            // A stationary capital ship can have more simultaneous keel contacts than the
            // entire tick budget. Only a real full-cell floor bearing can establish support.
            // Check both ends including tip speed, and never skip a pending response.
            seekingRest = b == null && !work.predicting && matched.isEmpty() && !a.historical()
                    && quietOnSupport(a);
            var prior = b == null || work.predicting ? null : loaded.remove(key(a, b));
            if (prior != null && prior.a.after.equals(a.before) && prior.b.after.equals(b.before)
                    && prior.revisionA == hullRevision(a) && prior.revisionB == hullRevision(b)) {
                predecessors = new HashMap<>();
                bearing = new ArrayList<>();
                for (var patch : prior.patches) {
                    predecessors.put(new Anchor(patch.a.at, patch.b.at), patch);
                }
            } else {
                predecessors = Map.of();
                bearing = List.of();
            }
            boolean trackOverlap = !predecessors.isEmpty() || !matched.isEmpty() && b != null;
            embeddedA = trackOverlap ? new java.util.HashSet<>() : Set.of();
            embeddedB = trackOverlap ? new java.util.HashSet<>() : Set.of();
            overlapUnavailable = !trackOverlap;
        }

        void fail(Reason reason) {
            failure = reason;
        }

        void test(List<Cell> cellsA, CollisionSweep.Motion motionB, List<Cell> cellsB) {
            if (cellsA.isEmpty() || cellsB.isEmpty()) {
                return;
            }
            var sweepPair = new CollisionSweep.CellPair(a.motion, motionB);
            var ordered = new ArrayList<>(cellsB);
            // A long keel presented broadside can exhaust the entire pair budget on disjoint z rows
            // when sweeping along x. Use the widest distribution of cell origins for this pair.
            int axis = widestAxis(ordered, -1);
            ordered.sort(Comparator.comparingDouble(cell -> coordinate(cell.bounds.min(), axis)));
            double maxWidth = ordered.stream().mapToDouble(cell ->
                    coordinate(cell.bounds.max(), axis) - coordinate(cell.bounds.min(), axis))
                    .max().orElseThrow();
            // Dense terrain and long parallel hulls can exhaust the candidate budget on disjoint rows
            // before reaching the loaded face. A second projection skips those rows
            // without changing sweep order or the limit on tested contacts.
            var rows = (long) cellsA.size() * cellsB.size() > MAX_CELL_PAIRS
                    ? new Rows(cellsA, ordered, widestAxis(ordered, axis)) : null;
            for (var left : cellsA) {
                int from = firstPossible(ordered, coordinate(left.bounds.min(), axis) - maxWidth, axis);
                var candidates = rows == null ? null : rows.forCell(left);
                for (int i = candidates == null ? from : candidates.nextSetBit(from);
                        i >= 0 && i < ordered.size();
                        i = candidates == null ? i + 1 : candidates.nextSetBit(i + 1)) {
                    var right = ordered.get(i);
                    if (coordinate(right.bounds.min(), axis) > coordinate(left.bounds.max(), axis)) {
                        break;
                    }
                    if (!work.cellPair()) {
                        fail(Reason.BUDGET);
                        return;
                    }
                    if (!intersects(left.bounds, right.bounds)) {
                        continue;
                    }
                    if (!work.test()) {
                        fail(Reason.BUDGET);
                        return;
                    }
                    var sweep = sweepPair.first(left.at, right.at);
                    if (seekingRest && (sweep.status() == CollisionSweep.Status.HIT
                            || sweep.status() == CollisionSweep.Status.OVERLAP)
                            && sweep.normal().y() > 0.98 && sweep.separation() > -0.08
                            && left.geometry.shape() == CollisionGeometryPort.Shape.FULL_CELL
                            && right.geometry.shape() == CollisionGeometryPort.Shape.FULL_CELL) {
                        rememberSupport(a, left, right);
                        idleBearing = true;
                        return;
                    }
                    switch (sweep.status()) {
                        case HIT -> {
                            if (left.geometry.shape() != CollisionGeometryPort.Shape.FULL_CELL
                                    || right.geometry.shape() != CollisionGeometryPort.Shape.FULL_CELL) {
                                fail(Reason.PARTIAL_SHAPE);
                                return;
                            }
                            keep(new Patch(left, right, sweep));
                        }
                        case OVERLAP -> {
                            contactWithoutHit = Reason.INITIAL_OVERLAP;
                            if (!overlapUnavailable) {
                                embeddedA.add(left.at);
                                embeddedB.add(right.at);
                                overlapUnavailable = embeddedA.size() > MAX_PATCHES_PER_PAIR
                                        || embeddedB.size() > MAX_PATCHES_PER_PAIR;
                            }
                            if (!predecessors.isEmpty()) {
                                var prior = predecessors.remove(new Anchor(left.at, right.at));
                                if (prior != null && left.geometry.equals(prior.a.geometry)
                                        && right.geometry.equals(prior.b.geometry)) {
                                    bearing.add(prior);
                                }
                            }
                            if (b == null && !work.predicting) {
                                hullOverlaps.put(left.at, new Overlap(sweep.normal(), hullOverlaps.get(left.at)));
                                groundOverlaps.put(right.at, new Overlap(sweep.normal(), groundOverlaps.get(right.at)));
                            }
                            if (firstOverlapNormal == null) {
                                firstOverlapNormal = sweep.normal();
                                overlapA = left;
                                overlapB = right;
                            }
                            if (b == null && sweep.normal().y() > 0.98 && sweep.separation() > -0.08
                                    && right.geometry.shape() == CollisionGeometryPort.Shape.FULL_CELL) {
                                supportHull = left;
                                supportWorld = right;
                            }
                        }
                        case TOUCHING -> {
                            if (contactWithoutHit == null) {
                                contactWithoutHit = Reason.TOUCHING;
                            }
                        }
                        case UNSUPPORTED -> {
                            fail(Reason.SWEEP_UNRESOLVED);
                            return;
                        }
                        case MISS -> { }
                    }
                }
            }
        }

        /** Index right cells by the possible lower endpoints of a left cell on a transverse axis. */
        private static final class Rows {
            private static final int COUNT = 64;
            private final BitSet[] rows = new BitSet[COUNT];
            private final int axis;
            private final double origin;
            private final double width;

            Rows(List<Cell> left, List<Cell> right, int axis) {
                this.axis = axis;
                double low = Double.POSITIVE_INFINITY;
                double high = Double.NEGATIVE_INFINITY;
                double reach = 0;
                for (var cell : left) {
                    double min = coordinate(cell.bounds.min(), axis);
                    low = Math.min(low, min);
                    high = Math.max(high, min);
                    reach = Math.max(reach, coordinate(cell.bounds.max(), axis) - min);
                }
                origin = low;
                reach += CollisionSweep.EPSILON;
                double widest = reach;
                for (var cell : right) {
                    widest = Math.max(widest,
                            coordinate(cell.bounds.max(), axis) - coordinate(cell.bounds.min(), axis));
                }
                // Each right interval, expanded by the largest left span, covers at most
                // eight row widths. The fixed row count bounds storage at eight bytes per
                // right cell, rounded up to whole words in each row.
                width = Math.max(widest / 4, (high - low) / (COUNT - 1));
                for (int row = 0; row < COUNT; row++) {
                    rows[row] = new BitSet(right.size());
                }
                for (int i = 0; i < right.size(); i++) {
                    var bounds = right.get(i).bounds;
                    int first = row(coordinate(bounds.min(), axis) - reach);
                    int last = row(coordinate(bounds.max(), axis));
                    for (int r = first; r <= last; r++) {
                        rows[r].set(i);
                    }
                }
            }

            BitSet forCell(Cell left) {
                return rows[row(coordinate(left.bounds.min(), axis))];
            }

            private int row(double value) {
                return Math.max(0, Math.min(COUNT - 1, (int) Math.floor((value - origin) / width)));
            }
        }

        private static int widestAxis(List<Cell> cells, int excluded) {
            int axis = excluded == 0 ? 1 : 0;
            double greatest = 0;
            for (int i = 0; i < 3; i++) {
                if (i == excluded) { continue; }
                double low = Double.POSITIVE_INFINITY;
                double high = Double.NEGATIVE_INFINITY;
                for (var cell : cells) {
                    double value = coordinate(cell.bounds.min(), i);
                    low = Math.min(low, value);
                    high = Math.max(high, value);
                }
                if (high - low > greatest) {
                    axis = i;
                    greatest = high - low;
                }
            }
            return axis;
        }

        private static double coordinate(WorldPoint point, int axis) {
            return axis == 0 ? point.x() : axis == 1 ? point.y() : point.z();
        }

        private static int firstPossible(List<Cell> ordered, double min, int axis) {
            int low = 0;
            int high = ordered.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (coordinate(ordered.get(mid).bounds.min(), axis) < min) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }
            return low;
        }

        private static long distance(BlockCell from, BlockCell to) {
            return Math.abs((long) from.x() - to.x()) + Math.abs((long) from.y() - to.y())
                    + Math.abs((long) from.z() - to.z());
        }

        // A rotating pair can first touch at one end and then sweep into a second,
        // distant contact while some earlier cells still intersect. Require a measured
        // anchor, a different column on each hull and two newly entering cells.
        private boolean independentPairEntry(Patch next) {
            if (overlapUnavailable || embeddedA.contains(next.a.at) || embeddedB.contains(next.b.at)) { return false; }
            var anchors = matched.isEmpty() ? bearing : matched;
            if (anchors.isEmpty()) { return false; }
            for (var prior : anchors) {
                var normal = prior.sweep.normal();
                var from = a.motion.start().toWorld(prior.a.at.centreInModel());
                var to = b.motion.start().toWorld(prior.b.at.centreInModel());
                if (normal.dot(next.sweep.normal()) < 0.95
                        || a.motion.start().toWorld(next.a.at.centreInModel()).minus(from).cross(normal).length()
                        <= Math.sqrt(3)
                        || b.motion.start().toWorld(next.b.at.centreInModel()).minus(to).cross(normal).length()
                        <= Math.sqrt(3)) {
                    return false;
                }
                if (matched.isEmpty()) {
                    var mid = from.plus(to.minus(from).scaled(0.5));
                    var relative = pointVelocity(a, mid, 0).minus(pointVelocity(b, mid, 0));
                    if (relative.dot(normal) <= CollisionResponse.REST_SPEED) { return false; }
                }
            }
            return true;
        }

        private boolean nextLayer(Patch next) {
            for (var prior : bearing) {
                if (prior.sweep.normal().dot(next.sweep.normal()) >= 0.95
                        && distance(prior.a.at, next.a.at) + distance(prior.b.at, next.b.at) == 1) {
                    return true;
                }
            }
            return false;
        }

        private void keep(Patch patch) {
            // The same response cannot establish a second first contact on a matched target face.
            // A deeper hull cell may now reach it as well. A different target cell or normal still
            // gets its own test and can describe a separate contact.
            if (matched.stream().anyMatch(previous -> previous.b.at.equals(patch.b.at)
                    && previous.sweep.normal().dot(patch.sweep.normal()) > 0.95)) {
                return;
            }
            if (b == null && !work.predicting) {
                if (a.deltaVelocity.length() > CollisionResponse.RESPONSE_FLOOR) {
                    if (alternatives == null) { alternatives = new java.util.PriorityQueue<>(ARRIVAL.reversed()); }
                    if (alternatives.size() < MAX_PATCHES_PER_PAIR) {
                        alternatives.add(patch);
                    } else if (ARRIVAL.compare(patch, alternatives.element()) < 0) {
                        alternatives.remove();
                        alternatives.add(patch);
                    }
                }
                if (patch.sweep.fraction() < firstFraction && Math.abs(patch.sweep.normal().y()) < 0.02
                        && (beyondSeam == null || seamHeight != patch.b.at.y())) {
                    // A different layer just became earliest. The old first wave is the
                    // earliest alternative to it, independent of section traversal order.
                    seamHeight = patch.b.at.y();
                    if (beyondSeam == null) { beyondSeam = new ArrayList<>(); }
                    beyondSeam.clear();
                    nextFraction = Double.POSITIVE_INFINITY;
                    for (var old : patches) {
                        if (!seam(old, seamHeight)) { nextFraction = retain(beyondSeam, nextFraction, old); }
                    }
                }
                if (beyondSeam != null && !seam(patch, seamHeight)) {
                    nextFraction = retain(beyondSeam, nextFraction, patch);
                }
            }
            firstFraction = retain(patches, firstFraction, patch);
        }

        private static boolean seam(Patch patch, int floor) {
            return Math.abs(patch.sweep.normal().y()) < 0.02 && patch.b.at.y() == floor;
        }

        private double retain(List<Patch> wave, double first, Patch patch) {
            double fraction = patch.sweep.fraction();
            if (fraction < first) {
                first = fraction;
                wave.removeIf(other -> other.sweep.fraction() > fraction + SIMULTANEOUS_FRACTION_TOLERANCE);
            }
            if (fraction <= first + SIMULTANEOUS_FRACTION_TOLERANCE) {
                if (wave.size() >= MAX_PATCHES_PER_PAIR) {
                    if (wave == patches) { work.truncatedPatches++; }
                } else {
                    wave.add(patch);
                }
            }
            return first;
        }

        void finish(CollisionConfig config) {
            if (work.predicting) {
                if (failure == null && contactWithoutHit == null) {
                    quote(a, b, patches, work, config.caps().maxImpactSpeed());
                }
                return;
            }
            if (failure != null) {
                work.add(a, b, Classification.UNAVAILABLE, failure);
                return;
            }
            List<Patch> measured = b == null ? List.of() : new ArrayList<>(matched);
            finishContacts(config, measured);
            // A deep layer may take several physics steps to reach. Keep the original
            // pair of cells only while both are still present, overlapping and moving
            // inward. This carries no impulse or permission to pay for the overlap.
            if (measured.isEmpty() && !bearing.isEmpty()) {
                for (var prior : bearing) {
                    if (compressing(prior)) { measured.add(prior); }
                }
            }
            if (!measured.isEmpty() && loaded.size() < MAX_PAIRS) {
                loaded.put(key(a, b), new PendingContact(a, b, List.copyOf(measured),
                        hullRevision(a), hullRevision(b)));
            }
        }

        private boolean compressing(Patch prior) {
            var left = prior.a.at.centreInModel();
            var right = prior.b.at.centreInModel();
            var normal = prior.sweep.normal();
            var start = a.before.sample().kinematics().frame().toWorld(left)
                    .minus(b.before.sample().kinematics().frame().toWorld(right));
            var end = a.after.sample().kinematics().frame().toWorld(left)
                    .minus(b.after.sample().kinematics().frame().toWorld(right));
            return end.dot(normal) > 0 && start.minus(end).dot(normal)
                    > CollisionResponse.REST_SPEED * a.before.deltaSeconds();
        }

        private boolean alreadyEmbedded(Patch patch) {
            var hull = hullOverlaps.get(patch.a.at);
            var ground = groundOverlaps.get(patch.b.at);
            return hull != null && hull.parallel(patch.sweep.normal())
                    || ground != null && ground.parallel(patch.sweep.normal());
        }

        // A glancing corner can leave the surface while a different column takes
        // the reaction. Never turn a rejected entry into a hit on its own backing.
        private boolean checkOtherColumns(List<Patch> rejected, CollisionConfig config) {
            if (alternatives == null || !matched.isEmpty() || !work.roomFor(1)
                    || readiness(a) != null || phantomSpin(a, rejected)) { return false; }
            for (var first : rejected) {
                var sweep = first.sweep;
                double speed = -pointVelocity(a, sweep.point(), sweep.fraction()).dot(sweep.normal());
                if (speed > config.caps().maxImpactSpeed()) { return false; }
            }
            var ordered = new ArrayList<>(alternatives);
            ordered.sort(ARRIVAL);
            for (var p : ordered) {
                var hit = p.sweep;
                if (supportWorld != null && seam(p, supportWorld.at.y()) || alreadyEmbedded(p)
                        || !independent(p, rejected)) { continue; }
                var velocity = pointVelocity(a, hit.point(), hit.fraction());
                double closing = -velocity.dot(hit.normal());
                if (closing <= MIN_WALL_SPEED || closing > config.caps().maxImpactSpeed()
                        || CollisionResponse.classify(closing, a.deltaVelocity, WorldVector.ZERO, hit.normal(),
                                a.before.fixed(), true) != CollisionResponse.MEASURED
                        || !reachesContact(a, null, hit, true) || !loadedAtFace(a, a, p, work)) { continue; }
                recordMeasured(a, null, a, null, p, velocity, WorldVector.ZERO, closing, work);
                return true;
            }
            return false;
        }

        private static boolean independent(Patch next, List<Patch> rejected) {
            for (var first : rejected) {
                var normal = first.sweep.normal();
                if (next.sweep.fraction() <= first.sweep.fraction() + SIMULTANEOUS_FRACTION_TOLERANCE
                        || next.sweep.normal().dot(normal) < 0.95 || next.a.at.equals(first.a.at)) {
                    return false;
                }
                var offset = next.b.at.centreInModel().minus(first.b.at.centreInModel());
                var separation = new WorldVector(offset.x(), offset.y(), offset.z()).cross(normal);
                if (separation.dot(separation) < 1) { return false; }
            }
            return true;
        }

        private void finishContacts(CollisionConfig config, List<Patch> measured) {
            if (b == null && supportWorld != null && !patches.isEmpty()) {
                // Issue #676 (C9): a keel resting a few centimetres into a flat floor meets the side of the next floor
                // cell of the same layer as it slides. That seam is the floor she is riding on, not an obstacle: a
                // real step's top is above the supporting layer and is kept.
                int floor = supportWorld.at.y();
                patches.removeIf(patch -> seam(patch, floor));
                if (patches.isEmpty() && beyondSeam != null && seamHeight == floor) {
                    patches.addAll(beyondSeam);
                }
            }
            if (contactWithoutHit == Reason.INITIAL_OVERLAP) {
                if (b == null) {
                    // The first wave may consist entirely of an already embedded hull crossing
                    // its backing. It supplies no load. Keep looking for an independent, reached
                    // column in the bounded sweep set, subject to the same response and rock tests.
                    if (!patches.isEmpty() && alternatives != null && patches.stream().allMatch(this::alreadyEmbedded)
                            && checkOtherColumns(patches, config)) {
                        return;
                    }
                    patches.removeIf(this::alreadyEmbedded);
                } else if (matched.isEmpty()) {
                    // Require a measured entry and either a connected deeper layer or
                    // a distinct bearing while the old contact is already withdrawing.
                    patches.removeIf(patch -> !nextLayer(patch) && !independentPairEntry(patch));
                } else {
                    patches.removeIf(patch -> Math.abs(patch.sweep.normal().dot(firstOverlapNormal)) > 0.95
                            && !independentPairEntry(patch));
                }
            }
            if (patches.isEmpty() && contactWithoutHit == Reason.INITIAL_OVERLAP) {
                boolean atRest = rest(a) && (b == null || rest(b));
                if (atRest && supportWorld != null) {
                    rememberSupport(a, supportHull, supportWorld);
                }
                if (!atRest) {
                    Optional<CollisionWitness> slide = b == null
                            ? supportWorld == null ? Optional.empty() : sliding(a, supportHull, supportWorld)
                            : overlapA == null ? Optional.empty()
                            : slidingPair(a, b, overlapA, overlapB, firstOverlapNormal);
                    if (slide.isPresent()) {
                        work.add(a, b, Classification.VALIDATED, Reason.SLIDING, slide.get());
                        return;
                    }
                }
                work.add(a, b, atRest ? Classification.NON_DAMAGING_REST : Classification.UNCERTAIN_DEFERRED,
                        atRest ? Reason.TOUCHING : Reason.INITIAL_OVERLAP);
                return;
            }
            if (patches.isEmpty()) {
                if (contactWithoutHit == Reason.TOUCHING) {
                    work.add(a, b, Classification.NON_DAMAGING_REST, Reason.TOUCHING);
                } else {
                    work.noHit(a, b);
                }
                return;
            }
            if (!work.roomFor(patches.size())) {
                work.add(a, b, Classification.UNAVAILABLE, Reason.BUDGET);
                return;
            }
            patches.sort(Comparator.comparingDouble(patch -> patch.sweep.fraction()));
            if (b == null && phantomSpin(a, patches)) {
                work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.UNEXPLAINED_RESPONSE);
                return;
            }
            List<Patch> awaitingResponse = new ArrayList<>();
            for (var patch : patches) {
                var reason = admit(a, b, a, b, patch, config, work);
                if (b == null && patches.size() == 1 && reason == Reason.OUT_OF_ENVELOPE) {
                    checkOtherColumns(patches, config);
                }
                if (reason == Reason.NO_RESPONSE && (!a.historical()
                        || a.removed.stream().noneMatch(cell -> distance(cell, patch.a.at) <= 1))) {
                    awaitingResponse.add(patch);
                } else if (b != null && reason == Reason.MEASURED && measured.size() < MAX_PATCHES_PER_PAIR) {
                    measured.add(patch);
                }
            }
            if (!awaitingResponse.isEmpty() && provisional.size() < MAX_PAIRS) {
                provisional.put(key(a, b), new PendingContact(a, b, List.copyOf(awaitingResponse),
                        hullRevision(a), b == null ? -1 : hullRevision(b)));
            }
        }
    }

    private static PairKey key(Body a, Body b) {
        return new PairKey(a.ship(), b == null ? null : b.ship());
    }

    private long hullRevision(Body body) {
        return surfaces.bounds(body.ship().ship()).map(bounds -> bounds.revision()).orElse(-1L);
    }

    /** Reject even a possible terrain reaction on a cut cell, on both the free and the observed paths. */
    private boolean clearOfTerrain(Body body, List<BlockCell> removed, Work work) {
        var motion = body.motion;
        var observed = body.after.sample().kinematics().frame();
        var frames = List.of(motion.start(), motion.frame(1), observed);
        double arc = Math.max(motion.spin().length(), angle(motion.start().rotation(), observed.rotation()));
        for (var cell : removed) {
            // For a linear pivot and constant angular rate the error from the chord is at most
            // max |d²x/dt²| / 8 on [0,1]. Bound every corner even for a rotating, distant bow.
            double radius = cell.centreInModel().minus(motion.pivot()).length() + Math.sqrt(0.75);
            double pad = radius * arc * arc / 8;
            var margin = new WorldVector(pad, pad, pad);
            BlockRegion cover = null;
            for (var frame : frames) {
                var box = new CollisionSweep.Motion(frame, motion.pivot(), WorldVector.ZERO, WorldVector.ZERO)
                        .bounds(BlockRegion.of(cell));
                var part = grid(new WorldAabb(frame.dimension(), box.min().plus(margin.scaled(-1)),
                        box.max().plus(margin)));
                cover = cover == null ? part : BlockRegion.between(BlockRegion.between(cover.min(), part.min()).min(),
                        BlockRegion.between(cover.max(), part.max()).max());
            }
            if (!work.read(cover) || !visit(cover, p -> geometry.terrainCell(body.bounds.dimension(), p).shape()
                    == CollisionGeometryPort.Shape.EMPTY)) { return false; }
        }
        return true;
    }

    private List<Patch> matchProvisional(Body a, Body b, CollisionConfig config, Work work) {
        var contact = provisional.remove(key(a, b));
        if (contact == null || a.crossesCut() || !contact.a.after.equals(a.before)
                || contact.revisionA != hullRevision(a)
                || b != null && (!contact.b.after.equals(b.before) || contact.revisionB != hullRevision(b))) {
            return List.of();
        }
        if (contact.a.crossesCut()) {
            if (b != null || a.historical() || !clearOfTerrain(contact.a, contact.a.removed, work)
                    || !clearOfTerrain(a, contact.a.removed, work)) {
                work.add(a, b, Classification.UNAVAILABLE, Reason.HULL_REMOVED);
                return List.of();
            }
        } else if (!contact.a.removed.equals(a.removed)) {
            return List.of();
        }
        var patches = contact.patches;
        if (!work.roomFor(patches.size())) {
            work.add(a, b, Classification.UNAVAILABLE, Reason.BUDGET);
            return List.of();
        }
        if (b == null && phantomSpin(a, patches)) {
            work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.UNEXPLAINED_RESPONSE);
            return List.of();
        }
        for (var patch : patches) {
            var target = b == null ? geometry.terrainCell(a.bounds.dimension(), patch.b.at)
                    : geometry.hullCell(b.ship(), patch.b.at);
            var source = geometry.hullCell(a.ship(), patch.a.at);
            if (!patch.a.geometry.equals(source) || !patch.b.geometry.equals(target)) {
                work.add(a, b, Classification.UNAVAILABLE, Reason.UNLOADED);
                return List.of();
            }
        }
        List<Patch> validated = new ArrayList<>();
        List<Patch> advancing = new ArrayList<>();
        for (var patch : patches) {
            Reason reason = admit(contact.a, contact.b, a, b, patch, config, work);
            if (reason == Reason.MEASURED) {
                validated.add(patch);
            } else if (b == null && !contact.a.crossesCut() && reason == Reason.NO_RESPONSE) {
                nextRock(contact.a, a, patch, work).ifPresent(advancing::add);
            }
        }
        if (validated.isEmpty() && !advancing.isEmpty()) {
            provisional.put(key(a, null), new PendingContact(a, null, List.copyOf(advancing), contact.revisionA, -1));
        }
        return validated;
    }

    /**
     * A fast bow can cross several layers before the native step reports resistance.
     * An initial overlap alone is never a witness. From a revalidated entry, follow
     * the same local point through solid rock and require a fresh full-cell sweep
     * this step. Save only the new step, never an old velocity or impulse.
     */
    private Optional<Patch> nextRock(Body previous, Body body, Patch entry, Work work) {
        var local = previous.motion.frame(entry.sweep.fraction()).toModel(entry.sweep.point());
        var end = body.after.sample().kinematics().frame().toWorld(local);
        var last = new BlockCell(floor(end.x()), floor(end.y()), floor(end.z()));
        if (last.equals(entry.b.at) || end.minus(entry.sweep.point()).dot(entry.sweep.normal()) >= 0) {
            return Optional.empty();
        }
        var dimension = body.bounds.dimension();
        var cover = BlockRegion.between(entry.b.at, last);
        var middle = observedContact(previous, entry.sweep);
        if (!cover.contains(new BlockCell(floor(middle.x()), floor(middle.y()), floor(middle.z())))
                || !work.read(cover)) { return Optional.empty(); }
        var target = geometry.terrainCell(dimension, last);
        if (target.shape() != CollisionGeometryPort.Shape.FULL_CELL
                || !visit(cover, cell -> cell.equals(last)
                        || geometry.terrainCell(dimension, cell).shape() == CollisionGeometryPort.Shape.FULL_CELL)
                || !work.cellPair() || !work.test()) { return Optional.empty(); }
        var grid = new ShipFrame(dimension, ModelPoint.ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1);
        var ground = new CollisionSweep.Motion(grid, ModelPoint.ORIGIN, WorldVector.ZERO, WorldVector.ZERO);
        var hull = BlockRegion.of(entry.a.at);
        var rock = BlockRegion.of(last);
        var hit = CollisionSweep.first(body.motion, hull, ground, rock);
        if (hit.status() != CollisionSweep.Status.HIT || hit.normal().dot(entry.sweep.normal()) < 0.95
                || !reachesContact(body, null, hit, false)) { return Optional.empty(); }
        double closing = -pointVelocity(body, hit.point(), hit.fraction()).dot(hit.normal());
        if (CollisionResponse.classify(closing, body.deltaVelocity, WorldVector.ZERO, hit.normal(),
                body.before.fixed(), true) != CollisionResponse.NO_RESPONSE) { return Optional.empty(); }
        return Optional.of(new Patch(new Cell(entry.a.at, entry.a.geometry, body.motion.bounds(hull)),
                new Cell(last, target, ground.bounds(rock)), hit));
    }

    private static boolean phantomSpin(Body body, List<Patch> patches) {
        var before = body.before.sample().kinematics();
        var after = body.after.sample().kinematics();
        if (body.before.fixed() || patches.size() < 4
                || before.angularVelocityRadiansPerSecond().length() > 0.05
                || after.angularVelocityRadiansPerSecond().length() < 1.0) {
            return false;
        }
        WorldVector sum = WorldVector.ZERO;
        WorldVector normal = patches.get(0).sweep.normal();
        WorldPoint centre = before.frame().toWorld(before.mass().centreOfMassInModel());
        for (var patch : patches) {
            if (patch.sweep.normal().dot(normal) < 0.999) {
                return false;
            }
            sum = sum.plus(patch.sweep.point().minus(centre));
        }
        WorldVector approach = before.linearVelocityMetresPerSecond();
        return sum.scaled(1.0 / patches.size()).cross(normal).length() < 0.25
                && approach.cross(normal).length() < 0.25;
    }

    private Reason admit(Body sweptA, Body sweptB, Body responseA, Body responseB,
            Patch patch, CollisionConfig config, Work work) {
        Body a = responseA;
        Body b = responseB;
        Reason refusal = readiness(a);
        if (refusal == null && b != null) {
            refusal = readiness(b);
        }
        if (refusal != null) {
            work.add(a, b, Classification.UNAVAILABLE, refusal);
            return refusal;
        }
        var hit = patch.sweep;
        WorldPoint point = hit.point();
        WorldVector normal = hit.normal();
        WorldVector velocityA = pointVelocity(sweptA, point, hit.fraction());
        WorldVector velocityB = b == null ? WorldVector.ZERO : pointVelocity(sweptB, point, hit.fraction());
        double closing = -velocityA.minus(velocityB).dot(normal);
        double geometryLimit = b != null || closing <= MIN_WALL_SPEED
                || loadedAtFace(sweptA, responseA, patch, work)
                ? 300 : wallLimit(a, patch.b.at, normal);
        double limit = Math.min(config.caps().maxImpactSpeed(), geometryLimit);
        if (closing > limit + 1.0e-5) {
            work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.OUT_OF_ENVELOPE);
            return Reason.OUT_OF_ENVELOPE;
        }
        WorldVector reactionB = b == null ? WorldVector.ZERO : b.deltaVelocity;
        var response = CollisionResponse.classify(closing, a.deltaVelocity, reactionB, normal, a.before.fixed(),
                b == null || b.before.fixed());
        if ((response == CollisionResponse.MEASURED || response == CollisionResponse.NO_RESPONSE)
                && !reachesContact(sweptA, sweptB, hit, response == CollisionResponse.MEASURED && sweptA == a)) {
            work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.UNREACHED_GEOMETRY);
            return Reason.UNREACHED_GEOMETRY;
        }
        switch (response) {
            case NON_DAMAGING_REST -> {
                if (b == null && normal.y() > 0.98) {
                    rememberSupport(a, patch.a, patch.b);
                }
                work.add(a, b, Classification.NON_DAMAGING_REST, Reason.TOUCHING);
            }
            case NO_RESPONSE -> work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.NO_RESPONSE);
            case UNEXPLAINED_RESPONSE ->
                work.add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.UNEXPLAINED_RESPONSE);
            case MEASURED -> recordMeasured(sweptA, sweptB, a, b, patch, velocityA, velocityB, closing, work);
        }
        return switch (response) {
            case MEASURED -> Reason.MEASURED;
            case NO_RESPONSE -> Reason.NO_RESPONSE;
            case UNEXPLAINED_RESPONSE -> Reason.UNEXPLAINED_RESPONSE;
            case NON_DAMAGING_REST -> Reason.TOUCHING;
        };
    }

    private void recordMeasured(Body sweptA, Body sweptB, Body a, Body b, Patch patch,
            WorldVector velocityA, WorldVector velocityB, double closing, Work work) {
        var hit = patch.sweep;
        var bodyA = witnessBody(sweptA, a, patch.a.at, hit, velocityA);
        CollisionWitness.Target target = b == null
                ? new CollisionWitness.Terrain(patch.b.at, patch.b.geometry.stateId())
                : witnessBody(sweptB, b, patch.b.at, hit, velocityB);
        var witness = new CollisionWitness(a.bounds.dimension(), bodyA, target, hit.point(), hit.normal(),
                hit.fraction(), closing, Optional.empty(), CollisionWitness.Confidence.MEASURED, sweptA.engine,
                CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, hit.separation());
        work.add(a, b, Classification.VALIDATED, Reason.MEASURED, witness);
    }

    private static boolean reachesContact(Body a, Body b, CollisionSweep.Result hit, boolean mayHaveRebounded) {
        WorldPoint pointA = observedContact(a, hit);
        WorldPoint pointB = b == null ? hit.point() : observedContact(b, hit);
        double gap = pointA.minus(pointB).dot(hit.normal());
        if (!mayHaveRebounded) {
            return gap <= CONTACT_REACH_SLOP_METRES;
        }
        WorldVector velocityA = observedPointVelocity(a, pointA);
        WorldVector velocityB = b == null ? WorldVector.ZERO : observedPointVelocity(b, pointB);
        double outward = Math.max(0, velocityA.minus(velocityB).dot(hit.normal()));
        double remaining = a.before.deltaSeconds() * (1 - hit.fraction());
        return gap <= CONTACT_REACH_SLOP_METRES + outward * remaining;
    }

    private static WorldPoint observedContact(Body body, CollisionSweep.Result hit) {
        ModelPoint local = body.motion.frame(hit.fraction()).toModel(hit.point());
        return body.after.sample().kinematics().frame().toWorld(local);
    }

    private static WorldVector observedPointVelocity(Body body, WorldPoint point) {
        if (body.after.fixed()) {
            return WorldVector.ZERO;
        }
        var state = body.after.sample().kinematics();
        WorldPoint centre = state.frame().toWorld(state.mass().centreOfMassInModel());
        return state.linearVelocityMetresPerSecond()
                .plus(state.angularVelocityRadiansPerSecond().cross(point.minus(centre)));
    }

    private void rememberSupport(Body body, Cell hull, Cell floor) {
        if (body.historical()) { return; }
        if (supports.size() < CollisionStepRing.MAX_BODIES) {
            supports.put(body.ship(), new FloorSupport(body.bounds.dimension(), hull.at, floor.at,
                    floor.geometry.stateId(), body.before.motionGeneration(), body.after.sample().callback()));
        }
    }

    /**
     * On a thin or oblique surface, require same-step evidence that the struck point stayed in
     * the witnessed solid, or rebounded within the available time. For an adjacent-step
     * response require the same hull point to reverse within continuous backing or slow
     * while still advancing inside the same full cell.
     * The measured reaction test and configured ceiling still apply.
     */
    private boolean loadedAtFace(Body swept, Body response, Patch patch, Work work) {
        var hit = patch.sweep;
        var rock = patch.b.at;
        var point = observedContact(swept, hit);
        double gap = point.minus(hit.point()).dot(hit.normal());
        var inside = new BlockCell(floor(point.x()), floor(point.y()), floor(point.z()));
        if (gap < -CONTACT_REACH_SLOP_METRES || gap <= 0 && inside.equals(rock)) {
            // A high speed, oblique entry can already have traversed the surface voxel.
            // Require solid backing through the measured point, including the intervening layer.
            if (!inside.equals(rock) && !solidCover(swept, rock, inside, work)) {
                return swept == response && observedPointVelocity(swept, point).dot(hit.normal())
                        > CollisionResponse.REST_SPEED && stillBearing(swept, patch, work);
            }
            if (swept == response) { return true; }
            // matchProvisional has checked adjacent samples, both original cells and the hull revision.
            // Trace the very same material point. A change to centre velocity alone is insufficient.
            ModelPoint local = swept.motion.frame(hit.fraction()).toModel(hit.point());
            var end = response.after.sample().kinematics().frame().toWorld(local);
            var last = new BlockCell(floor(end.x()), floor(end.y()), floor(end.z()));
            double inward = -observedPointVelocity(response, end).dot(hit.normal());
            if (inward >= -CollisionResponse.REST_SPEED) {
                // Crushing need not reverse motion. Both endpoints of the response must
                // still be in the same solid voxel. Neither a through-pass nor braking
                // after slipping off the side can qualify from the earlier entry alone.
                if (inward < 0 || !last.equals(inside)) { return false; }
                double incoming = -observedPointVelocity(swept, point).dot(hit.normal());
                double advance = point.minus(end).dot(hit.normal());
                double dt = response.before.deltaSeconds();
                return incoming - inward >= CollisionResponse.RESPONSE_FLOOR
                        && advance > 0 && advance + CONTACT_REACH_SLOP_METRES >= inward * dt
                        && advance <= incoming * dt + CONTACT_REACH_SLOP_METRES;
            }
            return last.equals(inside) || solidCover(response, inside, last, work)
                    || reboundedOffSide(response, hit.normal(), point, end, inside, last, work);
        }
        return swept == response && gap >= -CONTACT_REACH_SLOP_METRES && reachesContact(swept, null, hit, true)
                && observedPointVelocity(response, point).dot(hit.normal()) >= -CollisionResponse.REST_SPEED;
    }

    // The adjacent sample started inside verified full rock. A corner may rebound through a
    // lateral edge into air. Require retreat along the original load normal as well as motion
    // through that one side, both explained by the measured point velocity in this step.
    private boolean reboundedOffSide(Body response, WorldVector normal, WorldPoint point, WorldPoint end,
            BlockCell inside, BlockCell last, Work work) {
        var side = new WorldVector(last.x() - inside.x(), last.y() - inside.y(), last.z() - inside.z());
        if (side.dot(side) != 1 || Math.abs(side.dot(normal)) > 0.05) { return false; }
        var travel = end.minus(point);
        var velocity = observedPointVelocity(response, end);
        double dt = response.before.deltaSeconds();
        double retreat = travel.dot(normal);
        double lateral = travel.dot(side);
        return retreat > 0 && retreat <= velocity.dot(normal) * dt + CONTACT_REACH_SLOP_METRES
                && velocity.dot(side) > 0 && lateral > 0
                && lateral <= velocity.dot(side) * dt + CONTACT_REACH_SLOP_METRES
                && work.read(BlockRegion.of(last))
                && geometry.terrainCell(response.bounds.dimension(), last).shape() == CollisionGeometryPort.Shape.EMPTY;
    }

    // A point can leave a side edge while the same two cells still bear on the entry face.
    // Re-test those cells at the observed pose. Reject a near miss, side contact or exit.
    private static boolean stillBearing(Body body, Patch patch, Work work) {
        if (!work.cellPair() || !work.test()) { return false; }
        var frame = body.after.sample().kinematics().frame();
        var grid = new ShipFrame(frame.dimension(), ModelPoint.ORIGIN, new WorldPoint(0, 0, 0), Rotation.IDENTITY, 1);
        var hull = new CollisionSweep.Motion(frame, ModelPoint.ORIGIN, WorldVector.ZERO, WorldVector.ZERO);
        var ground = new CollisionSweep.Motion(grid, ModelPoint.ORIGIN, WorldVector.ZERO, WorldVector.ZERO);
        var end = CollisionSweep.first(hull, BlockRegion.of(patch.a.at), ground, BlockRegion.of(patch.b.at));
        return end.status() == CollisionSweep.Status.OVERLAP && end.normal().dot(patch.sweep.normal()) >= 0.95;
    }

    // A rectangular cover is conservative on oblique tracks. No air or unavailable cells.
    private boolean solidCover(Body body, BlockCell start, BlockCell end, Work work) {
        var cover = BlockRegion.between(start, end);
        return work.read(cover) && visit(cover, cell -> geometry.terrainCell(body.bounds.dimension(), cell)
                .shape() == CollisionGeometryPort.Shape.FULL_CELL);
    }

    private double wallLimit(Body a, BlockCell front, WorldVector normal) {
        // The 300 m/s qualification is a three-full-cell axial wall (ADR-0166). The weaker
        // qualification applies to edges, oblique targets, partial cells and unread backing.
        int x = Math.abs(normal.x()) > 0.999999 ? (int) -Math.signum(normal.x()) : 0;
        int y = Math.abs(normal.y()) > 0.999999 ? (int) -Math.signum(normal.y()) : 0;
        int z = Math.abs(normal.z()) > 0.999999 ? (int) -Math.signum(normal.z()) : 0;
        if (x == 0 && y == 0 && z == 0) {
            return MIN_WALL_SPEED;
        }
        for (int depth = 1; depth <= 2; depth++) {
            if (geometry.terrainCell(a.bounds.dimension(), front.offset(x * depth, y * depth, z * depth)).shape()
                    != CollisionGeometryPort.Shape.FULL_CELL) {
                return MIN_WALL_SPEED;
            }
        }
        return 300;
    }

    private static Reason readiness(Body body) {
        if (body.before.loadFreeze() || body.after.loadFreeze()) {
            return Reason.LOAD_FREEZE;
        }
        if (body.before.sleeping() && body.after.sleeping() && !body.before.fixed()) {
            return Reason.SLEEPING;
        }
        if (body.before.unmodelledForces() || body.after.unmodelledForces()
                || (!body.before.fixed() && body.before.knownLinearAcceleration().isEmpty())) {
            return Reason.UNMODELLED_FORCES;
        }
        var first = body.before.sample().kinematics();
        var second = body.after.sample().kinematics();
        if (body.motion.travel().length() > 0.02 && first.frame().equals(second.frame())
                && body.deltaVelocity.length() <= CollisionResponse.RESPONSE_FLOOR) {
            return Reason.BODY_FROZEN;
        }
        return null;
    }

    private static boolean rest(Body body) {
        return body.before.fixed() || (body.motion.travel().length()
                <= CollisionResponse.REST_SPEED * body.before.deltaSeconds()
                && body.motion.spin().length() < 0.001);
    }

    private static WorldVector pointVelocity(Body body, WorldPoint point, double fraction) {
        if (body.before.fixed()) {
            return WorldVector.ZERO;
        }
        var first = body.before.sample().kinematics();
        WorldVector pointOffset = point.minus(body.motion.frame(fraction).toWorld(body.motion.pivot()));
        return first.linearVelocityMetresPerSecond().plus(first.angularVelocityRadiansPerSecond().cross(pointOffset));
    }

    /** Issue #676 (C9): the slowest slip a sliding witness reports, m/s; below it a hull is creeping or at rest. */
    static final double SLIDE_MIN_SPEED = 0.5;
    /** Issue #676 (C9): the fastest a sliding hull may move along the support normal, m/s; faster is an impact. */
    static final double SLIDE_MAX_NORMAL_SPEED = 1.0;
    /**
     * Issue #676 (C9): a sliding witness's closing speed when the hull is not approaching the ground at all. A witness
     * must close; this floor puts no measurable impact work on the episode (the impact solution scales with its
     * square), so the work a slide admits is its measured sliding work alone.
     */
    static final double SLIDE_CLOSING_FLOOR = 1.0e-3;
    /** Issue #676 (C9): the ground must hold up at least half the hull's weight over the step for a slide. */
    static final double SLIDE_SUPPORT_FRACTION = 0.5;
    /** Standard gravity, m/s^2: the scale of the support a resting or sliding hull's ground supplies. */
    static final double STANDARD_GRAVITY = 9.80665;

    /**
     * Issue #676 (C9): a hull already resting its keel on a full ground cell keeps sliding along it. No cell newly
     * meets the ground, so the sweep reports only the standing overlap; the contact is witnessed from that overlap,
     * the hull's measured slip at the contact and its measured support response (the ground holding up at least half
     * her weight).
     * A hull lifting off, falling in, creeping or unsupported is not a slide.
     */
    private static Optional<CollisionWitness> sliding(Body a, Cell hull, Cell ground) {
        if (a.before.fixed()) {
            return Optional.empty();
        }
        WorldVector normal = new WorldVector(0, 1, 0);
        WorldPoint point = new WorldPoint(ground.at.x() + 0.5, ground.at.y() + 1.0, ground.at.z() + 0.5);
        WorldVector velocity = pointVelocity(a, point, 0);
        double normalSpeed = velocity.dot(normal);
        double slip = velocity.minus(normal.scaled(normalSpeed)).length();
        if (slip < SLIDE_MIN_SPEED || Math.abs(normalSpeed) > SLIDE_MAX_NORMAL_SPEED
                || a.deltaVelocity.dot(normal) <= SLIDE_SUPPORT_FRACTION * STANDARD_GRAVITY * a.before.deltaSeconds()) {
            return Optional.empty();
        }
        var frame = a.motion.frame(0);
        var sample = a.before.sample();
        var body = new CollisionWitness.Body(sample, sample, a.after.sample(), frame, hull.at, frame.toModel(point),
                frame.toModel(normal), velocity,
                Optional.of(a.deltaVelocity.scaled(sample.kinematics().mass().massKg())));
        return Optional.of(new CollisionWitness(frame.dimension(), body,
                new CollisionWitness.Terrain(ground.at, ground.geometry.stateId()), point, normal, 0,
                Math.max(SLIDE_CLOSING_FLOOR, -normalSpeed), Optional.empty(), CollisionWitness.Confidence.MEASURED,
                a.engine, CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0));
    }

    /** Issue #676 (C9): the least separating response two sliding hulls must show over a step, m/s. */
    static final double SLIDE_PAIR_RESPONSE = 0.01;

    /**
     * Issue #676 (C9): two hulls already overlapping flank to flank keep sliding past each other. The contact is
     * witnessed at the midpoint of the first overlapping cells, along the overlap's normal (B to A), from their
     * measured relative slip there and a measured separating response: the engine pushing them apart is the normal
     * force. Approaching or parting faster than {@link #SLIDE_MAX_NORMAL_SPEED} is not a slide.
     */
    private static Optional<CollisionWitness> slidingPair(Body a, Body b, Cell cellA, Cell cellB, WorldVector normal) {
        if (a.before.fixed() && b.before.fixed()) {
            return Optional.empty();
        }
        var frameA = a.motion.frame(0);
        var frameB = b.motion.frame(0);
        WorldPoint centreA = frameA.toWorld(cellA.at.centreInModel());
        WorldPoint centreB = frameB.toWorld(cellB.at.centreInModel());
        WorldPoint point = centreA.plus(centreB.minus(centreA).scaled(0.5));
        WorldVector velocityA = pointVelocity(a, point, 0);
        WorldVector velocityB = pointVelocity(b, point, 0);
        WorldVector relative = velocityA.minus(velocityB);
        double normalSpeed = relative.dot(normal);
        double slip = relative.minus(normal.scaled(normalSpeed)).length();
        double separating = a.deltaVelocity.minus(b.deltaVelocity).dot(normal);
        if (slip < SLIDE_MIN_SPEED || Math.abs(normalSpeed) > SLIDE_MAX_NORMAL_SPEED
                || separating <= SLIDE_PAIR_RESPONSE) {
            return Optional.empty();
        }
        var sampleA = a.before.sample();
        var sampleB = b.before.sample();
        var bodyA = new CollisionWitness.Body(sampleA, sampleA, a.after.sample(), frameA, cellA.at,
                frameA.toModel(point), frameA.toModel(normal), velocityA, a.before.fixed() ? Optional.empty()
                        : Optional.of(a.deltaVelocity.scaled(sampleA.kinematics().mass().massKg())));
        var bodyB = new CollisionWitness.Body(sampleB, sampleB, b.after.sample(), frameB, cellB.at,
                frameB.toModel(point), frameB.toModel(normal), velocityB, b.before.fixed() ? Optional.empty()
                        : Optional.of(b.deltaVelocity.scaled(sampleB.kinematics().mass().massKg())));
        return Optional.of(new CollisionWitness(frameA.dimension(), bodyA, bodyB, point, normal, 0,
                Math.max(SLIDE_CLOSING_FLOOR, -normalSpeed), Optional.empty(), CollisionWitness.Confidence.MEASURED,
                a.engine, CollisionWitness.Provenance.SWEPT_OCCUPIED_CELLS_AND_BODY_RESPONSE, 0));
    }

    private static CollisionWitness.Body witnessBody(Body swept, Body response, BlockCell cell,
            CollisionSweep.Result hit, WorldVector pointVelocity) {
        var atContact = swept.motion.frame(hit.fraction());
        var sample = response.before.sample();
        return new CollisionWitness.Body(swept.before.sample(), sample, response.after.sample(), atContact, cell,
                atContact.toModel(hit.point()), atContact.toModel(hit.normal()), pointVelocity,
                response.before.fixed() ? Optional.empty()
                        : Optional.of(response.deltaVelocity.scaled(sample.kinematics().mass().massKg())));
    }

    private static final class Work {
        final Map<TerrainRegion, List<Cell>> terrain = new HashMap<>();
        int cachedCells;
        final Map<DimensionKey, List<Body>> latest = new java.util.LinkedHashMap<>();
        final List<YieldContact.Plan> plans = new ArrayList<>();
        int quoted;
        boolean predicting;
        final List<Result> results = new ArrayList<>();
        final Map<Reason, Integer> counts = new EnumMap<>(Reason.class);
        int pairChecks;
        int pairs;
        int cellPairs;
        int tests;
        /** Simultaneous first-contact patches beyond {@link #MAX_PATCHES_PER_PAIR}, not kept. */
        int truncatedPatches;
        int cells;
        long age;
        final List<Long> physicsCaptureCostsNanos = new ArrayList<>();
        final List<Pose> poses = new ArrayList<>();
        // The episode book first sees new witnesses after this drain. Preserve departure
        // poses on subsequent steps of the same drain without watching unrelated ships.
        final Set<ShipHandle> measured = new java.util.HashSet<>();
        Reason queryFailure;

        int stepCells;
        int stepTests;
        int stepCellPairs;

        void beginStep() {
            stepCells = 0;
            stepTests = 0;
            stepCellPairs = 0;
        }

        boolean read(BlockRegion region) {
            return read(region.cellCount());
        }

        boolean read(long count) {
            if (count > MAX_QUERY_CELLS - stepCells || count > (long) MAX_QUERY_CELLS * MAX_STEPS_BUDGETED - cells) {
                return false;
            }
            stepCells += (int) count;
            cells += (int) count;
            return true;
        }

        boolean cellPair() {
            cellPairs++;
            return ++stepCellPairs <= MAX_CELL_PAIRS && cellPairs <= MAX_CELL_PAIRS * MAX_STEPS_BUDGETED;
        }

        boolean test() {
            if (stepTests >= MAX_TESTS || tests >= MAX_TESTS * MAX_STEPS_BUDGETED) {
                return false;
            }
            stepTests++;
            tests++;
            return true;
        }

        boolean roomFor(int outputs) {
            return outputs <= MAX_OUTPUTS - results.size();
        }

        boolean pair(Body a, Body b) {
            if (pairs >= MAX_PAIRS || results.size() >= MAX_OUTPUTS) {
                add(a, b, Classification.UNAVAILABLE, Reason.BUDGET);
                return false;
            }
            pairs++;
            return true;
        }

        void noHit(Body a, Body b) {
            if (a.deltaVelocity.length() > CollisionResponse.RESPONSE_FLOOR
                    || b != null && b.deltaVelocity.length() > CollisionResponse.RESPONSE_FLOOR) {
                add(a, b, Classification.UNCERTAIN_DEFERRED, Reason.UNEXPLAINED_RESPONSE);
            } else {
                count(Reason.SEPARATED);
                if (b != null && roomFor(1)) {
                    results.add(new Result(Classification.NEAR_MISS, Reason.SEPARATED, a.after.sample().callback(),
                            a.ship(), Optional.of(b.ship()), Optional.empty()));
                }
            }
        }

        void add(Body a, Body b, Classification classification, Reason reason) {
            add(a, b, classification, reason, null);
        }

        void add(Body a, Body b, Classification classification, Reason reason, CollisionWitness witness) {
            if (a.historical() && witness != null && (reason != Reason.MEASURED
                    || a.removed.stream().anyMatch(cell -> PairScan.distance(cell, witness.bodyA().cell()) <= 1))) {
                add(Classification.UNAVAILABLE, Reason.HULL_REMOVED, a.after.sample().callback(), a.ship(), null);
                return;
            }
            count(reason);
            if (results.size() < MAX_OUTPUTS) {
                if (reason == Reason.MEASURED && witness != null) {
                    measured.add(a.ship());
                    if (b != null) { measured.add(b.ship()); }
                }
                results.add(new Result(classification, reason, a.after.sample().callback(), a.ship(),
                        Optional.ofNullable(b).map(Body::ship), Optional.ofNullable(witness)));
            }
        }

        void add(Classification classification, Reason reason, long callback, ShipHandle a, ShipHandle b) {
            count(reason);
            if (results.size() < MAX_OUTPUTS) {
                results.add(new Result(classification, reason, callback, a, Optional.ofNullable(b), Optional.empty()));
            }
        }

        void count(Reason reason) {
            counts.merge(reason, 1, Integer::sum);
        }
    }
}
