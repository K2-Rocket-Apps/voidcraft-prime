package dev.voidcraft.domain.drone;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.Test;

class DroneCollisionTest {
    private static final BlockCell CELL = new BlockCell(0, 0, 0);
    private static final DroneAirframeBounds LIGHT = DroneAirframeBounds.of(ComponentGrade.LIGHT, false);
    private static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");

    @Test
    void slabAndOpenDoorUseActualShapeRatherThanOccupiedVoxel() {
        ModelPoint pose = new ModelPoint(.5, .8, .5);
        assertFalse(DroneCollision.sweep(pose, pose, LIGHT, CELL,
                List.of(new BlockCollisionBox(0, 0, 0, 1, .5, 1))));
        assertTrue(DroneCollision.sweep(pose, pose, LIGHT, CELL, List.of(BlockCollisionBox.FULL_CELL)));
        assertFalse(DroneCollision.sweep(pose, pose, LIGHT, CELL, List.of()));
    }

    @Test
    void detectsThinObstacleBetweenBothEndsOfDiagonalSweep() {
        var small = new DroneAirframeBounds(.05, .1, .1);
        var a = new ModelPoint(-4, .5, -4);
        var b = new ModelPoint(4, .5, 4);
        var shape = List.of(new BlockCollisionBox(.48, 0, .48, .52, 1, .52));
        assertFalse(DroneCollision.sweep(a, a, small, CELL, shape));
        assertFalse(DroneCollision.sweep(b, b, small, CELL, shape));
        assertTrue(DroneCollision.sweep(a, b, small, CELL, shape));
    }

    @Test
    void cylinderRoundsCornersAndTangentContactIsNotPenetration() {
        var corner = new ModelPoint(1.4, .5, 1.4);
        assertFalse(DroneCollision.sweep(corner, corner, LIGHT, CELL, List.of(BlockCollisionBox.FULL_CELL)));
        var tangent = new ModelPoint(1 + LIGHT.radius(), .5, .5);
        assertFalse(DroneCollision.sweep(tangent, tangent, LIGHT, CELL, List.of(BlockCollisionBox.FULL_CELL)));
        assertTrue(DroneCollision.sweep(new ModelPoint(2, .5, .5), new ModelPoint(.5, .5, 2), LIGHT,
                CELL, List.of(BlockCollisionBox.FULL_CELL)));
    }

    @Test
    void verticalAndHorizontalOverlapMustHappenAtSameTime() {
        var a = new ModelPoint(-5, -5, .5);
        var b = new ModelPoint(5, 5, .5);
        assertFalse(DroneCollision.sweep(a, b, LIGHT, new BlockCell(-4, 4, 0),
                List.of(BlockCollisionBox.FULL_CELL)));
    }

    @Test
    void damagedCapitalLowerToolsNeedMoreSpace() {
        var pose = new ModelPoint(.5, 2.5, .5);
        assertFalse(DroneCollision.sweep(pose, pose, DroneAirframeBounds.of(ComponentGrade.CAPITAL, false), CELL,
                List.of(BlockCollisionBox.FULL_CELL)));
        assertTrue(DroneCollision.sweep(pose, pose, DroneAirframeBounds.of(ComponentGrade.CAPITAL, true), CELL,
                List.of(BlockCollisionBox.FULL_CELL)));
    }

    @Test
    void worldSweepIsContinuousAndPreservesRotatedPivot() {
        ShipFrame frame = new ShipFrame(DIMENSION, new ModelPoint(28_000_000, 40, 28_000_000),
                new WorldPoint(100, 50, 0), Rotation.ofAxisAngle(0, 0, 1, Math.PI / 2), 1);
        DroneSweepVolume volume = new DroneSweepVolume(frame,
                new ModelPoint(28_000_000, 40, 28_000_000),
                new ModelPoint(28_000_010, 40, 28_000_000), LIGHT, null);
        assertTrue(volume.intersects(new BlockCollisionBox(99.9, 55, -.1, 100.1, 55.01, .1)));
        assertFalse(volume.intersects(new BlockCollisionBox(104, 54, 0, 105, 55, 1)));
    }

    @Test
    void neighbouringShipUsesItsOwnModelFrame() {
        ShipFrame carrier = new ShipFrame(DIMENSION, new ModelPoint(28_000_000, 40, 28_000_000),
                new WorldPoint(100, 50, 0), Rotation.IDENTITY, 1);
        ShipFrame neighbour = new ShipFrame(DIMENSION, new ModelPoint(29_000_000, 60, 29_000_000),
                new WorldPoint(105, 50, 0), Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1);
        DroneSweepVolume volume = new DroneSweepVolume(carrier,
                new ModelPoint(28_000_000, 40, 28_000_000),
                new ModelPoint(28_000_010, 40, 28_000_000), LIGHT, neighbour);
        assertTrue(volume.intersects(new BlockCollisionBox(28_999_999.9, 59.9, 28_999_999.9,
                29_000_000.1, 60.1, 29_000_000.1)));
        assertFalse(volume.intersects(new BlockCollisionBox(104, 49, -1, 106, 51, 1)),
                "world coordinates must never be mistaken for neighbouring shipyard coordinates");
    }

    @Test
    void unknownScaleCannotProduceAnOptimisticClearance() {
        ShipFrame scaled = new ShipFrame(DIMENSION, new ModelPoint(0, 0, 0),
                new WorldPoint(0, 0, 0), Rotation.IDENTITY, 2);
        assertThrows(IllegalArgumentException.class, () -> new DroneSweepVolume(scaled,
                new ModelPoint(0, 0, 0), new ModelPoint(1, 0, 0), LIGHT, null));
    }

    @Test
    void stationaryLocalDroneStillSweepsCarrierTranslationThroughThinWall() {
        ModelPoint pose = new ModelPoint(28_000_000, 40, 28_000_000);
        ShipFrame previous = new ShipFrame(DIMENSION, pose, new WorldPoint(0, 40, 0), Rotation.IDENTITY, 1);
        ShipFrame current = new ShipFrame(DIMENSION, pose, new WorldPoint(10, 40, 0), Rotation.IDENTITY, 1);
        var wall = new BlockCollisionBox(4.99, 39, -1, 5.01, 41, 1);
        assertFalse(new DroneSweepVolume(current, pose, pose, LIGHT, null).intersects(wall));
        var carried = DroneCarrierMotion.segment(previous, current, pose, LIGHT);
        assertTrue(new DroneSweepVolume(current, carried.from(), carried.to(), carried.body(), null)
                .intersects(wall));
        org.junit.jupiter.api.Assertions.assertEquals(previous.toWorld(pose), current.toWorld(carried.from()),
                "a refused carrier step retains the previous world point instead of snapping to a bay");
    }

    @Test
    void carrierRotationEnclosesTheArcBetweenEndpoints() {
        ModelPoint anchor = new ModelPoint(28_000_000, 40, 28_000_000);
        ModelPoint pose = new ModelPoint(anchor.x() + 10, anchor.y(), anchor.z());
        ShipFrame previous = new ShipFrame(DIMENSION, anchor, new WorldPoint(0, 40, 0), Rotation.IDENTITY, 1);
        ShipFrame current = new ShipFrame(DIMENSION, anchor, new WorldPoint(0, 40, 0),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI), 1);
        var obstacle = new BlockCollisionBox(-.1, 39.9, -10.1, .1, 40.1, -9.9);
        var carried = DroneCarrierMotion.segment(previous, current, pose, LIGHT);
        assertFalse(new DroneSweepVolume(current, carried.from(), carried.to(), LIGHT, null).intersects(obstacle),
                "the straight chord alone misses the centre's rotation arc");
        assertTrue(new DroneSweepVolume(current, carried.from(), carried.to(), carried.body(), null)
                .intersects(obstacle));
    }
}
