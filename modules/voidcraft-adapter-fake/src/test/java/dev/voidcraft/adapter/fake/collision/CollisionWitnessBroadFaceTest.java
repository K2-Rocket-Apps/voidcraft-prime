package dev.voidcraft.adapter.fake.collision;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #650/#651 live finding: a broad flat keel that lands off the block grid touches up to four ground cells under
 * every hull cell in the same instant. The 2026-12-12 filmed run dropped a 7x7 hull at 38 m/s and the tracker threw
 * the whole impact away as {@code BUDGET} because the simultaneous patches exceeded its per-pair cap, so only a
 * 1.4 m/s rebound was ever witnessed. A 12x12 keel here makes 576 simultaneous patches: the impact must be witnessed.
 */
final class CollisionWitnessBroadFaceTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final int SIZE = 12;
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final MassProperties MASS = new MassProperties(14_400, new ModelPoint(6, 0.5, 6));
    private static final InertiaTensor INERTIA = InertiaTensor.rowMajor(1e6, 0, 0, 0, 1e6, 0, 0, 0, 1e6);
    private final FakeShipWorld world = new FakeShipWorld();
    private final CollisionStepRing ring = new CollisionStepRing(4);
    private final HullSurfaceIndex surfaces = new HullSurfaceIndex(world.directory(), world.blocks());
    private final Floor floor = new Floor();
    private final CollisionWitnessTracker tracker = new CollisionWitnessTracker(ring, surfaces, world.directory(),
            world.state(), world.blocks(), floor, ignored -> ActuatorGeneration.INITIAL);
    private final ShipHandle ship;

    CollisionWitnessBroadFaceTest() {
        world.sectionReads(true);
        Map<BlockCell, BlockTypeId> keel = new HashMap<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                keel.put(new BlockCell(x, 0, z), PLATE);
            }
        }
        var key = world.addShip(frame(0.2), MASS, keel);
        ship = world.directory().resolve(key).orElseThrow();
        surfaces.demand(key, new TickStamp(1));
        surfaces.tick(new TickStamp(1));
    }

    @Test
    void aBroadKeelLandingOffTheGridIsWitnessedNotDiscardedAsOverBudget() {
        offer(1, 0.2, -10);
        offer(2, 0.0, 0.2);
        tracker.ingest();
        tracker.discover(new TickStamp(2), CollisionConfig.GATES_OFF, 11);
        var report = tracker.latest();
        assertFalse(report.counts().containsKey(Reason.BUDGET), report::toString);
        List<CollisionWitness> witnesses = report.results().stream()
                .filter(row -> row.classification() == Classification.VALIDATED)
                .flatMap(row -> row.witness().stream()).toList();
        assertFalse(witnesses.isEmpty(), report::toString);
        for (CollisionWitness witness : witnesses) {
            assertTrue(witness.closingSpeed() > 9.9, "the impact speed, not a rebound: " + witness.closingSpeed());
            assertTrue(witness.normal().y() > 0.99, "ground pushes the keel up: " + witness.normal());
        }
    }

    private static ShipFrame frame(double y) {
        // Off the block grid by half a block in x and z: every keel cell overhangs four floor cells.
        return new ShipFrame(SPACE, ModelPoint.ORIGIN, new WorldPoint(0.5, y, 0.5), Rotation.IDENTITY, 1);
    }

    private void offer(long step, double y, double vy) {
        var kinematics = new ShipKinematics(ship, frame(y), MASS, INERTIA, new WorldVector(0, vy, 0),
                WorldVector.ZERO, new TickStamp(1), step);
        var sample = new CollisionWitness.Sample(kinematics, ActuatorGeneration.INITIAL, 1, step, step);
        var body = new CollisionStepRing.Body(sample, 0.05, false, false, false, false, floor.motionGeneration,
                Optional.of(WorldVector.ZERO));
        ring.producer().offer(new CollisionStepRing.Step(SPACE, step, step, step, List.of(body),
                new CollisionWitness.Engine("fake", "test"), 0));
    }

    /** A stone floor whose top face is y = 0, wider than the keel. */
    private static final class Floor implements CollisionGeometryPort {
        private final long motionGeneration = 1;

        @Override
        public ShipResult<List<BlockRegion>> terrainSections(DimensionKey dimension, BlockRegion query, int limit) {
            int minX = Math.max(query.min().x(), -2);
            int maxX = Math.min(query.max().x(), SIZE + 2);
            int minZ = Math.max(query.min().z(), -2);
            int maxZ = Math.min(query.max().z(), SIZE + 2);
            if (query.min().y() > -1 || query.max().y() < -1 || minX > maxX || minZ > maxZ) {
                return ShipResult.of(List.of());
            }
            return ShipResult.of(List.of(BlockRegion.between(new BlockCell(minX, -1, minZ),
                    new BlockCell(maxX, -1, maxZ))));
        }

        @Override
        public Cell terrainCell(DimensionKey dimension, BlockCell cell) {
            boolean floor = cell.y() == -1 && cell.x() >= -2 && cell.x() <= SIZE + 2 && cell.z() >= -2
                    && cell.z() <= SIZE + 2;
            return new Cell(floor ? Shape.FULL_CELL : Shape.EMPTY, 1);
        }

        @Override
        public long motionGeneration(ShipHandle handle) {
            return motionGeneration;
        }

        @Override
        public Cell hullCell(ShipHandle handle, BlockCell cell) {
            boolean keel = cell.y() == 0 && cell.x() >= 0 && cell.x() < SIZE && cell.z() >= 0 && cell.z() < SIZE;
            return new Cell(keel ? Shape.FULL_CELL : Shape.EMPTY, 2);
        }
    }
}
