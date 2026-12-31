package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A far hull going through a hole or the water ends at it, whichever way the camera looks. */
class FarHullPassingTest {
    private static final double[] LAMP = {0, 10, 0};
    private static final float[] LIGHT = {1f, 0.5f, 0.25f};

    /** What the shader tests of a point: over nought and it is not to be seen. */
    private static float past(FarHullRenderer.Passing passing, Matrix4f view, float x, float y, float z) {
        Vector3f p = view.transformPosition(new Vector3f(x, y, z));
        return passing.cut().x * p.x + passing.cut().y * p.y + passing.cut().z * p.z + passing.cut().w;
    }

    @Test
    @DisplayName("going, what is ahead of the hole is gone; coming, what is behind it is still to come")
    void sheEndsAtTheHole() {
        Matrix4f view = new Matrix4f().rotateX(0.4f).rotateY(1.1f);
        double[] hole = {3_000, 50, 4_000};
        double[] bow = {0.6, 0, 0.8};
        FarHullRenderer.Passing going = FarHullPass.passing(
                new FarHullWarpLook.Passing(hole, bow, true, LAMP, LIGHT), view);
        assertEquals(20, past(going, view, 3_012, 50, 4_016), 0.05, "twenty metres past it");
        assertEquals(-20, past(going, view, 2_988, 50, 3_984), 0.05, "twenty metres short of it");
        assertEquals(0, past(going, view, 3_000 - 80, 90, 4_000 + 60), 0.05, "beside it, on its plane");
        FarHullRenderer.Passing coming = FarHullPass.passing(
                new FarHullWarpLook.Passing(hole, bow, false, LAMP, LIGHT), view);
        assertEquals(-20, past(coming, view, 3_012, 50, 4_016), 0.05);
        assertEquals(20, past(coming, view, 2_988, 50, 3_984), 0.05);
        assertEquals(new Vector3f(1f, 0.5f, 0.25f), going.light());
        assertTrue(going.lamp().distance(view.transformPosition(new Vector3f(0, 10, 0))) < 1e-4f);
    }

    @Test
    @DisplayName("by the ordinary warp nothing of her is cut off, and one in no warp is left as she is")
    void nothingToGoThrough() {
        Matrix4f view = new Matrix4f().rotateY(0.3f);
        FarHullRenderer.Passing passing = FarHullPass.passing(
                new FarHullWarpLook.Passing(null, new double[] {0, 0, 1}, true, LAMP, LIGHT), view);
        assertEquals(-1, past(passing, view, 9_000, -200, 12_000));
        assertNull(FarHullPass.passing(null, view));
    }
}
