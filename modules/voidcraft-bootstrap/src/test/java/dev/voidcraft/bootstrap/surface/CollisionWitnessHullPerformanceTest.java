package dev.voidcraft.bootstrap.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import dev.voidcraft.bootstrap.scenario.EndeavourHull;
import dev.voidcraft.bootstrap.scenario.StrakeHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Classification;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Measures the production tracker over generated hulls with a repeatable, synthetic physics step window. */
@Tag("capital")
final class CollisionWitnessHullPerformanceTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final CollisionWitness.Engine ENGINE = new CollisionWitness.Engine("in-process", "fixture");
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(100, 0, 0, 0, 100, 0, 0, 0, 100);
    private static final int WARMUP = 2_000;
    private static final int SAMPLES = 600;

    @Test
    void endeavour() {
        measure(new SurfaceFixture("endeavour", EndeavourHull.blueprint().asSource()));
    }

    @Test
    void strake() {
        measure(new SurfaceFixture("strake", StrakeHull.blueprint().asSource()));
    }

    @Test
    void tempest() {
        measure(new SurfaceFixture("tempest", new CoscoHull(HullProfile.TEMPEST)));
    }

    @Test
    void cosco() {
        measure(new SurfaceFixture("cosco", new CoscoHull(HullProfile.COSCO)));
    }

    private static void measure(SurfaceFixture fixture) {
        // The portmost solid cell has clear space on +X. Only one terrain voxel is in the swept path.
        BlockCell skin = fixture.extreme(0, 1);
        BlockCell wall = skin.offset(2, 0, 0);
        BlockRegion focus = SurfaceFixture.boxAround(skin);
        for (int i = 0; i < 4_000 && !fixture.query(focus).usable(); i++) {
            fixture.index.demand(fixture.key, focus, fixture.now());
            fixture.index.tick(fixture.now());
        }
        var surface = fixture.query(focus);
        assertTrue(surface.usable(), fixture.name + " local surface ready");
        assertEquals(SurfaceCellState.EXTERIOR, surface.state(skin));
        var status = fixture.index.status(fixture.key).orElseThrow();
        if (fixture.source instanceof CoscoHull) {
            assertTrue(status.readSections() < status.boxSections(), fixture.name + " ready before a full hull read");
        }
        var geometry = new LocalGeometry(fixture, BlockRegion.of(wall));
        var ring = new CollisionStepRing(CollisionStepRing.CAPACITY);
        var producer = ring.producer();
        var mass = new MassProperties(100.0 * fixture.occupied.cardinality(), ModelPoint.ORIGIN);
        var steps = List.of(step(fixture.handle, mass, 1, 0.45, 18), step(fixture.handle, mass, 2, 0.75, 18),
                step(fixture.handle, mass, 3, 0.99, -0.2));
        var state = new ResidentState(steps.get(2).bodies().get(0).sample().kinematics());
        long now = steps.get(2).capturedNanos() + 1;
        long[] game = new long[SAMPLES];
        long[] offer = new long[SAMPLES];
        long[] allocations = new long[SAMPLES];
        ThreadMXBean threads = ManagementFactory.getThreadMXBean() instanceof ThreadMXBean bean
                && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled() ? bean : null;
        long sectionReads = fixture.port.reads;
        int pairs = 0;
        int tests = 0;
        int cells = 0;
        int highWater = 0;
        for (int i = -WARMUP; i < SAMPLES; i++) {
            // Each trial starts with the same two consecutive motions and fresh tracker history.
            var tracker = new CollisionWitnessTracker(ring, fixture.index, fixture.directory, state,
                    fixture.port, geometry, ignored -> ActuatorGeneration.INITIAL);
            var tick = fixture.now();
            long offerStarted = System.nanoTime();
            for (var step : steps) {
                producer.offer(step);
            }
            long offerNanos = System.nanoTime() - offerStarted;
            long allocatedBefore = threads == null ? 0 : threads.getCurrentThreadAllocatedBytes();
            long started = System.nanoTime();
            tracker.ingest();
            tracker.discover(tick, CollisionConfig.GATES_OFF, now);
            long gameNanos = System.nanoTime() - started;
            long allocated = threads == null ? 0 : threads.getCurrentThreadAllocatedBytes() - allocatedBefore;

            var report = tracker.latest();
            assertEquals(0, report.ringDropped());
            assertEquals(steps.size(), report.ringHighWater());
            assertFalse(report.counts().containsKey(Reason.BUDGET), report::toString);
            assertTrue(report.candidatePairs() > 0 && report.candidatePairs() <= 2, report::toString);
            assertTrue(report.sweptTests() > 0 && report.sweptTests() <= 16, report::toString);
            assertTrue(report.cellsRead() > 0 && report.cellsRead() <= 64, report::toString);
            var hits = report.results().stream().filter(row -> row.classification() == Classification.VALIDATED)
                    .toList();
            assertEquals(1, hits.size(), report::toString);
            var witness = hits.get(0).witness().orElseThrow();
            assertEquals(skin, witness.bodyA().cell());
            assertEquals(new CollisionWitness.Terrain(wall, 1), witness.bodyB());
            assertEquals(new WorldVector(-1, 0, 0), witness.normal());
            assertEquals(wall.x(), witness.point().x(), 1.0e-7);
            if (i >= 0) {
                game[i] = gameNanos;
                offer[i] = offerNanos;
                allocations[i] = allocated;
                pairs = Math.max(pairs, report.candidatePairs());
                tests = Math.max(tests, report.sweptTests());
                cells = Math.max(cells, report.cellsRead());
                highWater = Math.max(highWater, report.ringHighWater());
            }
        }
        assertEquals(sectionReads, fixture.port.reads, "local contact discovery needs no storage section reads");
        System.out.printf(Locale.ROOT,
                "COLLISION_HULL %s blocks=%d trials=%d readySections=%d/%d querySectionReads=%d "
                        + "candidatePairsMax=%d sweptTestsMax=%d cellsReadMax=%d ringHighWater=%d/%d ringDropped=0 "
                        + "gameP95Us=%.2f gameAllocP95Bytes=%s ringOfferBatchP95Us=%.2f%n",
                fixture.name, fixture.occupied.cardinality(), SAMPLES, status.readSections(), status.boxSections(),
                fixture.port.reads - sectionReads, pairs, tests, cells, highWater, CollisionStepRing.CAPACITY,
                SurfaceFixture.percentile(game, 0.95) / 1_000.0,
                threads == null ? "unavailable" : Long.toString(SurfaceFixture.percentile(allocations, 0.95)),
                SurfaceFixture.percentile(offer, 0.95) / 1_000.0);
    }

    private static CollisionStepRing.Step step(ShipHandle ship, MassProperties mass, long callback, double x,
            double speed) {
        var frame = new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(x, 0, 0), Rotation.IDENTITY, 1);
        var kinematics = new ShipKinematics(ship, frame, mass, INERTIA, new WorldVector(speed, 0, 0),
                WorldVector.ZERO, new TickStamp(1), callback);
        long captured = callback * 16_666_667L;
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, callback, captured);
        var body = new CollisionStepRing.Body(sample, 1.0 / 60, false, false, false, false, 1,
                Optional.of(WorldVector.ZERO));
        return new CollisionStepRing.Step(SPACE, callback, callback, captured, List.of(body), ENGINE, 0);
    }

    private record ResidentState(ShipKinematics kinematics) implements ShipStatePort {
        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            return kinematicsOf(ship).map(ShipKinematics::frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            assertEquals(kinematics.ship(), ship);
            return ShipResult.of(kinematics);
        }
    }

    private record LocalGeometry(SurfaceFixture fixture, BlockRegion wall) implements CollisionGeometryPort {
        private static final Cell EMPTY = new Cell(Shape.EMPTY, 0);
        private static final Cell TERRAIN = new Cell(Shape.FULL_CELL, 1);
        private static final Cell HULL = new Cell(Shape.FULL_CELL, 2);

        @Override
        public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
            long xSections = sectionSpan(query.min().x(), query.max().x());
            long ySections = sectionSpan(query.min().y(), query.max().y());
            long zSections = sectionSpan(query.min().z(), query.max().z());
            if (xSections * ySections * zSections > limit) {
                return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
            }
            return ShipResult.of(query.contains(wall.min()) ? List.of(wall) : List.of());
        }

        private static long sectionSpan(int min, int max) {
            return (long) (max >> 4) - (min >> 4) + 1;
        }

        @Override
        public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
            return wall.contains(cell) ? TERRAIN : EMPTY;
        }

        @Override
        public long motionGeneration(ShipHandle ship) {
            return 1;
        }

        @Override
        public Cell hullCell(ShipHandle ship, BlockCell cell) {
            return fixture.extent.contains(cell) && fixture.occupied.get(fixture.ref(cell.x(), cell.y(), cell.z()))
                    ? HULL : EMPTY;
        }
    }
}
