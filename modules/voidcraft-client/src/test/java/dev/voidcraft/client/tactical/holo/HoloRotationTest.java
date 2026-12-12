package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HoloRotationTest {

    @Test
    @DisplayName("a ship's render transform becomes the rotation JOML itself applies to her axes")
    void extractionMatchesJoml() {
        Matrix4d m = new Matrix4d().translate(100, 64, -30).rotateY(0.7).rotateX(-0.3).rotateZ(0.2);
        double[] rotation = HoloRotation.rowMajor(m.m00(), m.m10(), m.m20(), m.m01(), m.m11(), m.m21(), m.m02(),
                m.m12(), m.m22());
        double[][] axes = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {0.3, -0.5, 0.8}};
        double[] out = new double[3];
        for (double[] axis : axes) {
            Vector3d joml = m.transformDirection(new Vector3d(axis[0], axis[1], axis[2]));
            HoloRotation.apply(rotation, axis[0], axis[1], axis[2], out);
            assertEquals(joml.x, out[0], 1e-9);
            assertEquals(joml.y, out[1], 1e-9);
            assertEquals(joml.z, out[2], 1e-9);
        }
    }

    @Test
    @DisplayName("world to ship undoes ship to world")
    void inverseUndoes() {
        double[] rotation = HoloRotation.of(1.1, -0.4, 0.25);
        double[] there = new double[3];
        double[] back = new double[3];
        HoloRotation.apply(rotation, 3, -2, 7, there);
        HoloRotation.applyInverse(rotation, there[0], there[1], there[2], back);
        assertEquals(3, back[0], 1e-9);
        assertEquals(-2, back[1], 1e-9);
        assertEquals(7, back[2], 1e-9);
    }

    @Test
    @DisplayName("a yaw a quarter turn takes her bow (+Z) to +X")
    void yawTurnsTheBow() {
        double[] out = new double[3];
        HoloRotation.apply(HoloRotation.of(Math.PI / 2, 0, 0), 0, 0, 1, out);
        assertEquals(1, out[0], 1e-9);
        assertEquals(0, out[1], 1e-9);
        assertEquals(0, out[2], 1e-9);
    }
}
