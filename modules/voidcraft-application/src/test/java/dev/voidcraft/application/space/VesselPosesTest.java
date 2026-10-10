package dev.voidcraft.application.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D11: a vessel's place and extent are read through the Ship API ports only, every pass, so a ship that is
 * unloaded, destroyed, moved to another dimension or unreadable is simply absent, and nothing throws.
 */
class VesselPosesTest {

    private static final DimensionKey SPACE = FakeShipWorld.DEEP_SPACE;
    private static final WorldPoint AT = new WorldPoint(150_000.5, 128.0, 400.5);

    private FakeShipWorld world;
    private VesselPoses poses;
    private ShipKey ship;

    @BeforeEach
    void setUp() {
        world = new FakeShipWorld();
        poses = new VesselPoses(world.directory(), world.state(), world.blocks(), SPACE);
        ship = world.addPlateShip(SPACE, AT, 1.0);
    }

    @Test
    @DisplayName("the pose is the world position of the middle of the ship's block extent and half its diagonal")
    void centreAndRadius() {
        // The plate is 16 by 1 by 16 cells; its extent's middle is (8, 8.5, 8) in model space, and the frame is
        // anchored at (8, 8, 8), so the middle is half a metre above the anchor, and a turn about +Y keeps it there.
        VesselPose pose = poses.poseOf(ship).orElseThrow();
        ShipFrame frame = world.frameOf(ship);
        assertEquals(AT.x(), pose.centre().x(), 1.0e-9);
        assertEquals(AT.y() + 0.5, pose.centre().y(), 1.0e-9);
        assertEquals(AT.z(), pose.centre().z(), 1.0e-9);
        assertEquals(0.5 * Math.sqrt(16.0 * 16.0 + 1.0 + 16.0 * 16.0), pose.radiusMetres(), 1.0e-9);
        assertEquals(frame.dimension(), SPACE);
        assertTrue(poses.exists(ship));
    }

    @Test
    @DisplayName("a ship that moves is read where it now is: nothing is cached between passes")
    void followsTheShip() {
        world.reposition(ship, new WorldPoint(152_000.5, 140.0, -300.5), world.frameOf(ship).rotation());
        VesselPose pose = poses.poseOf(ship).orElseThrow();
        assertEquals(152_000.5, pose.centre().x(), 1.0e-9);
        assertEquals(140.5, pose.centre().y(), 1.0e-9);
        assertEquals(-300.5, pose.centre().z(), 1.0e-9);
    }

    @Test
    @DisplayName("a ship that is unloaded is absent and comes back where it is when it is reloaded")
    void unloadedAndReloaded() {
        world.suspend(ship);
        assertEquals(Optional.empty(), poses.poseOf(ship));
        assertFalse(poses.exists(ship));
        assertEquals(Map.of(), poses.poses(List.of(ship)));
        world.reload(ship);
        assertTrue(poses.poseOf(ship).isPresent());
        assertTrue(poses.exists(ship));
    }

    @Test
    @DisplayName("a ship that is destroyed, and one that never was, are absent, and asking throws nothing")
    void destroyedAndUnknown() {
        world.retire(ship);
        assertEquals(Optional.empty(), poses.poseOf(ship));
        assertFalse(poses.exists(ship));
        assertEquals(Optional.empty(), poses.poseOf(new ShipKey(999)));
        assertFalse(poses.exists(new ShipKey(999)));
        assertEquals(Map.of(), poses.poses(List.of(ship, new ShipKey(999))));
    }

    @Test
    @DisplayName("a ship in another dimension still exists but has no pose in space, and has one again when it returns")
    void anotherDimension() {
        world.moveToDimension(ship, FakeShipWorld.OVERWORLD, new WorldPoint(10, 70, 10));
        assertTrue(poses.exists(ship), "it exists: it could be bound, and is untracked until it is in space");
        assertEquals(Optional.empty(), poses.poseOf(ship));
        world.moveToDimension(ship, SPACE, AT);
        assertTrue(poses.poseOf(ship).isPresent());
    }

    @Test
    @DisplayName("a ship whose blocks cannot be read yet has no pose, and a scaled ship the port refuses has none")
    void unreadable() {
        world.markRegionNotResident(ship, true);
        assertEquals(Optional.empty(), poses.poseOf(ship));
        world.markRegionNotResident(ship, false);
        assertTrue(poses.poseOf(ship).isPresent());
        ShipKey scaled = world.addPlateShip(SPACE, AT, 2.0);
        assertEquals(Optional.empty(), poses.poseOf(scaled));
    }

    @Test
    @DisplayName("ten ships asked for with three missing give seven poses, in the order asked")
    void manyShips() {
        List<ShipKey> asked = new ArrayList<>();
        List<ShipKey> real = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            ShipKey made = world.addPlateShip(SPACE, new WorldPoint(150_000.5 + i * 100, 128.0, 400.5), 1.0);
            real.add(made);
        }
        asked.add(new ShipKey(900));
        asked.addAll(real.subList(0, 3));
        asked.add(new ShipKey(901));
        asked.addAll(real.subList(3, 7));
        asked.add(new ShipKey(902));
        Map<ShipKey, VesselPose> found = poses.poses(asked);
        assertEquals(7, found.size());
        assertEquals(real, new ArrayList<>(found.keySet()));
        assertEquals(150_000.5 + 6 * 100, found.get(real.get(6)).centre().x(), 1.0e-9);
    }
}
