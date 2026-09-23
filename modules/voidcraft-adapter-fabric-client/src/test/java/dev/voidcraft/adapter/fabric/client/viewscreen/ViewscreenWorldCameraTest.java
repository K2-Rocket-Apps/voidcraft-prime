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

    private static void assertAxis(Vector3f expected, Vector3f actual) {
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }
}
