package dev.voidcraft.adapter.fake.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.collision.CollisionGeometryPort;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Classification;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.surface.HullSurfaceIndex;
import dev.voidcraft.model.block.BlockTypeId;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class CollisionWitnessTrackerTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final BlockCell HULL = new BlockCell(0, 0, 0);
    private static final BlockCell WALL = new BlockCell(2, 0, 0);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final MassProperties MASS = new MassProperties(100, new BlockCell(0, 0, 0).centreInModel());
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(16, 0, 0, 0, 16, 0, 0, 0, 16);
    private final FakeShipWorld world = new FakeShipWorld();
    private final CollisionStepRing ring = new CollisionStepRing(4);
    private final HullSurfaceIndex surfaces = new HullSurfaceIndex(world.directory(), world.blocks());
    private final Geometry geometry = new Geometry();
    private ActuatorGeneration generation = ActuatorGeneration.INITIAL;
    private final CollisionWitnessTracker tracker = new CollisionWitnessTracker(ring, surfaces, world.directory(),
            world.state(), world.blocks(), geometry, ignored -> generation);
    private final ShipHandle ship;

    CollisionWitnessTrackerTest() {
        world.sectionReads(true);
        var key = world.addShip(frame(0.8), MASS, Map.of(HULL, PLATE));
        ship = world.directory().resolve(key).orElseThrow();
        surfaces.demand(key, new TickStamp(1));
        surfaces.tick(new TickStamp(1));
    }

    @Test
    void collisionNeedsGeometryAndResponse() {
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        run();
        var witness = onlyWitness();
        assertEquals(new WorldVector(-1, 0, 0), witness.normal());
        assertEquals(2, witness.point().x(), 1.0e-8);
        assertEquals(1, witness.bodyA().point().x(), 1.0e-8);
        assertEquals(0.4, witness.stepFraction(), 1.0e-8);
        assertEquals(1, witness.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(2, witness.bodyA().after().kinematics().physTickIndex());
        assertEquals(new CollisionWitness.Terrain(WALL, 1), witness.bodyB());
    }

    @Test
    void responseCanArriveAtTheFollowingStepAfterFirstContact() {
        offer(1, 0.8, 10);
        offer(2, 1.3, 10);
        run();
        assertReason(Reason.NO_RESPONSE);
        offer(3, 1.25, -1);
        run();
        var witness = onlyWitness();
        assertEquals(1, witness.bodyA().before().kinematics().physTickIndex());
        assertEquals(2, witness.bodyA().beforeResponse().kinematics().physTickIndex());
        assertEquals(3, witness.bodyA().after().kinematics().physTickIndex());
        assertEquals(2, witness.point().x(), 1.0e-8);
    }

    @Test
    void responseWithoutAReachedContactIsRefused() {
        offer(1, 0.8, 10);
        offer(2, 0.75, -0.2);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
    }

    @Test
    void delayedResponseCannotRescueAnUnreachedContact() {
        offer(1, 0.8, 10);
        offer(2, 0.75, 10);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
        offer(3, 0.72, -0.2);
        run();
        assertReason(Reason.UNREACHED_GEOMETRY);
    }

    @Test
    void initialOverlapAndLostResidencyCannotProduceAWitness() {
        offer(1, 1.3, 10);
        offer(2, 1.25, -1);
        run();
        assertReason(Reason.INITIAL_OVERLAP);
        geometry.resident = false;
        offer(3, 1.2, -1);
        run();
        assertReason(Reason.UNLOADED);
    }

    @Test
    void distantOverspeedShipDoesNotQuarantineAnUnrelatedWallContact() {
        var distant = world.addShip(frame(1000), MASS, Map.of(HULL, PLATE));
        ShipHandle distantHandle = world.directory().resolve(distant).orElseThrow();
        offer(1, List.of(body(ship, 1, 0.8, 10), body(distantHandle, 1, 1000, 350)));
        offer(2, List.of(body(ship, 2, 0.99, -0.2), body(distantHandle, 2, 1017.5, 350)));
        run();
        assertTrue(tracker.latest().counts().containsKey(Reason.OUT_OF_ENVELOPE));
        assertEquals(ship, onlyWitness().bodyA().before().kinematics().ship());
    }

    @Test
    void lateMotionGenerationAndStaleActuatorsFailClosed() {
        offer(1, 0.8, 10);
        offer(2, 0.99, -0.2);
        geometry.motionGeneration++;
        run();
        assertReason(Reason.TELEPORTED);
        generation = generation.next();
        offer(3, 0.98, -0.2);
        run();
        assertReason(Reason.STALE_FRAME);
    }

    @Test
    void dimensionStepGapAndOverflowEraseContinuity() {
        offer(1, 0.8, 10);
        run();
        offer(3, 0.99, -0.2);
        run();
        assertReason(Reason.STEP_GAP);
        for (int i = 4; i <= 10; i++) {
            offer(i, 0.99, 0);
        }
        run();
        assertEquals(3, tracker.latest().ringDropped());
        assertReason(Reason.OVERRUN);
    }

    private void assertReason(Reason reason) {
        assertTrue(tracker.latest().counts().containsKey(reason), tracker.latest()::toString);
        assertTrue(tracker.latest().results().stream()
                .noneMatch(row -> row.classification() == Classification.VALIDATED));
    }

    private CollisionWitness onlyWitness() {
        var witnesses = tracker.latest().results().stream().flatMap(row -> row.witness().stream()).toList();
        assertEquals(1, witnesses.size(), tracker.latest()::toString);
        return witnesses.get(0);
    }

    private static ShipFrame frame(double x) {
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(x, 0, 0), Rotation.IDENTITY, 1);
    }

    private void offer(long step, double x, double vx) {
        offer(step, List.of(body(ship, step, x, vx)));
    }

    private void offer(long step, List<CollisionStepRing.Body> bodies) {
        ring.producer().offer(new CollisionStepRing.Step(SPACE, step, step, step, bodies,
                new CollisionWitness.Engine("fake", "test"), 0));
    }

    private CollisionStepRing.Body body(ShipHandle handle, long step, double x, double vx) {
        var kinematics = new ShipKinematics(handle, frame(x), MASS, INERTIA, new WorldVector(vx, 0, 0),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, step, step);
        return new CollisionStepRing.Body(sample, 0.05, false, false, false, false, geometry.motionGeneration,
                Optional.of(WorldVector.ZERO));
    }

    private void run() {
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.DEFAULTS, 11);
    }

    private static final class Geometry implements CollisionGeometryPort {
        private boolean resident = true;
        private long motionGeneration = 1;

        @Override
        public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
            if (!resident) {
                return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
            }
            return ShipResult.of(query.contains(WALL) ? List.of(BlockRegion.of(WALL)) : List.of());
        }

        @Override
        public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
            return new Cell(cell.equals(WALL) ? Shape.FULL_CELL : Shape.EMPTY, 1);
        }

        @Override
        public long motionGeneration(ShipHandle handle) {
            return motionGeneration;
        }

        @Override
        public Cell hullCell(ShipHandle handle, BlockCell cell) {
            return new Cell(cell.equals(HULL) ? Shape.FULL_CELL : Shape.EMPTY, 2);
        }
    }
}
