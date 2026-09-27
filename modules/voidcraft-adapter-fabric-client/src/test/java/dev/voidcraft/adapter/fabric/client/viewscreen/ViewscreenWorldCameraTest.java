package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The quaternion and the public Camera basis must agree after yaw and roll. */
class ViewscreenWorldCameraTest {

    private static final float EPSILON = 1.0e-5f;

    @Test
    @DisplayName("a yawed camera retains its world roll in the rotation quaternion")
    void retainsWorldUpAfterYawAndRoll() {
        Vector3f forward = new Vector3f(-1.0f, 0.0f, 0.0f);
        Vector3f up = new Vector3f(0.0f, 0.0f, -1.0f);

        Quaternionf orientation = ViewscreenWorldCamera.orientationFor(forward, up);
        Vector3f rotatedForward = new Vector3f(0.0f, 0.0f, 1.0f).rotate(orientation);
        Vector3f rotatedUp = new Vector3f(0.0f, 1.0f, 0.0f).rotate(orientation);

        assertAxis(forward, rotatedForward);
        assertAxis(up, rotatedUp);
    }

    @Test
    @DisplayName("the view rotation puts the camera's look down -Z and its up along +Y")
    void viewRotationLooksDownMinusZ() {
        Vector3f forward = new Vector3f(0.6f, 0.0f, 0.8f);
        Vector3f up = new Vector3f(0.0f, 1.0f, 0.0f);
        Quaternionf view = ViewscreenWorldCamera.viewRotation(
                ViewscreenWorldCamera.orientationFor(forward, up), new Quaternionf());

        assertAxis(new Vector3f(0.0f, 0.0f, -1.0f), new Vector3f(forward).rotate(view));
        assertAxis(new Vector3f(0.0f, 1.0f, 0.0f), new Vector3f(up).rotate(view));
    }

    @Test
    @DisplayName("with no roll the view rotation is vanilla's XP(pitch) * YP(yaw + 180)")
    void viewRotationMatchesVanillaWithoutRoll() {
        float yaw = 37.0f;
        float pitch = -12.0f;
        // Camera.setRotation's own quaternion for a yaw and pitch.
        Quaternionf camera = new Quaternionf().rotationYXZ(
                -yaw * ((float) Math.PI / 180.0f), pitch * ((float) Math.PI / 180.0f), 0.0f);
        Quaternionf vanilla = new Quaternionf()
                .rotateX(pitch * ((float) Math.PI / 180.0f))
                .rotateY((yaw + 180.0f) * ((float) Math.PI / 180.0f));
        Quaternionf view = ViewscreenWorldCamera.viewRotation(camera, new Quaternionf());

        for (Vector3f probe : new Vector3f[] {
                new Vector3f(1.0f, 0.0f, 0.0f), new Vector3f(0.0f, 1.0f, 0.0f), new Vector3f(0.0f, 0.0f, 1.0f)}) {
            assertAxis(new Vector3f(probe).rotate(vanilla), new Vector3f(probe).rotate(view));
        }
    }

    private static void assertAxis(Vector3f expected, Vector3f actual) {
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }
}
