package dev.voidcraft.adapter.fabric.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The visible and VS placement picks must share a frame without changing the player's tick pose. */
class CrewGravityPickingTest {

    private static final double EPSILON = 1.0e-9;

    @Test
    void anIntegratedServerThreadCannotSeeTheRenderThreadsPick() throws Exception {
        Object player = new Object();
        Vec3 original = new Vec3(1, 2, 3);
        AABB box = new AABB(0, 0, 0, 1, 2, 1);
        try (var ignored = CrewGravityPicking.enter(player, new Vector3d(100, 200, 300),
                new Quaterniond(), original)) {
            CompletableFuture.runAsync(() -> {
                assertSame(original, CrewGravityPicking.eye(player, original));
                assertSame(original, CrewGravityPicking.look(player, original));
                assertSame(box, CrewGravityPicking.bounds(player, box));
            }).get(5, TimeUnit.SECONDS);
            assertVector(100, 200, 300, CrewGravityPicking.eye(player, original));
        }
    }

    @Test
    void renderRayUsesTheCameraEyeAndRolledLook() {
        Object player = new Object();
        Vec3 tickEye = new Vec3(1, 2, 3);
        Quaterniond rotation = new Quaterniond().rotateZ(Math.PI / 2).rotateY(-Math.PI / 2);
        try (var ignored = CrewGravityPicking.enter(player, new Vector3d(110, 63, 201), rotation, tickEye)) {
            assertVector(110, 63, 201, CrewGravityPicking.eye(player, tickEye));
            assertVector(0, -1, 0, CrewGravityPicking.look(player, new Vec3(0, 0, 1)));
        }
        assertSame(tickEye, CrewGravityPicking.eye(player, tickEye));
    }

    @Test
    void entityBroadphaseFollowsTheRenderEyeAcrossFastShipMotion() {
        Object player = new Object();
        AABB tickBox = new AABB(-0.3, 0, -0.3, 0.3, 1.8, 0.3);
        try (var ignored = CrewGravityPicking.enter(player, new Vector3d(100, 1.6, 0),
                new Quaterniond(), new Vec3(0, 1.6, 0))) {
            AABB box = CrewGravityPicking.bounds(player, tickBox);
            assertEquals(99.7, box.minX, EPSILON);
            assertEquals(100.3, box.maxX, EPSILON);
            assertEquals(0, box.minY, EPSILON);
            assertTrue(box.expandTowards(0, 0, 4.5).inflate(1).contains(100, 1.6, 3),
                    "vanilla's entity search must include bodies in front of the rendered eye");
        }
        assertSame(tickBox, CrewGravityPicking.bounds(player, tickBox));
    }

    @Test
    void otherEntitiesKeepTheirOwnEyesLooksAndBoxes() {
        Object player = new String("same-value");
        Object other = new String("same-value");
        Vec3 original = new Vec3(3, 4, 5);
        AABB box = new AABB(3, 4, 5, 4, 6, 6);
        try (var ignored = CrewGravityPicking.enter(player, new Vector3d(100, 100, 100),
                new Quaterniond(), Vec3.ZERO)) {
            assertSame(original, CrewGravityPicking.eye(other, original));
            assertSame(original, CrewGravityPicking.look(other, original));
            assertSame(box, CrewGravityPicking.bounds(other, box));
        }
    }

    @Test
    void failedOrNestedPicksRestoreThePreviousScope() {
        Object player = new Object();
        Vec3 original = new Vec3(1, 2, 3);
        try (var outer = CrewGravityPicking.enter(player, new Vector3d(10, 20, 30),
                new Quaterniond(), original)) {
            assertThrows(IllegalStateException.class, () -> {
                try (var inner = CrewGravityPicking.enter(player, new Vector3d(40, 50, 60),
                        new Quaterniond(), original)) {
                    assertVector(40, 50, 60, CrewGravityPicking.eye(player, original));
                    throw new IllegalStateException("pick failed");
                }
            });
            assertVector(10, 20, 30, CrewGravityPicking.eye(player, original));
        }
        assertSame(original, CrewGravityPicking.eye(player, original));
        assertSame(original, CrewGravityPicking.look(player, original));
    }

    private static void assertVector(double x, double y, double z, Vec3 actual) {
        assertEquals(x, actual.x, EPSILON);
        assertEquals(y, actual.y, EPSILON);
        assertEquals(z, actual.z, EPSILON);
    }
}
