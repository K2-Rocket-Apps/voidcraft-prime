package dev.voidcraft.client.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

class ShipSpaceViewTest {

    private static void vector(Vector3dc expected, Vector3dc actual) {
        assertEquals(expected.x(), actual.x(), 1e-7);
        assertEquals(expected.y(), actual.y(), 1e-7);
        assertEquals(expected.z(), actual.z(), 1e-7);
    }

    private static Vector3d boom(Matrix4d ship, Vector3d feet, double height,
            ShipSpaceMotion.YawPitch look, boolean front, double distance) {
        return ShipSpaceMotion.cameraOffset(ShipSpaceMotion.eye(ship, feet, height),
                ShipSpaceMotion.cameraRotation(ship.getNormalizedRotation(new Quaterniond()),
                        ShipSpaceMotion.viewLook(look, front)), distance);
    }

    @Test
    void rearAndFrontBoomsAreOppositeInTheDeckFrameAtEveryAttitude() {
        for (double roll : new double[] {0, 90, 180, -90, 37}) {
            for (double pitch : new double[] {0, 48, -73}) {
                for (int moving = 0; moving < 2; moving++) {
                    Vector3d feet = new Vector3d(28_000_000.5, 72, -12_000.5);
                    Matrix4d ship = new Matrix4d().translation(150 + moving * 100, 220, -430)
                            .rotateY(0.47).rotateX(Math.toRadians(pitch)).rotateZ(Math.toRadians(roll))
                            .translate(new Vector3d(feet).negate());
                    ShipSpaceMotion.YawPitch look = new ShipSpaceMotion.YawPitch(29, 24);
                    Vector3d eye = ShipSpaceMotion.eye(ship, feet, 1.62);
                    Vector3d direction = ship.transformDirection(ShipSpaceMotion.look(29, 24));
                    vector(new Vector3d(eye).sub(new Vector3d(direction).mul(4)),
                            boom(ship, feet, 1.62, look, false, 4));
                    vector(new Vector3d(eye).add(new Vector3d(direction).mul(4)),
                            boom(ship, feet, 1.62, look, true, 4));
                    vector(eye, boom(ship, feet, 1.62, look, true, 0));
                }
            }
        }
    }

    @Test
    void frontViewInvertsLocalPitchAndYawWithoutInvertingDeckUp() {
        Matrix4d ship = new Matrix4d().rotateX(0.7).rotateZ(Math.PI);
        ShipSpaceMotion.YawPitch rear = new ShipSpaceMotion.YawPitch(61, -32);
        ShipSpaceMotion.YawPitch front = ShipSpaceMotion.viewLook(rear, true);
        assertEquals(241, front.yawDegrees());
        assertEquals(32, front.pitchDegrees());
        Quaterniond a = ShipSpaceMotion.cameraRotation(ship, rear);
        Quaterniond b = ShipSpaceMotion.cameraRotation(ship, front);
        vector(a.transform(new Vector3d(0, 0, -1)), b.transform(new Vector3d(0, 0, 1)));
        vector(a.transform(new Vector3d(0, 1, 0)), b.transform(new Vector3d(0, 1, 0)));
        assertEquals(rear, ShipSpaceMotion.viewLook(rear, false));
    }

    @Test
    void localViewTimesInverseShipAgreesWithCameraForRearAndFront() {
        Matrix4d ship = new Matrix4d().rotateY(0.3).rotateX(-0.9).rotateZ(1.6);
        for (boolean front : new boolean[] {false, true}) {
            var look = ShipSpaceMotion.viewLook(new ShipSpaceMotion.YawPitch(125, -48), front);
            Quaterniond camera = ShipSpaceMotion.cameraRotation(ship, look);
            Quaterniond view = new Quaterniond().rotateX(Math.toRadians(look.pitchDegrees()))
                    .rotateY(Math.toRadians(look.yawDegrees() + 180))
                    .mul(ship.getNormalizedRotation(new Quaterniond()).conjugate());
            vector(new Vector3d(0, 0, -1), view.transform(camera.transform(new Vector3d(0, 0, 1))));
            vector(new Vector3d(0, 1, 0), view.transform(camera.transform(new Vector3d(0, 1, 0))));
        }
    }

    @Test
    void modelFeetAndHeadUseTheSameInterpolatedDeckOriginAsTheCamera() {
        Matrix4d ship = new Matrix4d().translation(40, 150, -100).rotateX(0.9).rotateZ(Math.PI)
                .translate(-28_000_000, -64, 12_000);
        Vector3d old = new Vector3d(28_000_002, 65, -12_003);
        Vector3d current = new Vector3d(old).add(0.2, 0.1, 0.4);
        for (double partial : new double[] {0, 0.25, 0.5, 1}) {
            Vector3d feet = new Vector3d(old).lerp(current, partial);
            Vector3d worldFeet = ShipSpaceMotion.toWorldPoint(ship, feet);
            Vector3d head = ship.getNormalizedRotation(new Quaterniond()).transform(new Vector3d(0, 1.62, 0))
                    .add(worldFeet);
            vector(head, boom(ship, feet, 1.62,
                    new ShipSpaceMotion.YawPitch(40, -18), false, 0));
        }
    }
}
