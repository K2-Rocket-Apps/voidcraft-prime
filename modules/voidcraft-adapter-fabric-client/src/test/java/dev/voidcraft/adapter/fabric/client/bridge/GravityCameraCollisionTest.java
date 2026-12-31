package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.camera.CameraCollisionGeometry;
import dev.voidcraft.client.gravity.ShipSpaceMotion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class GravityCameraCollisionTest {

    @Test
    void bothBoomsStopBeforeTheCarryingHullsWallAtAnyAttitudeAndRenderPosition() {
        double yard = 28_000_000;
        Vector3d feet = new Vector3d(yard + 0.5, 10, yard + 0.5);
        AABB bounds = new AABB(yard - 3, 9, yard - 3, yard + 4, 14, yard + 4);
        for (double roll : new double[] {0, Math.PI / 2, Math.PI}) {
            for (double pitch : new double[] {0, 0.7}) {
                for (boolean front : new boolean[] {false, true}) {
                    Matrix4d render = new Matrix4d().translation(150.5, 90, -70)
                            .rotateX(pitch).rotateZ(roll).translate(-yard, -10, -yard);
                    Vector3d eye = ShipSpaceMotion.eye(render, feet, 1.62);
                    Vector3d boom = ShipSpaceMotion.cameraOffset(eye, ShipSpaceMotion.cameraRotation(render,
                            ShipSpaceMotion.viewLook(new ShipSpaceMotion.YawPitch(0, 0), front)), 4);
                    BlockPos wall = new BlockPos((int) yard, 11, (int) yard + (front ? 2 : -2));
                    Vec3 from = new Vec3(eye.x, eye.y, eye.z);
                    Vec3 to = new Vec3(boom.x, boom.y, boom.z);
                    double hit = CameraCollisionGeometry.sweep(from, to, 0.15, render, bounds,
                            pos -> pos.equals(wall) ? Shapes.block() : Shapes.empty(),
                            new CameraCollisionGeometry.Budget());
                    assertTrue(hit > 0 && hit < 1, "must retract on both sides of the player");
                    Vec3 safe = from.lerp(to, Math.max(0, hit - 0.01 / from.distanceTo(to)));
                    Vector3d local = new Matrix4d(render).invert()
                            .transformPosition(new Vector3d(safe.x, safe.y, safe.z));
                    assertTrue(front ? local.z < wall.getZ() - 0.15 : local.z > wall.getZ() + 1.15);
                    assertEquals(1, CameraCollisionGeometry.sweep(from, to, 0.15, render, bounds,
                            pos -> Shapes.empty(), new CameraCollisionGeometry.Budget()));
                }
            }
        }
    }
}
