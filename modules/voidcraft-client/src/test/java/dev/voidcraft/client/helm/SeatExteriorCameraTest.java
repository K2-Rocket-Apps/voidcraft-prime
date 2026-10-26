package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.seat.holo.SeatFrame;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class SeatExteriorCameraTest {

    private static final BlockRegion HULL = new BlockRegion(new BlockCell(-4, 0, -8), new BlockCell(4, 6, 8), 1071);
    private static final SeatFrame CHAIR = new SeatFrame(0, 2, 0, 0, 1);

    @Test
    void forwardEyeClearsTheHullForEveryChairFacing() {
        for (int[] facing : new int[][] {{0, 1}, {0, -1}, {1, 0}, {-1, 0}}) {
            SeatFrame chair = new SeatFrame(0, 2, 0, facing[0], facing[1]);
            ViewscreenPose pose = SeatExteriorCamera.forward(new Matrix4d(), HULL, chair, 0.4);
            double exit = facing[0] > 0 || facing[1] > 0 ? 9.4 : -8.4;
            if (facing[0] != 0) {
                exit = facing[0] > 0 ? 5.4 : -4.4;
                assertEquals(exit, pose.eye().x(), 1e-9);
            } else {
                assertEquals(exit, pose.eye().z(), 1e-9);
            }
            assertEquals(3.29, pose.eye().y(), 1e-9);
        }
    }

    @Test
    void fullPitchLoopAndRollKeepQuaternionAndViewBasisInAgreement() {
        for (int pitch = 0; pitch <= 360; pitch += 5) {
            Quaterniond ship = new Quaterniond().rotationYXZ(0.71, Math.toRadians(pitch), 1.13);
            Matrix4d render = new Matrix4d().translation(2_000_000, 70, -2_000_000).rotate(ship);
            ViewscreenPose pose = SeatExteriorCamera.forward(render, HULL, CHAIR, 0.3);
            ChaseCamera.Pose main = SeatExteriorCamera.mainPose(pose);
            Quaterniond camera = new Quaterniond().rotationYXZ(-Math.toRadians(main.yaw()),
                    Math.toRadians(main.pitch()), Math.toRadians(main.roll()));
            assertVector(ship.transform(new Vector3d(0, 0, 1)), camera.transform(new Vector3d(0, 0, 1)));
            assertVector(ship.transform(new Vector3d(0, 1, 0)), camera.transform(new Vector3d(0, 1, 0)));
            Quaterniond view = new Quaterniond().rotationZ(Math.toRadians(main.roll()))
                    .rotateX(Math.toRadians(main.pitch())).rotateY(Math.toRadians(main.yaw()) + Math.PI);
            assertVector(new Vector3d(0, 0, -1), view.transform(new Vector3d(
                    pose.forward().x(), pose.forward().y(), pose.forward().z())));
        }
    }

    @Test
    void selectableAnglesStayOutsideAndPointBackAtTheHull() {
        for (SeatExteriorCamera.Angle angle : SeatExteriorCamera.Angle.values()) {
            ViewscreenPose pose = SeatExteriorCamera.feed(new Matrix4d(), HULL, CHAIR, angle);
            assertTrue(pose.eye().x() < -4 || pose.eye().x() > 5 || pose.eye().y() < 0 || pose.eye().y() > 7
                    || pose.eye().z() < -8 || pose.eye().z() > 9, angle.toString());
            assertEquals(1, pose.forward().length(), 1e-9);
            assertEquals(0, pose.forward().dot(pose.up()), 1e-9);
        }
    }

    @Test
    void freeLookTurnsInTheInvertedShipFrameAndLeavesTheEyeInPlace() {
        ViewscreenPose nose = SeatExteriorCamera.forward(new Matrix4d().rotateZ(Math.PI), HULL, CHAIR, 0.4);
        ViewscreenPose look = SeatExteriorCamera.look(nose, 90, 0);
        assertEquals(nose.eye(), look.eye());
        assertEquals(1, look.forward().x(), 1e-9);
        assertEquals(-1, look.up().y(), 1e-9);
    }

    private static void assertVector(Vector3d expected, Vector3d actual) {
        assertEquals(expected.x, actual.x, 1e-6);
        assertEquals(expected.y, actual.y, 1e-6);
        assertEquals(expected.z, actual.z, 1e-6);
    }
}
