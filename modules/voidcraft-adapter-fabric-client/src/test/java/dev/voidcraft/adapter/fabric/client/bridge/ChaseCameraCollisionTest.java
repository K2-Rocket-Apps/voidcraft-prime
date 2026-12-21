package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.camera.CameraCollisionGeometry;
import dev.voidcraft.client.helm.ChaseCamera;
import dev.voidcraft.client.helm.ChaseCameraBoom;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** The production chase framing and collision geometry together, with independently oriented moving ships. */
class ChaseCameraCollisionTest {

    @Test
    void ridgeCoveringSternKeepsExteriorViewOnlyWhenAnotherSweepIsClear() {
        var pivot = new Vector3d(0, 134, 0);
        var forward = new Vector3d(0, 0, 1);
        var bounds = new AABB(-14, 130, -23, 14, 138, 23);
        var boom = new ChaseCameraBoom();
        var wall = new AABB(-40, 95, -100, 40, 164, -13);
        var calls = new java.util.ArrayList<Vec3>();
        var view = HelmFlightView.exterior(pivot, forward, 46, new Matrix4d(), bounds, .2,
                (anchor, eye) -> {
                    calls.add(anchor);
                    return wall.contains(anchor) || wall.clip(anchor, eye).isPresent() ? 0 : 1;
                }, boom, 0);
        assertTrue(view.isPresent());
        assertTrue(calls.size() == 2 && calls.get(1).y > bounds.maxY);
        var pose = view.orElseThrow();
        assertTrue(pose.y() > 167 && pose.pitch() > 45 && pose.z() < 0);
        assertTrue(Math.abs(pose.yaw()) < .001 && pose.roll() == 0);
        assertTrue(HelmFlightView.exterior(pivot, forward, 46, new Matrix4d(), bounds, .2,
                (anchor, eye) -> 0, boom, .1).isEmpty(), "no clear anchor");
        calls.clear();
        var clear = HelmFlightView.exterior(pivot, forward, 46, new Matrix4d(), bounds, .2,
                (anchor, eye) -> { calls.add(anchor); return 1; }, new ChaseCameraBoom(), .2);
        assertTrue(calls.size() == 1);
        assertTrue(clear.orElseThrow().equals(ChaseCamera.behind(0, 134, 0, 0, 0, 1, 46)));
    }

    @Test
    void movingChaseBoomMeetsOtherHullsFromDifferentRelativeAngles() {
        double yard = 28_000_000;
        AABB targetHull = new AABB(yard, 0, yard, yard + 1, 1, yard + 1);
        AABB ownHull = new AABB(yard - 2, -2, yard - 2, yard + 3, 3, yard + 3);
        for (int heading : new int[] {0, 90, 180, 270, 37}) {
            for (int frame = 0; frame < 30; frame++) {
                Vec3 targetCentre = new Vec3(29_900_000 + frame, 100 + frame * 0.2, frame * 0.3);
                Matrix4d target = new Matrix4d().translation(targetCentre.x, targetCentre.y, targetCentre.z)
                        .rotateY(frame * 0.02).rotateX(0.21).rotateZ(-0.3)
                        .translate(-yard - 0.5, -0.5, -yard - 0.5);
                double radians = Math.toRadians(heading + frame * 0.7);
                Vec3 boomDirection = new Vec3(Math.sin(radians), ChaseCamera.HEIGHT_SHARE, Math.cos(radians));
                Vec3 ownCentre = targetCentre.subtract(boomDirection.scale(12 - frame * 0.1));
                Matrix4d own = new Matrix4d().translation(ownCentre.x, ownCentre.y, ownCentre.z)
                        .rotateY(radians + Math.PI).translate(-yard - 0.5, -0.5, -yard - 0.5);
                Vector3d forward = own.transformDirection(new Vector3d(0, 0, 1));
                ChaseCamera.Pose ideal = ChaseCamera.behind(ownCentre.x, ownCentre.y, ownCentre.z,
                        forward.x, forward.y, forward.z, 5);
                Vec3 eye = new Vec3(ideal.x(), ideal.y(), ideal.z());
                Vec3 anchor = ownCentre.lerp(eye, CameraCollisionGeometry.exteriorFraction(
                        ownCentre, eye, 0.2, own, ownHull));
                double hit = CameraCollisionGeometry.sweep(anchor, eye, 0.2, target, targetHull,
                        pos -> pos.equals(new BlockPos((int) yard, 0, (int) yard))
                                ? Shapes.block() : Shapes.empty(), new CameraCollisionGeometry.Budget());
                assertTrue(hit > 0 && hit < 1, "relative heading " + heading + " frame " + frame);
                Vec3 resolved = anchor.lerp(eye, Math.max(0, hit - 0.01 / anchor.distanceTo(eye)));
                Matrix4d inverse = new Matrix4d(target).invert();
                Vector3d inTarget = inverse.transformPosition(new Vector3d(resolved.x, resolved.y, resolved.z));
                assertFalse(targetHull.inflate(0.2).contains(inTarget.x, inTarget.y, inTarget.z));
                Vector3d inOwn = new Matrix4d(own).invert().transformPosition(
                        new Vector3d(resolved.x, resolved.y, resolved.z));
                assertFalse(ownHull.inflate(0.2).contains(inOwn.x, inOwn.y, inOwn.z));
            }
        }
    }
}
